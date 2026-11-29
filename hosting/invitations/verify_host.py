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
    for path, local_path in [("/", "index.html"), ("/.nojekyll", ".nojekyll"), ("/.well-known/assetlinks.json", ".well-known/assetlinks.json"), ("/invite/", "invite/index.html"), ("/privacy/", "privacy/index.html"), ("/delete-account/", "delete-account/index.html")]:
        body, content_type, status = read(HOST + path)
        assert body == (output / local_path).read_bytes(), "Published source differs: " + path
        checks.append({"path": path, "httpStatus": status, "contentType": content_type, "redirected": False, "bytes": len(body), "sha256": hashlib.sha256(body).hexdigest(), "matchesMirroredSource": True})
        if path == "/invite/":
            html = body.decode("utf-8")
        if path.endswith("assetlinks.json"):
            assert content_type.startswith("application/json")
            association = json.loads(body)
        if path in ["/privacy/", "/delete-account/"]:
            policy_page = body.decode("utf-8")
            assert "<script" not in policy_page and "<form" not in policy_page
            style = re.search(r"<style>(.*?)</style>", policy_page, re.S).group(1)
            digest = base64.b64encode(hashlib.sha256(style.encode()).digest()).decode()
            assert "style-src 'sha256-" + digest + "'" in policy_page
            assert "connect-src 'none'" in policy_page and "mailto:official.mtstudio.dev@gmail.com" in policy_page

    csp = {}
    for tag in ["script", "style"]:
        contents = re.search("<" + tag + ">(.*?)</" + tag + ">", html, re.S).group(1)
        digest = base64.b64encode(hashlib.sha256(contents.encode()).digest()).decode()
        assert "sha256-" + digest in html, "Invalid CSP hash: " + tag
        csp[tag + "HashMatches"] = True
    assert "connect-src 'none'" in html
    assert not re.search(r'<script[^>]+src=', html)
    download_url = re.search(r'href="(https://github.com/MT-Studio-dev/Kitna/releases/download/[^\"]+\.apk)"', html).group(1)
    release_tag = download_url.split("/download/", 1)[1].split("/", 1)[0]
    release_body, _, _ = read("https://api.github.com/repos/MT-Studio-dev/Kitna/releases/tags/" + release_tag)
    release = json.loads(release_body)
    assert not release["draft"], "APK release is not public"
    asset = next(asset for asset in release["assets"] if asset["browser_download_url"] == download_url)

    api = "https://digitalassetlinks.googleapis.com/v1/statements:list?" + urlencode({"source.web.site": HOST, "relation": "delegate_permission/common.handle_all_urls"})
    data, _, status = read(api)
    statements = json.loads(data)
    target = association[0]["target"]
    assert any(statement.get("target", {}).get("androidApp", {}).get("packageName") == target["package_name"] and statement["target"]["androidApp"].get("certificate", {}).get("sha256Fingerprint") in target["sha256_cert_fingerprints"] for statement in statements.get("statements", [])), "Google could not retrieve the signing association"
    revision, _, _ = read("https://api.github.com/repos/" + REPOSITORY + "/commits/main")
    proof = {"checkedAtUtc": datetime.now(timezone.utc).isoformat(), "host": HOST, "repository": "https://github.com/" + REPOSITORY, "sourceCommit": json.loads(revision)["sha"], "hostingChecks": checks, "contentSecurityPolicy": csp, "financialDataRequested": False, "digitalAssetLinks": {"httpStatus": status, "associationFound": True, "response": statements}, "packageName": target["package_name"], "certificateSha256": target["sha256_cert_fingerprints"], "certificateScope": "Existing development APK signing identity; Play signing is not configured by this file.", "androidDeviceVerification": {"performed": False, "reason": "This read-only host check does not exercise Android; see separate device QA evidence for device verification."}, "twoAccountAcceptanceTestPerformed": False, "deferredInstallationService": False}
    proof["download"] = {"url": download_url, "publicRelease": release["html_url"], "assetBytes": asset["size"], "githubAssetDigest": asset.get("digest"), "releaseIsPublic": True}
    proof["privacyAndDeletion"] = {"privacyPolicy": HOST + "/privacy/", "accountDeletionRequest": HOST + "/delete-account/", "requestMethod": "User-reviewed email to MT Studio support; manual identity verification and case-specific fulfillment.", "containsFormsOrScripts": False, "actualAccountDeletionPerformed": False}
    destination = source.parent / "verification-v0.7.3.json"
    destination.write_text(json.dumps(proof, indent=2) + "\n", encoding="utf-8", newline="\n")
    return destination


if __name__ == "__main__":
    print(verify())
