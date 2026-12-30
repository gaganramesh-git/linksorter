<img src="docs/logo.svg" width="120" alt="">

# Link Sorter

A free Android app for the links you save and then forget. Share a link to it from Facebook, Instagram,
YouTube, X, LinkedIn or anywhere else, or bring in the ones buried in a WhatsApp chat. It works out what
each one is about, sorts it, and brings a few back every evening.

**[Download for Android](https://github.com/gaganramesh-git/linksorter/releases/latest/download/LinkSorter.apk)** · [How to install](#download) · [Bring in your WhatsApp links](#bring-in-your-whatsapp-links)

<p>
<img src="docs/tonight.png" width="32%" alt="The home screen: three links for tonight as coloured cards, then search, categories and all links">
<img src="docs/list.png" width="32%" alt="Links in Kannada, Hindi and English, each with its own category and colour">
<img src="docs/move.png" width="32%" alt="Choosing a different category for a link, or making a new one">
</p>

<sub>The posts in these screenshots are made up.</sub>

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

1. On your phone, tap the link above. If Chrome warns about the file, tap **Download anyway**.
2. Open **LinkSorter.apk** from your downloads.
3. Android may say your browser isn't allowed to install apps. Tap **Settings**, turn on **Allow from this source**,
   then go back.
4. Tap **Install**. If Play Protect says it doesn't know the app, tap **More details**, then **Install anyway**.

You see these warnings because the app isn't from the Play Store. The wording differs a little between phones.
Afterwards, you can turn **Allow from this source** off again.

**First steps**

- In Facebook, Instagram, YouTube or any other app, tap **Share** and choose **Link Sorter**.
- To bring in the links already in a WhatsApp chat, follow [the steps below](#bring-in-your-whatsapp-links).
- Xiaomi, realme and some other phones stop apps in the background. If the 8 pm reminder doesn't come, turn on
  **Autostart** for Link Sorter in your phone's settings.

Only download the app from this page. Every version is signed with the same key, whose SHA-256 fingerprint is:

```
f925a012149ea5386109068182b906b46e630fba3dca064f9579cf779703fd3f
```

## Bring in your WhatsApp links

Do you send links to yourself, or have a chat full of them? You can bring them all in at once. It takes about a
minute. Install Link Sorter first, so that WhatsApp can offer it in step 5.

**In WhatsApp**

1. Open the chat that has your links. The chat with yourself shows **(You)** next to your name.
2. Tap **⋮** at the top right.
3. Tap **More**, then **Export chat**.
4. If WhatsApp asks, choose **Without media**. Links are text, so you don't need the photos and videos.
5. A list of apps opens. Pick **Link Sorter**. If you don't see it, scroll along the list or tap **More**.

**In Link Sorter**

6. It shows how many links it found. Choose **Last 6 months** or **Everything**.
7. Tap **Import**. Titles, pictures and categories fill in over the next few minutes. You can close the app meanwhile.

**Good to know**

- **Your messages stay private.** The export goes from WhatsApp to Link Sorter on your own phone. The app keeps only
  the links, never the messages, names or numbers.
- **Pick Link Sorter, not a person.** The same list also shows people and other apps, and picking one of those would
  send them your chat.
- **Nothing changes in WhatsApp.** Exporting makes a copy. Your chat stays as it is.
- **Do it again whenever you like.** Links you already have are skipped.
- **No Export chat option, or it's blocked?** Check whether **Advanced chat privacy** is on for that chat, because it
  stops exports. In a group, someone else may have turned it on.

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
