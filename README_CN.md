# Aegisub Android

**English** | **简体中文**

[![CI](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml/badge.svg)](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/badge/release-v1.0.0-2563EB)](https://github.com/samgum/aegisub-android/releases/latest)
[![License](https://img.shields.io/badge/license-BSD%203--Clause-16A34A)](LICENCE)
[![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84)]()

一款 Android 字幕编辑器：沿用桌面版 [Aegisub](http://www.aegisub.org) 的工作流（字幕网格 + 编辑框 + 音频打轴 + 可视化排版），并移植 [samgum/Aegisub (SGMY)](https://github.com/samgum/Aegisub) 的中日韩字幕工具。Kotlin + Jetpack Compose + Media3。

**作者 / 维护者**：伤感咩吖（`samgum`）· **APK 下载**：[GitHub Releases](https://github.com/samgum/aegisub-android/releases/latest)

> **它不是什么。** 这是一个独立的重新实现，不是 Aegisub C++ 源码的移植。它不包含 libass、Lua 解释器、Avisynth/VapourSynth 或 MKV 解封装。预览渲染器基于 Compose Canvas 手写，是对 libass 的**近似**：足够用于打轴、翻译、样式和简单排版，但与播放器的最终画面**不是像素级一致**。详见下文[保真度](#保真度哪些一致哪些是近似)。

## 主要功能

### 编辑工作流
- 视频区、可缩放的波形/频谱打轴区、带语法高亮的 ASS 编辑框与字幕网格（`# / L / Start / End / CPS / Style / Actor / Effect / L / R / V / Text`）实时同步，所有编辑均可撤销/重做。
- 音频打轴：拖动起止手柄、提前/延后、前后/首尾 500ms 试听、卡拉OK 音节拆分、关键帧吸附（`# keyframe format v1`）。
- 可视化排版工具：十字定位、`\pos`、`\move`、`\frz`、`\frx/\fry` + `\org`、`\fscx/\fscy`、矩形与矢量 `\clip/\iclip`。
- 可播放的虚拟视频（自定义画布）、跳转（`Ctrl+G`）、VFR 时间码（`v1`/`v2`）。
- 桌面风格对话框：时间后期处理器、11 字段粘贴覆盖、查找/替换步进器、样式管理器、样式/翻译助手、汉字计时器、选择行、排序、拼写检查、字体收集、分辨率重采样、历史快照、书签。
- 导出过滤器（Karaoke Templater、Clean Tags、Transform Framerate、Strip Tags），支持 UTF-8 / UTF-8 BOM / UTF-16LE / GB18030 / Big5 / Shift_JIS。

### 自动化（仅内置脚本）
- Karaoke Templater（`template line / pre-line / syl / char`、`all`、`noblank`、`notext`、`keeptags`、`fx`、`repeat N`、`$start/$end/$dur/$mid/$kdur/$x/$y/$si/$ci`、`!表达式!`）——按 `kara-templater.lua` 用 Kotlin 重新实现。
- Clean Tags、Strip Tags、Add Edge Blur、Make Fullwidth、Karaoke Auto Lead-In、Select Overlaps。

### SGMY 工具（来自 `samgum/Aegisub`）
- 修复常见错误、歌词滚动生成器、简繁转换、文本清理、成对标点检查、日语振假名注音、时间轴拼接、同样式重叠检查、增强 LRC / TTML 歌词导入、超出画面与高 CPS 高亮、`0.25×–4×` 变速、HDR 检测、OpenAI 兼容 AI 助手（密钥仅保存在内存中）。

### 设备与输入
- 自适应布局：手机竖屏（底部导航）、手机横屏、平板/DeX（带菜单栏的三栏桌面布局）、折叠屏（书本与悬停姿态）。
- 物理键盘与鼠标/触控板：可自定义热键、右键菜单、`Ctrl/Shift+Click` 多选、滚轮平移/缩放。

## 支持的格式

| 格式 | 扩展名 | 读取 | 写出 | 说明 |
|---|---|---|---|---|
| ASS | `.ass` | ✅ | ✅ | `[Script Info]`、`[V4+ Styles]`、`[Events]`、`[Fonts]` / `[Graphics]` UUEncode 附件 |
| SSA | `.ssa` | ✅ | ✅ | SSA v4 样式（18 列、十进制颜色、SSA 对齐编号）会自动转换 |
| SRT | `.srt` | ✅ | ✅ | `<i>/<b>/<u>/<s>/<font color>` 与 ASS 标签互转，多行正文与 `\N` 互转 |
| WebVTT | `.vtt` | ✅ | ✅ | 忽略行内设置；提示标识作为说话人 |
| TTML / DFXP | `.ttml`, `.dfxp`, `.xml` | ✅ | ✅ | 词级 `<span>` 卡拉OK、`ttm:role="x-bg"` |
| 增强 LRC | `.lrc` | ✅ | ✅ | `<mm:ss.xx>` 逐字卡拉OK → `{\kf}`，Apple Music 结束时间戳 |
| MPEG-4 TTXT | `.ttxt` | ✅ | ✅ | |
| MicroDVD | `.sub` | ✅ | ✅ | 基于帧；`{y:i}` 等样式代码按原文本保留 |
| TranStation | `.transtation.txt` | ✅ | ✅ | |
| Adobe Encore | `.encore.txt` | ✅ | ✅ | |
| 纯文本 | `.txt` | ✅ | ✅ | |

导入时自动检测编码：BOM 的 UTF-8/16 → 严格 UTF-8 → GB18030 / Big5 / Shift_JIS。

## 保真度：哪些一致，哪些是近似

| 领域 | 状态 | 说明 |
|---|---|---|
| ASS/SSA/SRT/VTT 解析与写出 | ✅ 与 Aegisub 一致 | 附件、`[Script Info]` 注释、正文空白、逗号处理均可往返；有单元测试覆盖（`UpstreamParityRegressionTest`，领域层约 390 个测试）。 |
| 行操作、时间后期处理、粘贴覆盖、排序、重采样、帧率变换 | ✅ 按上游逻辑移植 | 行为对照 `TypesettingTools/Aegisub` 源码实现。 |
| Karaoke Templater 与内置宏 | 🟡 子集 | 仅内置脚本；`code line/syl/once`、`retime`、`relayer`、`maxloop` 与用户 `.lua` 脚本**不支持**；无法求值的 `!表达式!` 原样保留。 |
| 预览渲染 | 🟡 近似 | 渲染 `\an`、边距、`\pos/\move`、`\fad/\fade`、`\t`、`\frz`、`\fscx/y`、`\fsp`、逐段 `\fs \bord \shad` 颜色、`\clip/\iclip`、`\k/\ko/\kf`、`\p` 绘图与行碰撞。`\blur/\be`、`\frx/\fry`、`\q0/\q3` 换行与 B 样条绘图是近似实现。 |
| 字体 | 🟡 | 内嵌 `[Fonts]` 会解包并用于预览；系统字体仅按名称族（sans/serif/mono）匹配。 |
| 视频 | 🟡 | Media3 解码；无 Avisynth/VapourSynth，不能从 MKV 抽取字幕轨。 |
| Lua / Automation 4 脚本 | ❌ | 不可用。 |

详细对照表见 [docs/COMPARISON.md](docs/COMPARISON.md)，后续计划见 [ROADMAP.md](ROADMAP.md)。

## 项目结构

```
aegisub-android/
├── core/domain/      # 纯 Kotlin/JVM：格式、ASS 模型、自动化、编辑操作、SGMY 工具（有单元测试）
├── core/data/        # Room（工程、快照、书签）、DataStore 设置/热键、AI 客户端
├── feature/preview/  # Media3 播放器、虚拟视频时钟、波形/频谱、渲染器、可视化工具
├── feature/editor/   # 样式管理器与助手
└── app/              # 自适应工作台、菜单/工具栏、对话框、首页、设置
```

## 构建与测试

环境要求：JDK 17、Android SDK 35（`platforms;android-35`、`build-tools;35.0.0`）。

```bash
./gradlew test lintDebug assembleRelease
```

GitHub Actions 在每次推送时执行同一命令。

## 许可证

BSD 3-Clause，见 [LICENCE](LICENCE)。移植并改编自 [samgum/Aegisub](https://github.com/samgum/Aegisub) 与上游 [Aegisub](http://www.aegisub.org)。由 **伤感咩吖（`samgum`）** 维护。
