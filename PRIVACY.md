# Bolkey privacy policy

Last updated: 16 December 2026. Applies to Bolkey 0.7.15 and later.

## The short version

Bolkey keeps what you say and type on your phone. It has no account, no ads, no analytics and no tracking. It sends nothing anywhere by itself.

Bolkey goes online only in three cases, and only when you ask:

1. **Downloads.** Speech models and Clean-up models come from Hugging Face (huggingface.co). Language packs come from GitHub (raw.githubusercontent.com).
2. **Web search.** When you use the search panel, your search words go to DuckDuckGo (lite.duckduckgo.com).
3. **Things you share.** When you tap Share (a note, a crash log), you pick the app and you send it.

## What stays on your phone

- Your voice. Speech is turned into text on the phone. Audio is never uploaded.
- What you type and dictate.
- Words Bolkey learns from your typing, your fixes, tap positions (if you turn that on), clipboard history, snippets and recent emoji.
- Quick Notes and their audio. They are saved only when you tap Save, in the folder you pick. Until then an unsaved note stays as a private draft inside Bolkey, so it is not lost.
- Clean-up. The text model runs on the phone.
- The crash log (see below).

In password fields and incognito mode (yours or the app's), Bolkey learns nothing and saves nothing: no learned words, no clipboard history, no recent emoji, no drafts.

Android's own phone backup and phone-to-phone transfer do not copy Bolkey's data. To move it, use Settings > Backup, which writes a file to a place you pick.

## What goes online, and what the other side sees

| When | Where | What they get |
|---|---|---|
| You download a speech model or a Clean-up model | Hugging Face | Which file you download, your IP address, and what Android's download service sends (for example, its user agent). |
| You tap Check under Find more models | Hugging Face | A request for the public list of speech models, and your IP address. |
| You download a language pack | GitHub | Which pack you download, and your IP address. |
| You search with the web search panel | DuckDuckGo | Your search words, your IP address and the browser details of Android's web view. See [DuckDuckGo's privacy policy](https://duckduckgo.com/privacy). The panel keeps no history and wipes its cookies and cache when it closes. Tapping a result types its link; holding a result opens it in your own browser. |

Bolkey does not add your name, contacts, typed text or any ID to these requests. Each service handles requests under its own privacy policy.

## Crash log

When Bolkey crashes, it saves the technical details (a stack trace) in its private storage on the phone. Android also keeps a short list of why the app stopped. Bolkey does not send either one.

Settings > About > Crash log shows the full log: the app version, the phone model, the Android version, free memory, and the technical details. If you want to help fix a problem, tap Share and send it yourself, or save it to Downloads. You can clear the saved crashes there too.

## Permissions

- **Microphone:** to hear you, only while the mic is on.
- **Internet:** for the downloads and web search above.
- **Notifications and foreground service (microphone):** to keep a Quick Note recording with the screen off, with a Stop button in the notification.
- **Vibration and wake lock:** key feedback, and to keep a recording going.

Bolkey does not ask for contacts, location, or access to all your files.

## Android's keyboard warning

When you turn on any keyboard, Android warns that it can collect what you type, including passwords. This is true of every keyboard. Bolkey keeps what you type on the phone, as described above, and the source code is public so anyone can check.

## Children

Bolkey is not made for children and does not knowingly collect anything from anyone.

## Changes

Changes to this policy appear in this file, in the public repository, with the release that brings them.

## Contact

Open an issue at [github.com/shrikant-joshi/bolkey](https://github.com/shrikant-joshi/bolkey/issues).
