# Release notes

## 0.7.18

All changes since 0.7.16, the last public release.

**Before you update**
- Copied text now clears itself from the clipboard panel 20 minutes after you copy or paste it. Pin the items you want to keep, or change the time in Settings > Typing > Clear copied text (10, 20 or 30 minutes, or never).

**New**
- Themes: Calm (the look so far, still the default), Wren, Ink, Dusk, Clay, Mist, and My wallpaper (colors from your wallpaper, Android 12 or later). Each has a light and a dark version. Pick one in Settings > Look and feel.
- Key layouts: put the symbols where Gboard, SwiftKey, Samsung Keyboard or iPhone have them (Settings > Look and feel > Key layout, with a live preview). The setup guide also asks which keyboard you used before. Letters do not move, so your tap calibration stays valid. Bolkey's own layout is still the default. The Samsung and iPhone layouts are close, but some keys on their second symbols page may differ.
- Indian names and places: about 10,900 common ones are built in. Autocorrect and the red underline leave them alone, and the strip suggests them with a capital. On when the English spelling is India or the Hinglish pack is in use. For typing only, not for dictation.
- Your own words in dictation: edit a word in Settings > Learned words, or add one, to have dictation spell it your way. You can also list what it is often heard as (for example "bulky" for "Bolkey").
- The newest copied text shows in the top bar when no words are suggested. Tap it to paste. Not shown in password fields.

**Changes**
- Autocorrect and the red underline leave swear words and body words alone. Bolkey does not suggest them in English.
- Copied text that clears itself also leaves Android's own clipboard. Pinned items, rescued dictations and Clean-up originals stay.
- A clipboard item you delete no longer comes back when you open the panel. Copied pictures no longer show as an address.
- Whisper voice models no longer cut off fast speech.

## 0.7.16

All changes since 0.7.4, the last public release.

**New**
- Clean-up: a small language model, downloaded like a voice model, tidies a rambling dictation on the phone. Nothing leaves the phone. Get a model in Settings > Clean-up (SmolLM3 3B, SmolLM3 3B fast, or Qwen3 1.7B; 1.1 to 1.9 GB). The speed test there shows how fast it runs on your phone. Android 13 or later.
- Clean-up in Quick Note: after you dictate a note, tap "Clean up". The original and the cleaned text show side by side. Tap the one to keep. Nothing is saved until you tap Save.
- Clean-up in the keyboard: the wand key, first in the top bar, cleans the selected text, or all the text in the box. Tap "Use cleaned" to replace it, or "Keep original". The original goes to the clipboard panel. Not shown in password fields.
- Clean-up styles: Tidy, Concise, Bullet points, Formal, or your own instruction (Settings > Clean-up > Style). Style chips above the side-by-side view run Clean-up again in another style.
- Once you have used Clean-up, the model loads in the background after a long dictation, so Clean-up starts writing sooner.
- Web search: the magnifier key opens a search panel inside the keyboard. Selected text fills the search box. Results come from DuckDuckGo, with sponsored results hidden. Tap a result to type its link into the app; hold it to open it in the browser. Nothing is sent until you tap Search, and nothing is kept when the panel closes. Not shown in password fields or incognito.
- English spelling: US, UK or India (Settings > Typing > Suggestions). UK and India rank British spellings first ("colour", "centre"); India also knows words like "crore" and "prepone". The default follows your phone's region. US spellings are never autocorrected.
- Learned words is now a clean-up tool: filter, sort (most used, least used, used recently, not used lately, A to Z), a "Likely junk" filter, select many at once, select by how often used, and Undo for 10 seconds after any delete.
- Hindi and Marathi: the strip shows 3 Devanagari words. A new expand button opens a grid of up to 48 choices; it also works for Hinglish and the other language packs. Bigger word lists: 150,000 Hindi and Marathi words, 100,000 Hinglish spellings. Settings > Languages offers the update for packs installed before.
- Space above the navigation bar (Settings > Look and feel): add a small gap so a low tap on Enter or Space does not press Back or Home. Off by default.
- Crash log: Settings > About > Crash log shows the exact report, with Share, Save to Downloads and Clear.
- A privacy policy (PRIVACY.md) explains what Bolkey keeps and what goes online.

**Changes**
- Punctuation hugs the word: "word ," becomes "word, " for , . ! ? ; and :. Smileys like ":)" stay as typed. Only in normal text fields.
- After you type . , ! ? ; : or a quote mark on the symbols page, the keyboard goes back to letters (not inside numbers like 3.5 or 12:30).
- Autocorrect only fixes a word you just typed in full on the keys. It never changes a word you tapped on, a dictated word, or a word you partly retyped. If you change a fixed word back by hand, it stays as you wrote it.
- The top bar scrolls sideways when its icons do not all fit. A small arrow shows the side with more icons.
- Bolkey no longer asks for All files access. Models live only in Bolkey's own storage. If you used models from your own folder, Bolkey offers to import them (it checks free space first) or forget them.
- Every model file is checked (SHA-256) after download, after import and before first use. A damaged file is removed and reported, instead of crashing.
- The setup guide shows the download size and the free space on the phone, and warns before space runs out.
- TalkBack: all keys can be typed with TalkBack. The mic, the status line and the voice model chip are read out. Touch targets are at least 48 dp.

## 0.7.4

All changes since 0.5.3, the last public release.

