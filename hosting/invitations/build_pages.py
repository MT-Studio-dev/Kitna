"""Build the exact small, self-contained files published to the owned Pages site."""
from pathlib import Path
import base64
import hashlib
import json


def digest(text):
    return base64.b64encode(hashlib.sha256(text.encode()).digest()).decode()


def build():
    source = Path(__file__).resolve().parent
    output = source.parent / "pages"
    (output / "invite").mkdir(parents=True, exist_ok=True)
    (output / ".well-known").mkdir(parents=True, exist_ok=True)
    css = (source / "invite.css").read_text(encoding="utf-8").strip()
    js = (source / "invite.js").read_text(encoding="utf-8").strip()
    html = (source / "index.html").read_text(encoding="utf-8")
    html = html.replace('  <link rel="stylesheet" href="invite.css">', "  <style>" + css + "</style>")
    html = html.replace('  <script src="invite.js" defer></script>\n', "")
    html = html.replace("script-src 'self'", "script-src 'sha256-" + digest(js) + "'")
    html = html.replace("style-src 'self'", "style-src 'sha256-" + digest(css) + "'")
    html = html.replace("</body>", "<script>" + js + "</script>\n</body>")
    (output / "invite" / "index.html").write_text(html, encoding="utf-8", newline="\n")
    association = json.loads((source / ".well-known" / "assetlinks.json").read_text(encoding="utf-8"))
    (output / ".well-known" / "assetlinks.json").write_text(json.dumps(association, indent=2) + "\n", encoding="utf-8", newline="\n")
    (output / ".nojekyll").write_text("Static MT Studio hosting; preserve .well-known for Android App Links.\n", encoding="utf-8", newline="\n")
    (output / "index.html").write_text('''<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="referrer" content="no-referrer"><title>MT Studio · Kitna</title><style>body{max-width:36rem;margin:10vh auto;padding:24px;font:18px/1.6 system-ui;background:#f7f9fc;color:#182235}h1{line-height:1.2}a{color:inherit;display:inline-block;padding:12px 0;font-weight:700}@media(prefers-color-scheme:dark){body{background:#101722;color:#e6edf7}}</style><h1>Kitna by MT Studio</h1><p>Keep shared expenses simple, with private invitations and a clear view of what you owe.</p><a href="https://github.com/MT-Studio-dev/Kitna">Explore Kitna and download the Android app</a><p>Received an invitation? Open the complete link your friend shared to review it in Kitna.</p><nav aria-label="Kitna information"><a href="/privacy/">Privacy policy</a> · <a href="/delete-account/">Request account deletion</a></nav></html>\n''', encoding="utf-8", newline="\n")
    policy_source = source.parent / "policies"
    policy_css = (policy_source / "policy.css").read_text(encoding="utf-8").strip()
    for route in ["privacy", "delete-account"]:
        page = (policy_source / (route + ".html")).read_text(encoding="utf-8")
        page = page.replace('  <link rel="stylesheet" href="policy.css">', "  <style>" + policy_css + "</style>")
        page = page.replace("style-src 'self'", "style-src 'sha256-" + digest(policy_css) + "'")
        (output / route).mkdir(exist_ok=True)
        (output / route / "index.html").write_text(page, encoding="utf-8", newline="\n")
    return output


if __name__ == "__main__":
    print(build())
