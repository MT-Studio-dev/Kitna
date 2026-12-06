"""Build the small public release index used by the Android updater."""
import json
import os
import re
from pathlib import Path
from urllib.request import Request, urlopen


REPOSITORY = "MT-Studio-dev/Kitna"
PART = r"(0|[1-9][0-9]{0,9})"
VERSION = re.compile(rf"v?{PART}\.{PART}\.{PART}")


def release_index(releases):
    latest = {}
    for release in releases:
        match = VERSION.fullmatch(release.get("tag_name", ""))
        preview = release.get("prerelease")
        if not match or release.get("draft") is not False or not isinstance(preview, bool):
            continue
        version = tuple(map(int, match.groups()))
        if max(version) > 2147483647 or (preview in latest and version <= latest[preview][0]):
            continue
        latest[preview] = (version, release)

    index = []
    for _, release in sorted(latest.values(), key=lambda item: item[0], reverse=True):
        name = "Kitna-" + release["tag_name"].removeprefix("v") + ".apk"
        assets = [
            {k: a[k] for k in ("name", "size", "browser_download_url", "digest") if k in a}
            for a in release["assets"] if a["name"] in (name, name + ".sha256")
        ]
        index.append({"tag_name": release["tag_name"], "draft": False, "prerelease": release["prerelease"],
                      "body": (release.get("body") or "")[:8000], "assets": assets})
    return index


def published_releases(token):
    for page in range(1, 11):
        url = f"https://api.github.com/repos/{REPOSITORY}/releases?per_page=100&page={page}"
        request = Request(url, headers={"Authorization": f"Bearer {token}", "Accept": "application/vnd.github+json",
                                        "User-Agent": "Kitna-release-index", "X-GitHub-Api-Version": "2022-11-28"})
        with urlopen(request, timeout=30) as response:
            entries = json.load(response)
        yield from entries
        if len(entries) < 100:
            return
    raise ValueError("The release list exceeded 1,000 entries.")


if __name__ == "__main__":
    entries = release_index(published_releases(os.environ["GITHUB_TOKEN"]))
    Path("releases/update-feed.json").write_bytes((json.dumps(entries, ensure_ascii=False, indent=2) + "\n").encode("utf-8"))