**New**
- Quick Note: one tap to dictate a note, from a home-screen widget, a Quick Settings tile (works on the lock screen) or a long-press on the Bolkey icon. Bolkey listens at once. When you stop, you choose Save, Share, Copy or Discard. Nothing is saved until you tap Save, and the first Save asks which folder to use.
- Notes are Markdown files with front matter (time, model, length, tag), named like "2026-12-03 2014 Call Ravi about the.md". Pick any folder, for example an Obsidian vault, in Settings > Quick Note.
- Keep audio (on by default): the recording is saved as .m4a in an "audio" folder and plays inside the note in Obsidian. Audio quality: Standard (16 kHz, about 15 MB per hour) or High (48 kHz, about 70 MB per hour, for media work).
- A note keeps recording with the screen off. Until you choose, the note is kept privately inside Bolkey (updated at every pause), so a crash or a closed sheet loses nothing: the next Quick Note shows it again with Save and Discard.
- Spell check: Bolkey can underline words it does not know in any app and offer its closest words on tap. Turn it on in Settings > Typing > Underline unknown words (it opens Android's spell checker setting; pick Bolkey there).
- Fix a word in place: put the cursor anywhere in a word and the suggestion strip shows fixes for that word. Tap one to replace the whole word.
- Find more models: in Voice models, tap Check to list speech models from the Hugging Face Open ASR Leaderboard that can run on the phone, with error rate, size and licence. Download one like any other model.
- Whisper and Canary speech models are supported. Long recordings are cut into pieces of 25 seconds or less for them.
- Emoji search: in the emoji panel, tap the magnifier and type a word like "heart" or "pizza".
- Smart emoji: while you type a word, an emoji that matches it (or the one you use most) shows next to the suggestions. Tap it to add it after the word.
- Incognito: tap the hat-and-glasses key in the top bar, or use Settings > Typing. While it is on, nothing is learned or kept: no learned words, typing fixes, clipboard history, recent emoji or dictation drafts. It stays on until you turn it off.
- The globe key shows the language in use: EN, HING, हिं, मरा, ES and so on.

**Changes**
- "Period" is no longer a voice command, because it is too common as a plain word ("trial period"). Say "full stop" to type a full stop.
- Learned words now lists only your own words, the ones not in the dictionary. Common words you type still move up in suggestions, but no longer fill the list.
- A suggestion you tap is never learned. If it replaces a typo you left earlier, the typo is forgotten and remembered as a fix.
- The voice model chip shows only on the mic screen. The top-bar icons share the space evenly.

**Fixes**
- A dictation is no longer lost when the screen turns off. The screen stays on while Bolkey listens or writes down. If the keyboard closes mid-dictation (power button, app switch), Bolkey stops and keeps what you said: it is typed when you come back to the same text box, or put on the clipboard if you open another one.
- Long dictations are saved on the phone piece by piece. If Android ends the keyboard, the saved text goes to the clipboard the next time the keyboard opens. Password and incognito fields are never saved.
- Filler removal no longer deletes real words that look like fillers: "the ER", "UM", "ERM", "35 mm", "5 Ah" and "to err" stay.
- After "scratch that", the next sentence starts with a capital ("We met. We left.", not "We met. we left.").
- "literal" always types the command words, also when that type of command is switched off ("say literal comma" gives "say comma").
- "next item" continues a numbered or bulleted list on the fresh line after you press Enter.
- The note that names the new language (and the incognito and voice model notes) stays on screen and points at the key you tapped.

## 0.5.3 (first public release)

Bolkey is a voice-first Android keyboard. All speech recognition runs on the phone.

**Getting started**
- A setup guide on first open: turn Bolkey on, switch to it, allow the mic, and download an English model.

**Voice**
- Tap the mic, speak, tap again. The text lands at the cursor, with capitals that fit the sentence.
- Voice commands: say "comma", "full stop", "new line", "new paragraph", "bullet point" or "scratch that". Say "literal" first to type the word itself. Turn groups on or off in Settings > Voice.
- Download speech models in the app: Fluid Speech Pro, Parakeet TDT v2 and Moonshine for English, Shruti for Hindi and Marathi.
- Each app can remember its own model.
- "Um", "uh", "er" and "hmm" are left out. The eraser key removes "like", "kind of", "sort of" and "ah" from your last dictation, and a second tap puts them back.
- Undo and redo, one dictation at a time.
- The model can be freed from memory when you are not using it.

**Keys**
- Suggestions and autocorrect that adjust to how often you undo a fix. Words you use are learned on the phone. You can see and delete them in Settings > Typing > Learned words.
- Hold a letter for its number, symbol or accents. Hold the currency key for $ € £ ¥.
- Touches in the gaps between keys go to the nearest key.
- Tap calibration (Settings > Typing > Tap accuracy). Learning from normal typing is off unless you turn it on.
- Slide on the space bar to move the cursor. Slide left from Backspace to select and delete whole words.
- Shift with text selected changes it to lowercase, UPPERCASE or Title Case.
- Snippets and clipboard history, two items to a row.
- Layouts that fit the field: email, web address, number, phone and date.
- One-handed mode, light and dark themes, four keyboard heights.

**Languages**
- English built in. Download packs for Hinglish, Hindi and Marathi (phonetic), Spanish, French, German, Portuguese, Italian, Indonesian, Dutch, Turkish and Polish.

**Backup**
- Settings > Backup saves your learned words, typing fixes, snippets, pinned clips, tap calibration and settings to one file you choose. Restore it on a new phone, or after a reinstall. Voice models and language packs are not in the file; download them again.

**Privacy**
- Speech is turned into text on the phone. The app goes online only to download models and language packs.
- Password and incognito fields: nothing is learned and the clipboard is not saved.
- Learned words, clipboard history and snippets are not copied to Google backups or a new phone. Only a backup file you make yourself holds them.

**Known limits**
- arm64 phones on Android 10 or later only.
- A recording stops at 120 seconds.
- No live text while you speak, by design. A ring shows that Bolkey is listening.
