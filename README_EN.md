<div align="center">

# 🎵 PEACE MUSIC

**An open-source music player inspired by Apple Music**

[![Platform](https://img.shields.io/badge/platform-Android-blue.svg)](https://www.android.com/)
[![Language](https://img.shields.io/badge/language-Kotlin-purple.svg)](https://kotlinlang.org/)
[![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-green.svg)](https://developer.android.com/jetpack/compose)
[![License](https://img.shields.io/badge/license-Source%20Available-orange.svg)](#license)

[简体中文](README.md) · [English](README_EN.md) · [Report an Issue](https://github.com/2936844336-cpu/PEACE-MUSIC/issues)

**🚀 [Official Site](https://music.lnjzzyh.xyz/home)** · [GitHub Releases](https://github.com/2936844336-cpu/PEACE-MUSIC/releases) · [⬇️ Download Latest (4.0.0 Next)](https://github.com/2936844336-cpu/PEACE-MUSIC/releases/tag/v4.0.0-Next)

</div>

> ⚠️ **Disclaimer**: This project is a personal, non-commercial open-source project for learning and technical research. It **does not bundle, store, or distribute any music content** — it only implements the player UI and interactions. Music is retrieved online via public APIs. Please comply with local laws and support legitimate music services. This project is not officially affiliated with any music platform.

---

## 📱 Screenshots

A cross-platform music player pursuing the feel of Apple Music, featuring a liquid-glass dock, immersive karaoke lyrics, and multi-platform source aggregation.

| Home | Now Playing | Immersive Lyrics |
| :---: | :---: | :---: |
| <img src="docs/images/01-home.jpg" width="200"/> | <img src="docs/images/02-player.jpg" width="200"/> | <img src="docs/images/03-lyrics.jpg" width="200"/> |

---

## 🔧 Basics

### Tech Stack
- Built entirely with **Jetpack Compose** + **Material 3** (declarative UI)
- Minimum supported version: **Android 8.0 (API 26)**
- Written in **Kotlin**, `targetSdk 35`
- Playback powered by **Media3 / ExoPlayer**, with background playback and MediaSession support

### Package Info
- Size: ~**24 MB**
- Internet connection required for online library, lyrics and covers (local music scanning works offline)
- Only necessary storage / media read permissions are requested

### Features
- Apple Music-style UI with rich motion (liquid-glass dock, spring animations, shared-element transitions)
- Multi-platform aggregated search & playback (NetEase Cloud / QQ Music / Kugou / Kuwo / Qishui / Bodian)
- Karaoke lyrics (YRC): sweep-front highlight, glow, depth-of-field blur, spring-follow scrolling
- Smart lyric transliteration: **Japanese Romaji / Cantonese Jyutping / Korean Romanization**, with real-time translation & font-size toggles
- Inline / external lyrics, LRC / QRC parsing
- Immersive background gradient generated from cover art color extraction
- Quality tier switching with automatic fallback (Master / Hi-Res / Lossless / High / Standard)
- Real-time audio parameter badge (sample rate / bit depth / format)
- Account system, playlist sync, QR login, comments, downloads, sleep timer, EQ presets
- First-launch onboarding (Terms of Service, Privacy Policy, account & appearance setup)
- Local music support: folder scanning, search, online cover/lyric enrichment, direct playback
- ⚠️ Still under active development; some bugs may exist

---

## ✨ Highlights

### Multi-Format Lyric Parsing & Display
Supports both LRC line lyrics and QQ Music YRC word-by-word lyrics, automatically aligning translations and transliterations to the timeline. Lyrics are clickable to seek, auto-scroll with playback, and controls auto-hide in immersive mode.

### Smart Transliteration (Pronunciation)
Automatic pronunciation aids for foreign-language songs:
- **Japanese songs** → Romaji
- **Cantonese songs** → Jyutping
- **Korean songs** → Korean Romanization

Pronunciation, translation and lyric font size can all be toggled/adjusted in real time via a secondary menu opened from the bottom-left button on the player.

### Liquid-Glass Dock
A frosted-glass bottom navigation bar based on Backdrop sampling, with a water-drop slider, refraction and spring interaction — matching the feel of mainstream music apps.

### Immersive Playback
Cover art and title use shared-element morph transitions; the cover scales with playback state; lyrics feature per-word highlighting with depth-of-field blur on neighboring lines; returning from background automatically re-anchors the current line.

### Audio Quality & Effects
Playback URLs are resolved with tiered fallback, and the badge shows the actual playing tier; EQ presets are auto-matched to the song's genre (smart EQ).

---

## 🏗️ How It Works

- **UI layer**: Jetpack Compose + Material 3; `AnimatedContent` / `SharedTransitionLayout` for page and shared-element transitions; `LazyColumn` for long lists.
- **Playback layer**: `Media3 ExoPlayer` + `MediaSessionService` for background playback; play queue handles auto-next and URL pre-resolution with fallback.
- **Lyrics layer**: A custom `LyricParser` parses LRC / YRC / transliteration QRC, converts to the renderer's data model, and `KaraokeLyricsView` draws the word-by-word karaoke effect.
- **Data layer**: `OkHttp` for requests + `Moshi` for serialization; `SharedPreferences` persists token / settings / history; local response caching for instant startup.
- **Color extraction**: `AndroidX Palette` extracts dominant colors from cover art to build the `c1 → c2` vertical gradient background.

---

## 🙏 Acknowledgements

PEACE MUSIC stands on the shoulders of these excellent open-source projects and libraries:

### Projects
| Project | Description | Link |
| :--- | :--- | :--- |
| Sonify | Word-by-word lyric rendering engine (lyrics-ui patched28), the core of this app's lyrics | [GitHub](https://github.com/XiaoZhi0729/Sonify) |
| Flamingo | An Apple Music-style local music player for Android; referenced its lyric parsing/layout approach and playback UI aesthetics | [GitHub](https://github.com/Yos-X/FlamingoHere) |
| kyant0 / Backdrop | Liquid glass & background blur sampling, frosted texture and refraction | [GitHub](https://github.com/Kyant0/Backdrop) |
| Aura Player | Reference for bottom dock and liquid-glass design | [GitHub](https://github.com/ColdP/AuraPlayer) |

### Libraries
| Library | Purpose | Link |
| :--- | :--- | :--- |
| Jetpack Compose | Declarative UI framework | [AndroidX](https://github.com/androidx/androidx) |
| Media3 / ExoPlayer | Playback engine & MediaSession | [AndroidX Media](https://github.com/androidx/media) |
| Coil | Async image loading & caching | [GitHub](https://github.com/coil-kt/coil) |
| OkHttp | Networking & Range audio header probing | [GitHub](https://github.com/square/okhttp) |
| Moshi | JSON parsing | [GitHub](https://github.com/square/moshi) |
| ZXing | QR code generation for login | [GitHub](https://github.com/zxing/zxing) |
| Kotlin Coroutines | Async & concurrency | [GitHub](https://github.com/Kotlin/kotlinx.coroutines) |
| Accompanist | Compose extensions | [GitHub](https://github.com/google/accompanist) |
| Material Color Utilities | Dynamic color & theming | [GitHub](https://github.com/material-foundation/material-color-utilities) |
| AndroidX Palette | Cover color extraction for gradient background | [AndroidX](https://github.com/androidx/androidx) |

---

## 📄 License

The source code is released as "Source Available" for personal learning and technical research only. Commercial use without permission is not allowed. Third-party libraries used in this project are subject to their own licenses — see the links in the Acknowledgements section.

---

<div align="center">

Made with ❤️ by PEACE MUSIC

[简体中文](README.md) · [English](README_EN.md)

</div>
