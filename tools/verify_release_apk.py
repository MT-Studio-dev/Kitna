"""Read-only checks of the exact APK distributed to existing Kitna users."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import zipfile


def output(command):
    result = subprocess.run([str(part) for part in command], capture_output=True, text=True, check=True)
    return result.stdout


def load_alignments(data):
    if data[:4] != b"\x7fELF" or data[4] != 2:
        raise ValueError("Expected a 64-bit ELF library.")
    endian = "<" if data[5] == 1 else ">"
    offset = struct.unpack_from(endian + "Q", data, 32)[0]
    size, count = struct.unpack_from(endian + "HH", data, 54)
    return [struct.unpack_from(endian + "Q", data, offset + index * size + 48)[0]
            for index in range(count)
            if struct.unpack_from(endian + "I", data, offset + index * size)[0] == 1]


def verify(apk, sdk, version, code, baseline):
    candidates = [folder for folder in (sdk / "build-tools").iterdir() if folder.name.replace(".", "").isdigit()]
    build_tools = max(candidates, key=lambda path: tuple(map(int, path.name.split("."))))
    windows = os.name == "nt"
    signing = output([build_tools / ("apksigner.bat" if windows else "apksigner"), "verify", "--verbose", "--print-certs", apk])
    certificate = re.search(r"Signer #1 certificate SHA-256 digest: ([a-f0-9]+)", signing).group(1)
    expected_certificate = json.loads(baseline.read_text(encoding="utf-8"))["apk"]["certificateSha256"]
    assert certificate == expected_certificate, "APK would not update the established installation."
    badging = output([build_tools / ("aapt.exe" if windows else "aapt"), "dump", "badging", apk])
    assert f"package: name='app.kitna' versionCode='{code}' versionName='{version}'" in badging
    assert "application-debuggable" not in badging, "Release APK must not be debuggable."
    assert "sdkVersion:'26'" in badging and "targetSdkVersion:'35'" in badging
    output([build_tools / ("zipalign.exe" if windows else "zipalign"), "-c", "-P", "16", "4", apk])
    native = []
    with zipfile.ZipFile(apk) as archive:
        assert archive.testzip() is None
        for name in archive.namelist():
            if name.startswith(("lib/arm64-v8a/", "lib/x86_64/")) and name.endswith(".so"):
                alignments = load_alignments(archive.read(name))
                assert alignments and min(alignments) >= 16384, f"16 KB ELF alignment missing: {name}"
                native.append({"library": name, "loadAlignments": alignments})
    return {"file": apk.name, "bytes": apk.stat().st_size,
            "sha256": hashlib.sha256(apk.read_bytes()).hexdigest(), "package": "app.kitna",
            "versionName": version, "versionCode": code, "debuggable": False,
            "certificateSha256": certificate, "sameCertificateAsBaseline": True,
            "baseline": baseline.name, "apkSignatureVerified": True, "zip16KBAlignmentVerified": True,
            "native64BitLibraries": native, "distribution": "Direct APK update with the established certificate; not a Play signing migration."}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--sdk", type=Path, default=Path(os.environ.get("LOCALAPPDATA", "")) / "Android/Sdk")
    parser.add_argument("--version", required=True)
    parser.add_argument("--code", required=True, type=int)
    parser.add_argument("--baseline", type=Path, default=Path("releases/v0.7.2-verification.json"))
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    report = verify(args.apk, args.sdk, args.version, args.code, args.baseline)
    rendered = json.dumps(report, indent=2) + "\n"
    if args.output:
        args.output.write_text(rendered, encoding="utf-8")
    print(rendered, end="")
