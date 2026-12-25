# Rustify for Android

**English** · [Русский](README.ru.md)

The phone version of [Rustify](https://github.com/Midasikkk/Rustify), a light Spotify client with a starry sky. Its own screen, its own features, while the regular Spotify app plays the music in the background.

![Home page, player, lyrics and a playlist](docs/screens.png)

**[Download the latest version](https://github.com/Midasikkk/Rustify-Android/releases/latest/download/Rustify.apk)** · [All versions and what's new](https://github.com/Midasikkk/Rustify-Android/releases)

## Features

- Opens at once and is smooth at 120 Hz; the app itself is under 2 MB
- Playlists, search, liked songs, queue, devices, sleep timer. Swipe a song to the right to add it to the queue
- A cover with a light around it, or a ring in the NCS style, that moves with the music
- Lyrics that light up word by word
- Skip parts of a song: mark them once and they are never played again. The window shows the whole song at once if someone has already heard it in Rustify on a computer
- Your own files: add music from the phone, it plays without Spotify. Titles and covers that you changed on the computer are taken over
- See when the music plays on another device, and control it from the phone
- Choose what opens at the start: home, library or any playlist
- Several songs at once, duplicate search, undo
- Songs you already have are marked, even in another version (slowed, sped up, remix)
- Mixes made for you every day and artists you may like
- Friends: see at once what each other plays. Off until you turn them on
- One code connects the phone to [Rustify on the computer](https://github.com/Midasikkk/Rustify): friends, skipped parts, the queue and your own files are shared. A file that you add on one device appears on the other by itself, and your own file that plays on the phone is shown in Discord. The files go through the friends' server: up to 50 MB each, deleted there as soon as the other device has them, or after a week
- Seven themes, and your own: pick the colours or open a theme file from the computer
- English and Russian

## Requirements

- Android 8 or newer
- Spotify Premium and the Spotify app on the same phone: it plays the music
- Your own app on the [Spotify developer site](https://developer.spotify.com/dashboard), free and needed only once. If you use Rustify on the computer, you already have one

## Installation

1. Download [Rustify.apk](https://github.com/Midasikkk/Rustify-Android/releases/latest/download/Rustify.apk) and open it. Android asks whether to allow installing from this source
2. On the developer site open your app, or create one: any name, `http://127.0.0.1:8989/login` in the Redirect URIs field, and mark Web API and Android. Copy its Client ID into Rustify
3. In the same place press Settings → Edit → Android packages and enter the two lines that Rustify shows, the package name and the fingerprint. Press Add, then Save at the bottom
4. Press "Log in to Spotify" in Rustify and agree

When a new version is out, a button to update appears on the home page.

## Build it yourself

You need JDK 21, the Android SDK and Gradle 9.

```
gradle testDebugUnitTest
gradle assembleRelease
```

An app that you build is signed with your own key, so its fingerprint is another one: enter that on the developer site. To try it without an account, build `assembleDebug`, run `python tools/fake.py` (a made-up Spotify, needs Pillow) and `adb reverse tcp:8990 tcp:8990`.

## Credits

Rustify is not affiliated with Spotify. The app talks to Spotify through the official [Web API](https://developer.spotify.com/documentation/web-api) and the [Spotify Android SDK](https://github.com/spotify/android-sdk) (Apache License 2.0), whose library is in `app/libs`.

The starry sky and the theme colors are based on the StarryNight theme from [spicetify-themes](https://github.com/spicetify/spicetify-themes) (MIT). Icons: [Phosphor Icons](https://phosphoricons.com) (MIT, `icons-license.txt`). Lyrics: [LRCLIB](https://lrclib.net). Similar artists: [Deezer](https://www.deezer.com).
