# Facet Files (فایل‌نما)

One 4 MB app in place of four: file manager, gallery, music player and video player. Short of space? Install it and remove the others. No ads.

What others do not have: it reads the name of a film or series by itself and **finds the subtitles on the internet**.

<p>
<img src="pictures/1.webp" width="19%" alt="Gallery"> <img src="pictures/2.webp" width="19%" alt="Video"> <img src="pictures/3.webp" width="19%" alt="Files"> <img src="pictures/4.webp" width="19%" alt="Music player"> <img src="pictures/5.webp" width="19%" alt="Drawing on a photo">
</p>

**[Download the APK](https://github.com/Sajjad-Majdi/Facet-Files/releases/latest)** (Android 11 or newer, 64-bit ARM)

## What it does

- **Files:** folders, free space, zip and unzip, rename many files at once, a text and a PDF reader.
- **Gallery:** photos and videos by day, month and year, albums, people and documents found on the phone, a photo editor with crop, light, drawing and text, a video editor with trim, crop, speed, sound and colour.
- **Music:** songs, albums, artists, playlists, lyrics, equalizer, sleep timer, home screen widget.
- **Video:** films and series with "continue watching", subtitles from the phone or the internet, AC3 and DTS sound.
- **For all four:** one search (typed or spoken), one trash, one tray to collect files and move them together.
- **Persian and English**, light and dark.

The app needs the "all files access" permission, because it is a file manager. It uses the internet only to find subtitles (the name of the film is sent) and to play a film from a link that you give it.

## Build

Needs JDK 17 or newer and the Android SDK (platform 37).

```sh
./gradlew :app:assembleSiteRelease   # :app:assembleStoreRelease for app stores: without the updater
./gradlew testDebugUnitTest
```

Without your own key in `android/key.properties` the release build is signed with the debug key.

| Path | What |
| --- | --- |
| `core` | Index, file work, tags, playback engine, subtitles |
| `design` | Colours, type, motion and shared parts |
| `files`, `gallery`, `music`, `video` | The four pages |
| `app` | The frame around them, settings, search |

## Licence

Copyright (C) 2026 Sajjad Majdi. Free software under the [GNU General Public License, version 3 or later](LICENSE). It comes without any warranty.

It uses [AndroidX Media3](https://github.com/androidx/media) and Jetpack Compose (Apache 2.0), the BlazeFace model of [MediaPipe](https://github.com/google-ai-edge/mediapipe) (Apache 2.0, run by the small engine in `gallery/src/main/jni`), Google's [EmbeddingGemma 2](https://huggingface.co/google/embeddinggemma-2) model for smart photo search (Apache 2.0, downloaded only when the search is switched on), [FFmpeg](https://ffmpeg.org) through [jellyfin-androidx-media](https://github.com/jellyfin/jellyfin-androidx-media) (GPLv3) and the [Estedad](https://github.com/aminabedi68/Estedad) font (SIL Open Font License 1.1).

The films in the pictures (Tears of Steel, Sintel, Big Buck Bunny, Cosmos Laundromat) are by the Blender Foundation, CC BY.
