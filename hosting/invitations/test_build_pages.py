import base64
import hashlib
from pathlib import Path
import re
import unittest
from build_pages import build


class PagesBundleTest(unittest.TestCase):
    def test_inline_security_policy_matches_exact_published_bytes(self):
        output = build()
        html = (output / "invite" / "index.html").read_text(encoding="utf-8")
        for tag, policy in [("script", "script-src"), ("style", "style-src")]:
            content = re.search(r"<" + tag + r">([\s\S]*?)</" + tag + r">", html).group(1)
            digest = base64.b64encode(hashlib.sha256(content.encode()).digest()).decode()
            self.assertIn(policy + " 'sha256-" + digest + "'", html)
        self.assertGreater(html.index("<script>"), html.index("<main>"))
        self.assertNotIn('src="http', html)
        self.assertIn("connect-src 'none'", html)
        self.assertTrue((output / ".nojekyll").is_file())
        self.assertTrue((output / ".well-known" / "assetlinks.json").is_file())

    def test_policy_and_request_pages_do_not_collect_data_or_execute_scripts(self):
        output = build()
        for route in ["privacy", "delete-account"]:
            html = (output / route / "index.html").read_text(encoding="utf-8")
            self.assertNotRegex(html, r"<(script|form|iframe)\b")
            self.assertIn("default-src 'none'", html)
            self.assertIn("connect-src 'none'", html)
            style = re.search(r"<style>([\s\S]*?)</style>", html).group(1)
            digest = base64.b64encode(hashlib.sha256(style.encode()).digest()).decode()
            self.assertIn("style-src 'sha256-" + digest + "'", html)
            self.assertIn("mailto:official.mtstudio.dev@gmail.com", html)
            self.assertIn('href="#main"', html)
        deletion = (output / "delete-account" / "index.html").read_text(encoding="utf-8")
        self.assertIn("associated personal data", deletion)
        self.assertIn("Opening this page or an email draft does not delete anything", deletion)
        self.assertIn("Google password", deletion)
        self.assertIn('href="/privacy/"', deletion)


if __name__ == "__main__":
    unittest.main()
