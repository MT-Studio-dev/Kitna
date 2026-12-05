# Send an in-app announcement

People using Kitna 0.8.6 or newer can see an announcement when they open the app online. Use a short title and a message that makes sense to everyone, such as an event time with its time zone. The message is public.

1. Sign in to GitHub with write access to this repository and open [Publish announcement](https://github.com/MT-Studio-dev/Kitna/actions/workflows/publish-announcement.yml).
2. Choose **Run workflow** on **main**. Select **Publish**, enter your title and message, and choose how many days it should be available (1–90).
3. Click **Run workflow** and wait for the green check. The message is available on the next launch or return to the app once GitHub serves the updated file. GitHub caching can take a few minutes.

Each installation shows the current message until the reader taps **Got it** or dismisses it. Publishing another message replaces it and gives the new message its own acknowledgement. To end an event early, run the same workflow with **Withdraw**. You can leave the title and message empty.

Update notices come from the release channel each person selected in **App updates**. Kitna shows the update first if an update and announcement are both waiting. Both appear on the home screen, after setup and permission prompts. The announcement works with or without a Kitna account or Android notification permission.
