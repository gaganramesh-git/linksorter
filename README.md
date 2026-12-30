<img src="docs/logo.svg" width="120" alt="">

# Link Sorter

A free Android app for the links you save and then forget. Share a link to it from Facebook, Instagram,
YouTube, X, LinkedIn or anywhere else, or bring in the ones buried in a WhatsApp chat. It works out what
each one is about, sorts it, and brings a few back every evening.

- **Sorts by meaning, on your phone.** A small language model runs inside the app. It was tested mainly on
  Kannada, Hindi and English posts, and knows some Telugu and Tamil.
- **No fixed set of folders on screen.** It knows 39 topics and shows only those your links land in. Make your
  own category, and similar links can follow.
- **Tonight:** a few links to catch up on, and a reminder at 8 pm.
- **Search** across everything, including links you've marked done.
- **Backup and restore** to a file you keep, for moving to another phone.
- **WhatsApp import** through WhatsApp's own "Export chat". Only the links are kept, never the messages.

No server, account, ads or API key.

## Download

**[Download LinkSorter.apk](https://github.com/gaganramesh-git/linksorter/releases/latest/download/LinkSorter.apk)** (153 MB, Android 8 or newer)

Open the file on your phone and allow the install when Android asks. Play Protect may warn that it doesn't know
the app, because it isn't from the Play Store. Only download it from this page. Every version is signed with the
same key, whose SHA-256 fingerprint is:

```
f925a012149ea5386109068182b906b46e630fba3dca064f9579cf779703fd3f
```

## Privacy

Your links and their categories stay on the phone. To read a title and picture, the app opens each link's own
website (for X and YouTube, their public oEmbed service), so those sites see a visit from your phone.

## Limits

- On 126 real posts held back while tuning, 87% landed in the right category. On 39 others, it was 79%. These are
  one person's hand labels on posts from one phone, so expect different numbers on yours.
- Posts that need a login, common on Facebook, can't be read. They stay in the list without a title.
- It reads words, not pictures. A post with only hashtags goes to "Unsure".
- The app is about 153 MB, because the model is inside it. It needs Android 8 and a 64-bit phone.
- Uninstalling deletes your links, so back them up first. The backup is a plain file that anyone who has it can read.
- Known failing test: `MainScreenTest` times out at the link menu. The menu has been checked by hand on a phone.

## Build

You need JDK 17 and Android SDK 34, with `ANDROID_HOME` set.

```bash
./gradlew :app:assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
./gradlew :core:test :app:testDebugUnitTest
```

`env.sh` is only for a toolchain kept in a `../toolchain` folder.

## Layout

| Folder | What |
|---|---|
| `core` | Plain Kotlin: link cleaning, chat reading, page previews, sorting |
| `app` | Android: screens, sharing, import, storage, background reading, reminder |
| `tools` | Topics, words, and the script that builds the files in `app/src/main/assets` |
| `eval` | Checks for the older word rules, which are now the fallback when the model can't place a link |

To improve sorting, edit `tools/topics.json` and `tools/words.json`, then run `tools/build_model.py`.
The goal and rules for `eval` are in [GOAL.md](GOAL.md) and [eval/SPEC.md](eval/SPEC.md).

## Licence

[MIT](LICENSE). The model is a trimmed copy of
[multilingual-e5-small](https://huggingface.co/intfloat/multilingual-e5-small) (MIT), using the
[ONNX conversion by Xenova](https://huggingface.co/Xenova/multilingual-e5-small).
