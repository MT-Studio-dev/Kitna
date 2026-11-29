"""Read-only deployment checks; never creates or accepts a real invitation."""
import base64
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, Request, build_opener

HOST = "https://mt-studio-dev.github.io"
REPOSITORY = "MT-Studio-dev/MT-Studio-dev.github.io"


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, msg, headers, new_url):
        return None


def verify():
    source = Path(__file__).resolve().parent
    output = source.parent / "pages"
    opener = build_opener(NoRedirect)

    def read(url):
        with opener.open(Request(url, headers={"User-Agent": "Kitna-host-verification", "Cache-Control": "no-cache"}), timeout=30) as response:
            return response.read(), response.headers.get("Content-Type"), response.status

    checks = []
    html = ""
    association = None
    for path, local_path in [("/", "index.html"), ("/.nojekyll", ".nojekyll"), ("/.well-known/assetlinks.json", ".well-known/assetlinks.json"), ("/invite/", "invite/index.html")]:
        body, content_type, status = read(HOST + path)
        assert body == (output / local_path).read_bytes(), "Published source differs: " + path
        checks.append({"path": path, "httpStatus": status, "contentType": content_type, "redirected": False, "bytes": len(body), "sha256": hashlib.sha256(body).hexdigest(), "matchesMirroredSource": True})
        if path == "/invite/":
            html = body.decode("utf-8")
        if path.endswith("assetlinks.json"):
            assert content_type.startswith("application/json")
            association = json.loads(body)

    csp = {}
    for tag in ["script", "style"]:
        contents = re.search("<" + tag + ">(.*?)</" + tag + ">", html, re.S).group(1)
        digest = base64.b64encode(hashlib.sha256(contents.encode()).digest()).decode()
        assert "sha256-" + digest in html, "Invalid CSP hash: " + tag
        csp[tag + "HashMatches"] = True
    assert "connect-src 'none'" in html
    assert not re.search(r'<script[^>]+src=', html)

    api = "https://digitalassetlinks.googleapis.com/v1/statements:list?" + urlencode({"source.web.site": HOST, "relation": "delegate_permission/common.handle_all_urls"})
    data, _, status = read(api)
    statements = json.loads(data)
    target = association[0]["target"]
    assert any(statement.get("target", {}).get("androidApp", {}).get("packageName") == target["package_name"] and statement["target"]["androidApp"].get("certificate", {}).get("sha256Fingerprint") in target["sha256_cert_fingerprints"] for statement in statements.get("statements", [])), "Google could not retrieve the signing association"
    revision, _, _ = read("https://api.github.com/repos/" + REPOSITORY + "/commits/main")
    proof = {"checkedAtUtc": datetime.now(timezone.utc).isoformat(), "host": HOST, "repository": "https://github.com/" + REPOSITORY, "sourceCommit": json.loads(revision)["sha"], "hostingChecks": checks, "contentSecurityPolicy": csp, "financialDataRequested": False, "digitalAssetLinks": {"httpStatus": status, "associationFound": True, "response": statements}, "packageName": target["package_name"], "certificateSha256": target["sha256_cert_fingerprints"], "certificateScope": "Existing development APK signing identity; Play signing is not configured by this file.", "androidDeviceVerification": {"performed": False, "reason": "No connected device during hosting verification; public Google association retrieval is not Android device verification."}, "twoAccountAcceptanceTestPerformed": False, "deferredInstallationService": False}
    destination = source.parent / "verification-v0.7.2.json"
    destination.write_text(json.dumps(proof, indent=2) + "\n", encoding="utf-8", newline="\n")
    return destination


if __name__ == "__main__":
    print(verify())
