<div align="center">

# 🎵 PEACE MUSIC

**一款仿 Apple Music 风格的开源音乐播放器**

[![Platform](https://img.shields.io/badge/platform-Android-blue.svg)](https://www.android.com/)
[![Language](https://img.shields.io/badge/language-Kotlin-purple.svg)](https://kotlinlang.org/)
[![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-green.svg)](https://developer.android.com/jetpack/compose)
[![License](https://img.shields.io/badge/license-Source%20Available-orange.svg)](#许可证)

[简体中文](README.md) · [English](README_EN.md) · [问题反馈](https://github.com/2936844336-cpu/PEACE-MUSIC/issues)

**🚀 [官网](https://music.lnjzzyh.xyz/home)** · [GitHub Releases](https://github.com/2936844336-cpu/PEACE-MUSIC/releases) · [⬇️ 下载最新版本（4.0.9）](https://github.com/2936844336-cpu/PEACE-MUSIC/releases/tag/v4.0.9-Next)

</div>

> ⚠️ **免责声明**：本项目为个人学习与技术研究性质的开源项目，**不内置、不存储、不分发任何音乐资源**，仅提供播放器界面与交互实现。音乐内容通过公开接口在线检索，请遵守当地法律法规，支持正版音乐。项目与任何音乐平台无官方关联。

---

## 📱 界面

一款追求 Apple Music 质感的全平台音乐播放器，主打液态玻璃 Dock、沉浸式逐字歌词与多平台音源聚合。

| 首页 | 歌曲播放页 | 沉浸式歌词 |
| :---: | :---: | :---: |
| <img src="docs/images/01-home.jpg" width="200"/> | <img src="docs/images/02-player.jpg" width="200"/> | <img src="docs/images/03-lyrics.jpg" width="200"/> |

---

## 🔧 基本

### 技术信息
- 使用 **Jetpack Compose** + **Material 3** 全声明式开发
- 最低支持 **Android 8.0（API 26）**
- 使用 **Kotlin** 编写，`targetSdk 35`
- 播放内核基于 **Media3 / ExoPlayer**，支持后台播放与 MediaSession

### 包体信息
- 体积约 **35 MB**
- 需要联网使用在线曲库、歌词与封面（本地音乐扫描可离线播放）
- 仅申请必要的存储/媒体读取权限

### 功能信息
- 高度还原 Apple Music 风格 UI，丰富的动效交互（液态玻璃 Dock、弹簧动画、共享元素转场）
- 多音乐平台聚合搜索与播放（网易云音乐 / QQ 音乐 / 酷狗 / 酷我 / 汽水 / 波点）
- **PEACE 专属精调 AI 逐字引擎（Precision v1）**：官方 QRC/YRC/KRC 逐字监督 + 会员完整音频 onset 校准，中/英/日/韩四语种专属参数，3.3KB 权重内置离线生效
- AI 逐字实时状态标记（AI 生成中 / 分词中 / AI 逐字 n/m / AI 逐字）、连续扫光不跳字、结果一次性提交不闪烁
- 逐字歌词（YRC）渲染：扫色前沿、辉光、景深虚化、弹簧跟随
- 模型中心按需下载多语种声学模型 / 日文词典 / 人声分离模型，支持启用与真实删除
- 跨设备系统级歌词：小米 HyperOS 焦点通知超级岛（澎湃 1/2/3）、OPPO ColorOS 原生逐字、三星 / LG / Pixel 原生通知栏歌词，均提供独立开关
- 播放页隐藏状态栏（Sonify 进度滞回门禁 + 纯 Compose 顶部 inset 钉住，隐藏/恢复零位移），dock 与迷你条字体锁定不随系统字号缩放
- 三包名发行：QQ 适配版 / 共存版 / vivo 版，可三开同装；资料库与官方「我喜欢」歌单联动
- 歌词智能音译：**日语罗马音 / 粤语拼音 / 韩语罗马音**，支持翻译与字号实时切换
- 支持内/外挂歌词、LRC / QRC 格式解析
- 封面取色生成沉浸式背景渐变
- 音质档位切换与自动降级（母带 / 高解析 / 无损 / 高品 / 标准）
- 实时音频参数探测徽标（采样率 / 位深 / 格式）
- 账号系统、歌单同步、扫码登录、评论、下载、睡眠定时、EQ 音效
- 首次启动引导页（含用户协议、隐私政策、账号、外观设置）
- 支持本地音乐：文件夹扫描、搜索、联网补全封面歌词、直接播放
- ⚠️ 仍处于开发阶段，可能存在若干 Bug

---

## ✨ 特色

### 多歌词格式解析与显示
支持 LRC 整行歌词与 QQ 音乐 YRC 逐字歌词，自动按时间轴对齐译文与音译。歌词可点击跳转、随播放自动滚动、沉浸模式下控件自动隐藏。

### 智能音译（发音）显示
针对外文歌曲自动展示发音辅助：
- **日语歌** → 罗马音（Romaji）
- **粤语歌** → 粤语拼音（Jyutping）
- **韩语歌** → 韩语罗马音

发音、翻译、歌词字号可在播放页左下角按钮弹出的二级菜单中实时开关与调整。

### 液态玻璃 Dock
基于 Backdrop 采样实现的毛玻璃底部导航栏，带水滴滑块、折射与弹簧交互，对齐主流音乐 App 的质感。

### 沉浸播放体验
封面与歌名使用共享元素转场 morph 动画；播放中封面随状态缩放；歌词页逐字点亮 + 邻行景深虚化；退出后台再回来自动重新锚定当前行。

### 音质与音效
按目标档位逐级降级解析播放地址，播放页徽标显示真实播放档位；基于曲风自动匹配 EQ 预设（智能音效）。

---

### PEACE 专属精调 AI 逐字（Precision v1）
针对通用 MFA 对歌唱、拖音与伴奏天生误差的问题，使用各平台官方 QRC / YRC / KRC 逐字作为监督样本，并结合会员完整音频的 onset 能量做校准：
- 中 / 英 / 日 / 韩四语种分别训练字长、行首/行尾拖音系数与系统性时移参数（如中文尾字 1.91×、英语 1.35×、韩语 1.23×、日语 1.09×）
- 3.3KB 校准权重内置于 APK，离线生效、零联网、零额外体积
- 均分展示行按统计先验重分配，MFA 对齐结果铺成无缝连续轴，实现与官方逐字一致的平滑扫光
- 对齐结果按歌词内容指纹持久化缓存，切回/重播秒出；控制面板实时展示「AI 生成中 → 分词中 → AI 逐字 n/m → AI 逐字」

### 跨设备系统级歌词与沉浸式窗口
- 小米 HyperOS：按 Alive 焦点通知协议投放 `param_v2` / `miui.focus.*`，支持澎湃 1/2/3 超级岛歌词与罗马音 lane
- OPPO ColorOS：向 MediaSession 发布 `lyricInfo`（逐行 + 逐字 + 译文 + 罗马音），由系统锁屏/状态栏渲染
- 三星 / LG / Pixel 等原生安卓：使用 Media3 原生媒体通知，独立「通知栏歌词」开关控制当前行显示
- 播放页状态栏隐藏采用 Sonify 同范式：0.72 进 / 0.62 出滞回门禁 + 纯 Compose 顶部 inset 钉住，隐藏与恢复全程内容零位移；dock / 迷你播放器锁定 `fontScale=1` 防止系统大字体串位

## 🏗️ 实现原理

- **UI 层**：Jetpack Compose + Material 3，`AnimatedContent` / `SharedTransitionLayout` 实现页面与共享元素转场，`LazyColumn` 承载长列表。
- **播放层**：`Media3 ExoPlayer` + `MediaSessionService` 后台播放，`PlayQueue` 管理队列、自动下一首与 URL 预解析降级。
- **歌词层**：自研 `LyricParser` 解析 LRC / YRC / 音译 QRC，转换为歌词渲染库数据结构，由 `KaraokeLyricsView` 绘制逐字 Karaoke 效果。
- **数据层**：`OkHttp` 请求 + `Moshi` 序列化，`SharedPreferences` 做 token / 设置 / 历史本地持久化，响应本地缓存加速秒开。
- **取色**：`AndroidX Palette` 从封面提取主色，生成 `c1 → c2` 竖向渐变背景。

---

## 🙏 致谢

PEACE MUSIC 站在以下优秀开源项目与库的肩膀上：

### 项目
| 项目 | 说明 | 链接 |
| :--- | :--- | :--- |
| Sonify | 逐字歌词渲染引擎（lyrics-ui patched28），本 App 歌词核心 | [GitHub](https://github.com/XiaoZhi0729/Sonify) |
| Flamingo | 仿 Apple Music 风格的安卓本地音乐播放器，参考了其歌词解析排版理念与播放界面美学 | [GitHub](https://github.com/Yos-X/FlamingoHere) |
| kyant0 / Backdrop | 液态玻璃与背景模糊采样，毛玻璃质感与折射效果 | [GitHub](https://github.com/Kyant0/Backdrop) |
| Aura Player | 底部 Dock 与液态玻璃设计参考 | [GitHub](https://github.com/ColdP/AuraPlayer) |
| compose-popupbar | 播放页折叠共享封面动画内核（MIT） | [GitHub](https://github.com/fethica/compose-popupbar) |

### 开源库
| 库 | 用途 | 链接 |
| :--- | :--- | :--- |
| Jetpack Compose | 声明式 UI 框架 | [AndroidX](https://github.com/androidx/androidx) |
| Media3 / ExoPlayer | 播放内核与 MediaSession | [AndroidX Media](https://github.com/androidx/media) |
| Coil | 图片异步加载与缓存 | [GitHub](https://github.com/coil-kt/coil) |
| OkHttp | 网络请求与 Range 音频头探测 | [GitHub](https://github.com/square/okhttp) |
| Moshi | JSON 解析 | [GitHub](https://github.com/square/moshi) |
| ZXing | 扫码登录二维码生成 | [GitHub](https://github.com/zxing/zxing) |
| Kotlin Coroutines | 异步与并发 | [GitHub](https://github.com/Kotlin/kotlinx.coroutines) |
| Accompanist | Compose 扩展集合 | [GitHub](https://github.com/google/accompanist) |
| Material Color Utilities | 动态取色与主题配色 | [GitHub](https://github.com/material-foundation/material-color-utilities) |
| AndroidX Palette | 封面取色生成背景渐变 | [AndroidX](https://github.com/androidx/androidx) |
| sherpa-onnx | 端侧 MFA 强制对齐引擎与 ONNX Runtime（Apache-2.0） | [GitHub](https://github.com/k2-fsa/sherpa-onnx) |
| Sherpa FA Models / MFA Models | 多语种声学模型与词典（CC BY 4.0） | [GitHub](https://github.com/k2-fsa/sherpa-onnx) |

---

## 📄 许可证

本项目源码以「Source Available」形式公开，仅供个人学习与技术研究参考。未经许可不得用于商业用途。项目中使用的第三方库各自遵循其原始许可证，详见致谢部分链接。

---

<div align="center">

Made with ❤️ by PEACE MUSIC

[简体中文](README.md) · [English](README_EN.md)

</div>
