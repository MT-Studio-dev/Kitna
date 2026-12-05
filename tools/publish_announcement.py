import json
import os
import time
from pathlib import Path


def announcement(action, title, message, days, run_id, now):
    if action == "Withdraw":
        return None
    if action != "Publish":
        raise ValueError("Choose Publish or Withdraw.")
    title, message = title.strip(), message.strip()
    for value, limit, label in ((title, 100, "Title"), (message, 1500, "Message")):
        if not value or len(value.encode("utf-16-le")) // 2 > limit:
            raise ValueError(f"{label} must contain 1 to {limit} characters.")
    days = int(days)
    if not 1 <= days <= 90:
        raise ValueError("Choose a duration from 1 to 90 days.")
    return {"id": run_id, "title": title, "message": message, "expiresAt": now + days * 86400}


if __name__ == "__main__":
    notice = announcement(os.environ["ACTION"], os.environ.get("TITLE", ""), os.environ.get("MESSAGE", ""),
                          os.environ.get("DAYS", "7"), os.environ["GITHUB_RUN_ID"], int(time.time()))
    target = Path("announcements/current.json")
    target.parent.mkdir(exist_ok=True)
    target.write_text(json.dumps(notice, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
