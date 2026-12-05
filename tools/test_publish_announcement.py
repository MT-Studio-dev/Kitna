import unittest

from publish_announcement import announcement


class PublisherTest(unittest.TestCase):
    def test_published_text_and_expiry_match_the_phone_format(self):
        note = announcement("Publish", " Weekend meetup ", "Meet on Friday!\nBring a friend.", "7", "123", 100)
        self.assertEqual(note, {"id": "123", "title": "Weekend meetup", "message": "Meet on Friday!\nBring a friend.",
                                "expiresAt": 100 + 7 * 86400})

    def test_invalid_inputs_are_rejected_before_the_feed_changes(self):
        for title, message, days in [("", "Body", "7"), ("Title", " ", "7"), ("Title", "a" * 1501, "1"),
                                     ("🎉" * 51, "Body", "7"), ("Title", "Body", "0"), ("Title", "Body", "91")]:
            with self.subTest(title=title, days=days), self.assertRaises(ValueError):
                announcement("Publish", title, message, days, "123", 100)

    def test_withdrawal_clears_the_feed_without_requiring_message_fields(self):
        self.assertIsNone(announcement("Withdraw", "", "", "", "123", 100))
