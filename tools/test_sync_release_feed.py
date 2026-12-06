import unittest

from sync_release_feed import release_index


def release(tag, preview=False, draft=False):
    name = "Kitna-" + tag.removeprefix("v") + ".apk"
    url = f"https://github.com/MT-Studio-dev/Kitna/releases/download/{tag}/{name}"
    return {"tag_name": tag, "draft": draft, "prerelease": preview, "body": "Release notes",
            "assets": [{"name": name, "size": 100, "browser_download_url": url, "digest": "sha256:" + "a" * 64},
                       {"name": name + ".sha256", "size": 85, "browser_download_url": url + ".sha256"},
                       {"name": "test-report.json"}]}


class ReleaseFeedTest(unittest.TestCase):
    def test_highest_numeric_version_in_each_channel_includes_only_its_apk_and_checksum(self):
        stable, preview = release("v0.8.10"), release("v0.9.1", preview=True)
        rows = release_index([stable, release("v0.8.9"), release("v0.9.0", preview=True), preview,
                              release("v9.0.0", draft=True), release("v1.2.0-rc1")])
        self.assertEqual([r["tag_name"] for r in rows], ["v0.9.1", "v0.8.10"])
        self.assertEqual(rows[0]["assets"], preview["assets"][:2])
        self.assertEqual(rows[1]["assets"], stable["assets"][:2])
        self.assertEqual(release_index([]), [])

    def test_removing_a_release_exposes_the_previous_published_version(self):
        older, newest = release("v0.8.6", preview=True), release("v0.8.7", preview=True)
        self.assertEqual(release_index([older, newest])[0]["tag_name"], "v0.8.7")
        self.assertEqual(release_index([older])[0]["tag_name"], "v0.8.6")
