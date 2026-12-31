<div align="center">

# 🎵 PEACE MUSIC

**一款仿 Apple Music 风格的开源音乐播放器**

[![Platform](https://img.shields.io/badge/platform-Android-blue.svg)](https://www.android.com/)
[![Language](https://img.shields.io/badge/language-Kotlin-purple.svg)](https://kotlinlang.org/)
[![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-green.svg)](https://developer.android.com/jetpack/compose)
[![HyperLyric](https://img.shields.io/badge/lyric-HyperLyric-red.svg)](https://github.com/limczhh/HyperLyric)
[![License](https://img.shields.io/badge/license-Source%20Available-orange.svg)](#许可证)

**🚀 本分支：feat/cloud-lyric-engine（HyperLyric 歌词直连 + cloud 双源兜底）**

</div>

> ⚠️ **免责声明**：本项目为个人学习与技术研究性质的开源项目，**不内置、不存储、不分发任何音乐资源**，仅提供播放器界面与交互实现。音乐内容通过公开接口在线检索，请遵守当地法律法规，支持正版音乐。项目与任何音乐平台无官方关联。

---

## 🎙️ 本分支新增

### HyperLyric 歌词直连
默认向系统 MediaSession 发布 `lyricInfo`（`lyric` / `rawLyric` 逐字 / `translationLyric` 翻译 / `roma` 罗马音），HyperLyric（**Metadata 源**）与 ColorOS 锁屏直接读取，**开箱即用，无需任何开关**。

### cloud-lyric-engine 完整歌词引擎
内置 [tomakino/LyricProvider](https://github.com/tomakino/LyricProvider) 的 cloud-lyric-engine，服务端拿不到歌词时自动兜底：
- **QQ 音乐源**：QRC 逐字歌词解密（DES + zlib）+ 歌词下载
- **LRCLIB 源**：公开 API，零签名
- 保留 **逐字 / 翻译 / 罗马音** 能力

### 自动构建 + 发版
push `v*` tag 即自动构建并发布两个 APK：
- `app-normal-debug.apk` —— 原版（`com.tencent.qqmusic`）
- `app-coexist-debug.apk` —— 共存版（`com.peace.nativeapp`，可与原版同装）

---

## 📱 界面

| 首页 | 歌曲播放页 | 沉浸式歌词 |
| :---: | :---: | :---: |
| <img src="docs/images/01-home.jpg" width="200"/> | <img src="docs/images/02-player.jpg" width="200"/> | <img src="docs/images/03-lyrics.jpg" width="200"/> |

---

## 🔧 基本

### 技术信息
- **Jetpack Compose** + **Material 3** 全声明式开发
- 最低 **Android 8.0（API 26）**，`targetSdk 35`，`compileSdk 37`
- **Kotlin** 编写，AGP 9.1.0 + Kotlin 2.4.21
- 播放内核基于 **Media3 / ExoPlayer**，支持后台播放与 MediaSession

### 功能信息
- 高度还原 Apple Music 风格 UI，液态玻璃 Dock、弹簧动画、共享元素转场
- 多平台聚合搜索（网易云 / QQ / 酷狗 / 酷我 / 汽水 / 波点）
- 逐字歌词（YRC）渲染：扫色前沿、辉光、景深虚化、弹簧跟随
- 歌词智能音译：日语罗马音 / 粤语拼音 / 韩语罗马音，支持翻译与字号实时切换
- **服务端无词时 cloud 双源兜底（QQ音乐 + LRCLIB）**
- **HyperLyric / ColorOS 锁屏歌词直连（lyricInfo）**
- 封面取色、音质档位降级、账号系统、歌单同步、本地音乐扫描等
- ⚠️ 仍处于开发阶段，可能存在若干 Bug

---

## 🏗️ 实现原理

- **UI 层**：Jetpack Compose + Material 3，`AnimatedContent` / `SharedTransitionLayout` 页面与共享元素转场。
- **播放层**：Media3 ExoPlayer + MediaSessionService，PlayQueue 管理队列与自动下一首。
- **歌词层**：自研 `LyricParser` 解析 LRC / YRC / QRC；`cloud-lyric-engine`（qrckit + lrckit + QQ/LRCLIB 双源）兜底；`ColorOsLyricPayload` 构造 `lyricInfo` 发布到 MediaSession。
- **数据层**：OkHttp + Moshi，SharedPreferences 持久化，本地缓存加速秒开。

---

## 🙏 致谢

### 项目
| 项目 | 说明 | 链接 |
| :--- | :--- | :--- |
| Sonify | 逐字歌词渲染引擎，本 App 歌词核心 | [GitHub](https://github.com/XiaoZhi0729/Sonify) |
| LyricProvider | cloud-lyric-engine 歌词引擎（QQ音乐 + LRCLIB 双源） | [GitHub](https://github.com/tomakino/LyricProvider) |
| HyperLyric | 系统级歌词显示（本 App 向其发布 lyricInfo） | [GitHub](https://github.com/limczhh/HyperLyric) |
| Flamingo | 仿 Apple Music 播放器，歌词解析排版与界面参考 | [GitHub](https://github.com/Yos-X/FlamingoHere) |
| Backdrop | 液态玻璃与背景模糊采样 | [GitHub](https://github.com/Kyant0/Backdrop) |

### 开源库
| 库 | 用途 | 链接 |
| :--- | :--- | :--- |
| Jetpack Compose | 声明式 UI | [AndroidX](https://github.com/androidx/androidx) |
| Media3 / ExoPlayer | 播放内核与 MediaSession | [AndroidX Media](https://github.com/androidx/media) |
| lyricon | 统一歌词模型（RichLyricLine / LyricWord） | [Maven Central](https://central.sonatype.com/artifact/io.github.proify.lyricon.lyric/model) |
| kotlinx-serialization | JSON 序列化 | [GitHub](https://github.com/Kotlin/kotlinx.serialization) |
| Coil / OkHttp / Moshi / Palette | 图片加载 / 网络 / JSON / 取色 | 见原 README |

---

## 📄 许可证

本项目源码以「Source Available」形式公开，仅供个人学习与技术研究参考。未经许可不得用于商业用途。第三方库各自遵循其原始许可证。

---

<div align="center">

Made with ❤️ by PEACE MUSIC

</div>
