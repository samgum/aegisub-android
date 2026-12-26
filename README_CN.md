# Aegisub Android

**English** | **简体中文**

[![CI](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml/badge.svg)](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/badge/release-v1.0.2-2563EB)](https://github.com/samgum/aegisub-android/releases/latest)
[![License](https://img.shields.io/badge/license-BSD%203--Clause-16A34A)](LICENCE)
[![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84)]()

一款 Android 字幕编辑器：沿用桌面版 [Aegisub](http://www.aegisub.org) 的工作流（字幕网格 + 编辑框 + 音频打轴 + 可视化排版），移植 [samgum/Aegisub (SGMY)](https://github.com/samgum/Aegisub) 的中日韩字幕工具，并且**可以运行 Aegisub Automation 4 的 Lua 脚本**。Kotlin + Jetpack Compose + Media3。

**作者 / 维护者**：伤感咩吖（`samgum`）· **APK 下载**：[GitHub Releases](https://github.com/samgum/aegisub-android/releases/latest)

## 截图

来自 v1.0.1 构建，Android 15 平板尺寸屏幕（1600×1000，英文界面；默认界面语言为中文）。

| 工作台 | Lua 自动化（Automation 4） |
| --- | --- |
| ![工作台：字幕网格、编辑框、音频波形与视频预览](docs/screenshots/workspace.png) | ![Lua 自动化对话框，列出已加载脚本注册的宏](docs/screenshots/lua-automation.png) |
| **字体选择**——系统字体逐个预览、脚本内嵌 `[Fonts]`，或直接输入字体名；为选中行写入 `{\fn…}` | **工程首页**——最近工程、搜索、导入、新建字幕 |
| ![字体选择对话框](docs/screenshots/font-picker.png) | ![首页](docs/screenshots/home.png) |


> **它是什么、不是什么。** 这是一个独立的重新实现，不是 Aegisub C++ 源码的移植。视频预览使用 **libass**（mpV/VLC 同款库）渲染字幕，所见即播放器所得；另保留一个 Compose Canvas 近似渲染器作为回退，并用于可视化排版工具的拖动手柄。Lua 运行在纯 Java 解释器上，提供 Auto4 兼容的 API 子集、`lpeg`/`re` 与 MoonScript。由 Media3 播放挂载的视频/音频（启用解码器回退）；不含 Avisynth/VapourSynth，不能在播放器中选择 MKV 的视频字幕轨。详见[保真度](#保真度哪些一致哪些是近似)。

## 目录

- [功能](#功能)
- [支持的格式](#支持的格式)
- [键盘快捷键](#键盘快捷键)
- [工作流指南](#工作流指南)
- [保真度：哪些一致，哪些是近似](#保真度哪些一致哪些是近似)
- [设备与输入](#设备与输入)
- [项目结构](#项目结构)
- [构建与测试](#构建与测试)
- [已知限制与路线图](#已知限制与路线图)
- [许可证与来源](#许可证与来源)

## 功能

### 编辑
- **视频区**、**音频打轴区**、**编辑框**与**字幕网格**（`# / L / Start / End / CPS / Style / Actor / Effect / L / R / V / Text`，表头排序、多选、注释与超框/高 CPS 标记）实时同步；所有编辑可撤销，连续输入合并为一步。
- 编辑框：ASS 语法高亮、`B / I / U / S`、颜色选择器（HSV / RGB / 十六进制 / `&HBBGGRR&`）、每行样式/说话人/边距/特效/层级/注释、插入 `\N`、快捷标签条、字符数与 CPS。
- 行操作：分割（中点 / 按卡拉OK / 按视频时间）、合并（保留首句 / 拼接 / 合并为卡拉OK）、双行交叉重组、复制、在上方/下方插入、移动、删除、排序（起点/终点/层级/样式/说话人/特效/文本，全部或选中）、按条件选择、带字段选择与正则的查找替换；字体选择器（系统字体 + 内嵌字体，实时预览）用于 `{\fn…}` 与样式字体；时间/数字输入框保留原始输入，提交时校验。
- 时间工具：时间后处理器（样式过滤、提前/延后、相邻吸附与偏置、关键帧吸附）、平移时间、吸附场景、使时间连续、汉字计时器、书签、时间缝合器、同样式重叠检查。
- 样式：带实时预览的样式管理器、九宫格 `\an`、批量替换样式、分辨率重采样、拼写与错字检查、字体收集、SGMY 修复常见错误与文本清理。

### 音视频
- Media3 硬解播放、`0.25×–4×` 变速、HDR10/HLG 标记、可播放的**虚拟视频**画布、跳转（`Ctrl+G`）、逐帧、关键帧（`# keyframe format v1`）与 VFR 时间码（`v1`/`v2`）导入导出。
- 波形 + 频谱打轴区：缩放（`2 s – 60 s` 窗口）、拖动手柄、提前/延后、前后/首尾 500ms 试听、卡拉OK 音节拆分。
- **MKV 导入**：不解码音视频，直接读取 Matroska/WebM 里的字幕轨（`S_TEXT/UTF8`、`S_TEXT/ASS`、`S_TEXT/SSA`、`S_TEXT/WEBVTT`）与内嵌字体/图片；缺少的样式自动补齐。

### 可视化排版
八种工具：十字定位、`\pos`、`\move`、`\frz`、`\frx/\fry` + `\org`、`\fscx/\fscy`、矩形 `\clip/\iclip`、矢量 `\clip/\iclip`；实时坐标 HUD、双指 / `Ctrl+滚轮` 缩放（50%–300%）、安全区参考线、视频右键菜单。

### 自动化
- **Lua 脚本（Automation 4）**：加载任意 `.lua` 脚本，列出 `aegisub.register_macro` 注册的宏并运行；`aegisub.dialog.display` 以原生表单呈现。随包附带上游 `include` 库（`karaskel`、`utils`、`cleantags`、`unicode`），`kara-templater.lua` 等脚本可直接运行。`require "lpeg"` / `"re"` 由随包的纯 Lua LPeg 提供，`.moon` 脚本由随包的 MoonScript 编译，`text_extents` 使用系统字体引擎测量（含内嵌字体）。脚本在沙箱中运行（无文件/进程访问、无 Java 互操作），提供取消按钮与 5 分钟看门狗；出错只提示，不会崩溃。限制：无 `ffi`。
- 内置 Automation 宏（Kotlin 实现）：Karaoke Templater（`line / pre-line / syl / char`、`all`、`noblank`、`notext`、`keeptags`、`fx`、`repeat N`、`$变量`、`!表达式!`）、Clean Tags、Strip Tags、Add Edge Blur、Make Fullwidth、Karaoke Auto Lead-In、Select Overlaps。

### SGMY 工具（移植自 `samgum/Aegisub`）
修复常见错误、歌词滚动生成器、简繁转换、字幕文本清理、成对标点检查、日语振假名注音、时间缝合器、同样式重叠检查、增强 LRC / TTML 歌词导入、超框与高 CPS 高亮、OpenAI 兼容 AI 助手（API 密钥仅保存在内存）。

### 工程与数据
- Room 工程库：自动保存（防抖 + 离开时立即写盘）、可恢复的**历史快照**、书签、复制/重命名。
- 导入编码检测：BOM → 严格 UTF-8 → GB18030 → Big5 → Shift_JIS。
- 导出过滤器（Karaoke Templater、Clean Tags、Transform Framerate、Strip Tags）与字符集（UTF-8、UTF-8 BOM、UTF-16LE、GB18030、Big5、Shift_JIS）；通过系统文件选择器导出。
- 语言设置可切换中文（默认）/ 英文界面。

## 支持的格式

| 格式 | 扩展名 | 读取 | 写出 | 说明 |
|---|---|---|---|---|
| ASS | `.ass` | ✅ | ✅ | `[Script Info]`（注释保留）、`[V4+ Styles]`、`[Events]`、`[Fonts]` / `[Graphics]` 附件 |
| SSA | `.ssa` | ✅ | ✅ | SSA v4 样式（18 列、十进制颜色、SSA 对齐编号）自动转换 |
| SRT | `.srt` | ✅ | ✅ | `<i>/<b>/<u>/<s>/<font color>` 与 ASS 标签互转；多行正文与 `\N` 互转 |
| WebVTT | `.vtt` | ✅ | ✅ | 忽略行内设置；提示标识作为说话人 |
| TTML / DFXP | `.ttml` `.dfxp` `.xml` | ✅ | ✅ | 词级 `<span>` 卡拉OK、`ttm:role="x-bg"` |
| 增强 LRC | `.lrc` | ✅ | ✅ | `<mm:ss.xx>` 逐字卡拉OK → `{\kf}`，Apple Music 结束时间戳 |
| MPEG-4 TTXT | `.ttxt` | ✅ | ✅ | |
| MicroDVD | `.sub` | ✅ | ✅ | 基于帧；`{y:i}` 等代码按原文本保留 |
| TranStation / Adobe Encore | `.txt` | ✅ | ✅ | |
| 纯文本 | `.txt` | ✅ | ✅ | 可用文本导入（按分隔符拆出说话人） |
| Matroska / WebM | `.mkv` `.webm` | 字幕轨 + 附件 | — | 见 MKV 导入 |
| Lua | `.lua` | 运行 | — | Automation 4 脚本 |

## 键盘快捷键

默认键位（设置 → 热键 可自定义）：

| 操作 | 按键 | 操作 | 按键 |
|---|---|---|---|
| 撤销 / 重做 | `Ctrl+Z` / `Ctrl+Y`（或 `Ctrl+Shift+Z`） | 播放 / 暂停 | `Space` |
| 保存快照 / 导出 | `Ctrl+S` / `Ctrl+E` | 试听本句 | `R` |
| 查找替换 | `Ctrl+F` | 后退 / 前进 | `←` / `→` |
| 复制行 | `Ctrl+D` | 上一帧 / 下一帧 | `Ctrl+←` / `Ctrl+→` |
| 删除行 | `Ctrl+Del` | 减速 / 加速 / 复位 | `Ctrl+[` / `Ctrl+]` / `Ctrl+0` |
| 分割当前行 | `Ctrl+Shift+K` | 起点设为当前帧 / 终点设为当前帧 | `A` / `S` |
| 合并（保留首句 / 拼接 / 卡拉OK） | `Ctrl+J` / `Ctrl+Shift+J` / `Shift+Alt+J` | 提前 / 延后 | `C` / `V` |
| 在上方 / 下方插入 | `Ctrl+Alt+I` / `Ctrl+Shift+I` | 上一行 / 下一行 | `W` / `D` |
| 复制 / 粘贴字幕行 | `Ctrl+Shift+C` / `Ctrl+Shift+V` | 提交并到下一行 | `Enter` 或 `G` |
| 全选 | `Ctrl+Shift+A` | 编辑框加粗 / 斜体 / 下划线 | `Ctrl+B` / `Ctrl+I` / `Ctrl+U` |
| 上移 / 下移行 | `Alt+↑` / `Alt+↓` | 光标处插入 `\N` | `Shift+Enter` |
| 跳转到时间 / 帧 | `Ctrl+G` | 切换标签显示 | `Ctrl+Shift+T` |
| 修复常见错误 / 歌词滚动 | `Ctrl+Shift+F` / `Ctrl+Shift+L` | | |

单键快捷键只在编辑框没有焦点时生效；编辑框内只响应 `Ctrl`/`Alt` 组合键。

## 工作流指南

1. **新建或导入**：首页新建 1920×1080 空白工程，或导入 `.ass/.srt/.lrc/…`（GBK 文件自动识别编码）。
2. **挂载媒体**（视频 → 打开视频或音频文件），或使用虚拟视频画布作为参照。
3. **打轴**：在音频区点击设起点、拖动手柄，用 `A` / `S` 吸附到当前位置，跑一遍时间后处理器处理提前/延后与吸附。
4. **翻译 / 编辑**：在编辑框里改，`Enter` 提交并到下一行；可用翻译助手或 AI 面板起草。
5. **样式**：样式管理器；排版用视频区的可视化工具设置 `\pos` / `\move` / 裁剪。
6. **自动化**：应用 Karaoke Templater，或加载 Lua 脚本（自动化 → 运行 Lua 自动化脚本），结果可撤销。
7. **导出**（文件 → 导出字幕与歌词）：选过滤器与字符集，或直接分享 `.ass`。

## 保真度：哪些一致，哪些是近似

| 领域 | 状态 | 说明 |
|---|---|---|
| ASS/SSA/SRT/VTT 解析与写出 | ✅ 与 Aegisub 一致 | 附件、`[Script Info]` 注释、正文空白、逗号处理均可往返；有单元测试（`UpstreamParityRegressionTest`、Matroska、Lua 测试，共约 450 个）。 |
| 行操作、时间后处理、粘贴覆盖、排序、重采样、帧率变换、重组 | ✅ 按上游逻辑移植 | 行为对照 `TypesettingTools/Aegisub` 源码实现。 |
| Karaoke Templater（内置） | 🟡 子集 | 仅内置行为；需要 `code line/syl/once`、`retime`、`relayer` 时请用 Lua 运行时加载原版 `kara-templater.lua`。 |
| Lua / Automation 4 | 🟡 API 子集 | `register_macro`、`dialog.display`、`progress`、`debug`、`text_extents`（系统字体度量）、`video_size`、`parse_karaoke_data`、随包 `include` 库、`lpeg`/`re`（纯 Lua LPeg）、MoonScript（`.moon`）。无 `ffi` 与文件读写。 |
| 预览渲染 | ✅ libass（查看 → 精确预览），🟡 Compose 回退 | 渲染 `\an`、边距、`\pos/\move`、`\fad/\fade`、`\t`、`\frz`、`\fscx/y`、`\fsp`、逐段 `\fs \bord \shad` 颜色、`\clip/\iclip`、`\k/\ko/\kf`（按字形宽度扫词）、`\p` 绘图、行碰撞、`\q2`。`\blur/\be`、`\frx/\fry`、`\q0/\q3`、B 样条为近似。 |
| 字体 | 🟡 | 内嵌 `[Fonts]`（及 MKV 字体）会解包并用于预览；系统字体仅按名称族匹配。 |
| 视频 | 🟡 | Media3 解码；无 Avisynth/VapourSynth；Dolby Vision Profile 5 不做色调映射。 |
| 像素级 libass 输出 | ✅ | 通过 JNI 调用 libass 0.17.4（`io.github.peerless2012:ass-kt`），*查看 → 精确预览（libass）* 可切换。 |

逐项对照见 [docs/COMPARISON.md](docs/COMPARISON.md)，路线图见 [ROADMAP.md](ROADMAP.md)，版本记录见 [CHANGELOG.md](CHANGELOG.md)。

## 设备与输入

| 形态 | 布局 |
|---|---|
| 手机竖屏 | 底部导航：字幕 / 打轴 / 排版 / 样式 / 导出；媒体栏可折叠 |
| 手机横屏 | 双栏：左侧视频 + 音频区，右侧编辑框 + 网格 |
| 平板 / Samsung DeX | 桌面菜单栏（文件 编辑 字幕 时间轴 视频与音频 自动化 工具 视图）+ 工具栏，三栏可拖动分隔 |
| 折叠屏 | 书本（双页）与悬停（避开铰链）姿态 |

物理键盘与鼠标/触控板：可自定义热键、右键菜单、`Ctrl/Shift+Click` 多选、滚轮平移 / `Ctrl+滚轮` 缩放、悬停坐标。软键盘：回车插入 `\N`；提交用文本框旁的提交按钮（硬件键盘可用 `G`）。

## 项目结构

```
aegisub-android/
├── core/domain/      # 纯 Kotlin/JVM，有单元测试：格式（ASS/SSA/SRT/VTT/TTML/LRC/…）、Matroska 解析、
│                     #   ASS 模型、编辑操作、Automation 引擎、Lua 运行时（LuaJ）、SGMY 工具
├── core/data/        # Room（工程、快照、书签）、DataStore 设置 + 热键、AI 客户端
├── feature/preview/  # Media3 播放器、虚拟视频时钟、波形/频谱提取、Compose 渲染器、排版工具
├── feature/editor/   # 样式管理器与助手
└── app/              # 自适应工作台、菜单/工具栏、对话框、首页、设置、资源（中文默认，英文）
```

资源中包含上游 Aegisub 的 `automation/include` Lua 库（BSD），供 Lua 运行时使用。

## 构建与测试

环境要求：JDK 17、Android SDK 35（`platforms;android-35`、`build-tools;35.0.0`）。Lua 运行时是纯 Java 依赖（`org.luaj:luaj-jse`），不需要 NDK。

```bash
./gradlew test lintDebug assembleRelease
```

GitHub Actions 在每次推送时执行同一命令，并上传 Release APK 产物。

## 已知限制与路线图

1. Compose 回退渲染器（用于排版手柄）的细节：`\blur/\be`、`\q0/\q3`、真正的 B 样条。
2. Lua：剩余 Auto4 API（`retime`、`relayer`、`code line/syl/once` 等）。
3. 桌面 Aegisub 那样的全分辨率频谱缓存。

## 许可证与来源

Bundled third-party components (libass, LuaJ, LuLPeg, MoonScript, Aegisub include libraries) and their licences are listed in [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md).

BSD 3-Clause，见 [LICENCE](LICENCE)。独立实现，移植并改编自 [samgum/Aegisub](https://github.com/samgum/Aegisub) 与上游 [Aegisub](http://www.aegisub.org)（BSD）；随包附带 Aegisub 的 `automation/include` Lua 库（BSD）与 [LuaJ](https://github.com/luaj/luaj) 3.0.1（MIT）。由 **伤感咩吖（`samgum`）** 维护。



