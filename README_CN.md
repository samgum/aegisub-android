# Aegisub Android

[English](README.md) | **简体中文**

[![CI](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml/badge.svg)](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/badge/release-v1.0.2-2563EB)](https://github.com/samgum/aegisub-android/releases/latest)
[![License](https://img.shields.io/badge/license-BSD%203--Clause-16A34A)](LICENCE)
[![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84)]()

完整复刻桌面版 [Aegisub](http://www.aegisub.org) 与 [samgum/Aegisub (SGMY)](https://github.com/samgum/Aegisub) 工作流与核心引擎的 Android 全功能字幕工作站：**libass** 像素级精确视频预览与实时可视化排版手柄、**5 ms 峰值/RMS 双包络波形 + 高分辨率流式 Hann-FFT 频谱**打轴台、完整兼容 **Automation 4 Lua / MoonScript / LPeg / 原版 `kara-templater.lua`** 自动化运行时、无损 ASS（含 `[Aegisub Project Garbage]` / `[Aegisub Extradata]` / `[Fonts]`）与 **12 种字幕格式 + MKV 内挂轨道/字体解复用**，并完整移植 SGMY 中日韩工具集、LRC/TTML 歌词工作台、`AssTagProtector` 标签保护批量 AI 翻译/校对/Whisper 打轴以及实时多人协作系统。基于 Kotlin + Jetpack Compose + Media3 构建。

**作者 / 维护者**：伤感咩吖（`samgum`）· **APK 下载**：[GitHub Releases](https://github.com/samgum/aegisub-android/releases/latest)

## 截图

| 工作台 | Lua 自动化（Automation 4） |
| --- | --- |
| ![工作台：字幕网格、编辑框、音频波形与视频预览](docs/screenshots/workspace.png) | ![Lua 自动化对话框，列出已加载脚本注册的宏](docs/screenshots/lua-automation.png) |
| **字体选择**——系统字体逐个预览、脚本内嵌 `[Fonts]`，或直接输入字体名；为选中行写入 `{\fn…}` | **工程首页**——最近工程、搜索、导入、新建字幕 |
| ![字体选择对话框](docs/screenshots/font-picker.png) | ![首页](docs/screenshots/home.png) |

> **架构与桌面复刻说明。** 本项目以原生 Kotlin + JNI 在 Android 上完整复刻上游 Aegisub 与 SGMY 的数据结构、算法与交互语义：视频字幕由 **libass 0.17.4** 精确渲染（开启可视化排版拖拽手柄时同样实时驱动 `libass` 画面，不降级），同时内置渲染器也完整实现了均匀三次 B 样条（`s/p/c`）、`BlurMaskFilter` 真实高斯 `\blur`/`\be`、`Camera` 3D 透视旋转（`\frx/\fry`）、`\q0/\q3` 智能均衡换行与 `BorderStyle=3` 不透明背景框；自动化引擎完整补齐 Lua 5.1 `setfenv`/`loadstring` 环境隔离并直接内置上游 `kara-templater.lua` / `karaskel.lua` / `aegisub.re` / `lpeg` / MoonScript。仅桌面操作系统专属底层插件（Windows DirectShow、Avisynth/VapourSynth 与 LuaJIT C `ffi`/宿主磁盘读写）因 Android 沙箱隔离不包含在内。详见[桌面版复刻对照](#桌面版复刻对照)。

## 目录

- [功能特性](#功能特性)
- [支持的格式](#支持的格式)
- [键盘快捷键](#键盘快捷键)
- [工作流指南](#工作流指南)
- [桌面版复刻对照](#桌面版复刻对照)
- [设备形态与输入](#设备形态与输入)
- [项目结构](#项目结构)
- [构建与测试](#构建与测试)
- [许可证与来源](#许可证与来源)

## 功能特性

### 编辑与桌面工程工具
- **视频舞台**、**音频打轴区**、**编辑框**与**字幕网格**（`# / L / Start / End / CPS / Style / Actor / Effect / L / R / V / Text`，表头排序、多选、注释与超框/高 CPS 标记）实时同步；每步操作均带动作描述并可撤销，同一行连续输入自动合并为单步撤销。
- **编辑框**：ASS 语法高亮、`B / I / U / S` 选区包裹/切换、颜色选择器（HSV / RGB / 十六进制 / `&HBBGGRR&`）、样式/说话人/边距/特效/层级/注释、光标处插入 `\N`、快捷标签条、字符数与 CPS 实时读数，针对中日韩拼音/假名输入法（IME）深度优化不吞字、不中断组字。
- **行操作与时间轴工具**：
  - **分割**（中点 / 按卡拉OK音节 / 按视频时间）、**合并**（保留首句 / 拼接 / 合并为卡拉OK）、**双行交叉重组**（上游算法）、复制、在上方/下方插入、移动、删除、排序（全部或选中行）。
  - **平移时间（Shift Times）**：支持按 `H:MM:SS.cc` 时间或**按精确帧数**（兼容 CFR 与 VFR 时间码）平移，支持 `全部行 / 选中行 / 从选中行向后（按行序）`、同步平移行内 `\move/\t/\fad` 时间以及持久化**平移历史记录**。
  - **时间后处理器**（样式过滤、全脚本碰撞检测提前/延后、带偏置的相邻吸附、帧边界级关键帧吸附）、**吸附到场景（Snap to Scene）**、**平移到当前帧**、**使时间连续**、**选择性粘贴覆盖（Paste Over）**（11 个字段自由勾选 + 自动读取剪贴板）、**按条件选择行（Select Lines）**（区分大小写、注释/对白过滤、正则校验与集合运算）、**查找与替换**（字段限定、跳过标签与正则）。
  - **交互式汉字计时器（Kanji Timer）**：双行可视化“源音节 ↔ 目标译文字符”分组配对界面，内置完整日语罗马音↔假名/汉字前瞻自动匹配引擎（`KaraokeMatcher`），亦支持按样式批量投射。
  - **保留特效标签的翻译助手**（按 `DialogueBlock.Plain` 逐段翻译，100% 保留行内 `{...}` 标签且不覆盖 `Actor` 说话人，支持试听音频/播放视频/填入原文/自动定位）与**样式助手**（输入过滤速选、试听音频/视频、自动跳转）。
  - **样式管理器**（实时预览、直接改名、九宫格 `\an`、`BorderStyle` 1/3、样式库导入导出）、**脚本属性**（`LayoutResX/Y`、`YCbCr Matrix`、`WrapStyle` 下拉选择、`从视频获取` 及完整署名元数据）、**分辨率重采样**（拉伸/加黑边/去黑边/手动边距、自动缩放 `\p` 矢量绘图与矢量 `\clip`、`TV.601`↔`TV.709` YCbCr 色彩矩阵换算、自动跳过 `template`/`code` 模板行）、**附件管理器**（多文件批量嵌入字体/图片、多选批量提取与删除）、**字体收集器**（脚本实际字形与内嵌状态核验、一键打包 `.zip` 字体包或嵌入 `[Fonts]`）以及**拼写与错字检查**。

### 音视频与打轴台
- Media3 硬解与回退解码播放（`TextureView` 图层合成）、`0.25×–4×` 变速、多音轨切换、音量调节、HDR10/HLG 色彩标记、默认屏蔽视频内封字幕渲染（杜绝与 `libass` 叠字重影）、可播放**虚拟视频**（支持 `24000/1001` 分数帧率、总帧数/时长联动计算与自定义 RGB 背景色）、跳转（`Ctrl+G`）、逐帧步进、关键帧（`# keyframe format v1`）与 VFR 时间码（`v1`/`v2`）导入导出。
- **打开 MKV 视频自动检测内挂字幕与字体**：挂载 `.mkv` / `.webm` 视频时后台自动探测内封字幕轨（完整解析 `CodecPrivate` 样式头与 `zlib` 压缩字幕块）与内嵌字体，弹窗供一键载入任意字幕轨及字体，也可直接选择“保留当前字幕”继续自行打轴。
- **高分辨率波形 + 流式 FFT 频谱打轴区**：流式提取 **5 ms/桶 峰值 + RMS 双包络波形**与抗混叠 **Hann 窗短时傅里叶频谱**（约 16 ms/列 × 96 频段，视口位图高速渲染），支持 `2 s – 60 s` 横向缩放、纵向振幅增益缩放、随缩放自适应像素距离的关键帧吸附、**跟随滚动（Auto-Scroll）**、**自动提交（Auto-Commit，关闭时支持暂存待提交边界与手动确认）**、**提交后自动下一行**、前后/首尾 500 ms 与播至末尾试听，以及桌面同款**逐字单元格卡拉OK切分条**（无 `\k` 纯文本行亦可直接点击字间切分/合并并切换 `\k` / `\kf` / `\ko`）。

### 可视化排版（实时驱动 `libass`）
八大排版工具**直接在 `libass` 像素级精确预览画面上实时拖拽生效**（缓存头部与内嵌字体前缀，拖拽过程毫秒级刷新 `[Events]`，松手仅生成一步撤销）：十字定位、`\pos`、`\move`（自动保留 `t1, t2`）、`\frz`、`\frx/\fry` + `\org`、`\fscx/\fscy`、矩形 `\clip/\iclip`，以及**结构化样条矢量裁剪 `\clip/\iclip`**（支持顶点框选拖动、折线段、带切线手柄的三次贝塞尔曲线 `b`、在线段上插点、删点与裁切外部暗色遮罩）；含实时坐标 HUD、双指 / `Ctrl+滚轮` 缩放（50%–300%）、画面比例覆盖、安全区参考线与视频右键菜单。

### 自动化（完整 Automation 4）
- **Lua 与 MoonScript 运行时**：加载任意 `.lua` 或 `.moon` 脚本；完整支持 `aegisub.register_macro`（含校验/启用钩子以及返回 `(sel, act)` 更新选中行）与 `aegisub.register_filter`（接入导出过滤器管线）；`aegisub.dialog.display` 原生表单渲染（完整兼容 `{ ok = ..., cancel = ... }` 按钮映射）。
- 完整补齐 Lua 5.1 / Auto4 环境语义（`setfenv`、`getfenv`、`loadstring`、`unpack`）、完整 `subs` 元表（`subs.n`、`subs[0]` 按段追加、`subs[i] = nil` 删除、多下标/表参数 `subs.delete`、多参数按段 `subs.append`、`section`/`raw`/`extra` 扩展数据）、VFR 感知的 `aegisub.frame_from_ms` / `ms_from_frame`、`aegisub.keyframes`、`aegisub.video_size`、`aegisub.text_extents`（系统字体 + 内嵌 `[Fonts]` 精确测量）、`aegisub.re` 正则模块、`aegisub.unicode`（完整 Unicode 大小写折叠与码点迭代）、`aegisub.clipboard`、纯 Lua `lpeg`/`re` 以及随包上游 `karaskel`、`utils`、`cleantags`、`unicode`。
- **内置 Karaoke Templater 直接运行上游原版 `kara-templater.lua`**：100% 支持 `code once / line / syl / furi`、`template line / pre-line / syl / char / furi`、`multi`、`fxgroup`、`tenv.retime`、`tenv.relayer`、`tenv.maxloop` 与任意 Lua `!表达式!`，并内置 Clean Tags、Strip Tags、Add Edge Blur、Make Fullwidth、Karaoke Auto Lead-In、Select Overlaps。

### SGMY 专属工具集（完整对齐 `samgum/Aegisub`）
- **中日韩文本与时间工具**：修复常见错误、歌词滚动生成器（支持主副样式配对与运动标签冲突清理）、**OpenCC 词库最长匹配 Trie + ICU 多地区简繁转换**（`S2T`、`T2S`、`S2TWP` 台湾惯用词、`TW2SP`、`S2HK` 香港字形、`HK2S`）、字幕文本清理（智能处理引号/括号前句号）、成对标点检查、**日语振假名注音**（覆盖扩展 B–F 区汉字、复合词最长前缀自动拆词匹配、透明占位排版对齐）、VFR 帧感知时间缝合器、同样式重叠检查、超框与高 CPS 高亮。
- **LRC / TTML 歌词工作台**：时间轴异常诊断（重复时间码、时间倒退、零负时长）与括号语法修复、无轴译文智能贴轴（自动跳过作词作曲信息与 `[Chorus]` 段落标记，支持 4 种合并模式）、双语单行拆轨、线性时间漂移校正（`t' = a·t + b`）、逐字转逐行与歌词文本清理。
- **标签保护批量 AI 套件**：确定性 `⟦0⟧` `AssTagProtector` 占位保护，确保大模型绝不破坏 `{...}` 特效标签与 `\N`；支持**多行批量 AI 字幕翻译**（4 种双语/替换模式、滑动上下文窗口、术语表指令）、**多行批量 AI 校对审阅**（逐条差异对比勾选应用）、**Whisper / ASR 音频智能打轴**（解析 `verbose_json` 语句级与词级 `{\kf}` 卡拉OK时间轴）、模型列表拉取及深度思考（`thinking`）模式。
- **实时多人协作**：RFC 6455 WebSocket 协作房间同步（支持 `aegisub-sync://` / `ws://` / `wss://`）、多角色权限（主持 / 编辑 / 时间轴 / 翻译 / 排版 / 旁观）、行级锁定、房间聊天与无冲突 **三路字段级自动合并（3-Way Line Merge）**。

### 工程与数据安全
- Room 本地数据库存储：按修订号顺序互斥的后台序列化自动保存 + `ON_STOP` 同步刷盘、可恢复的**历史快照**、时间书签、工程复制/重命名，支持在任意页面响应系统文件管理器直接打开外部字幕文件。
- 导入编码自动检测：BOM → 严格 UTF-8 → GB18030 → Big5 → Shift_JIS。
- 导出过滤器（Karaoke Templater、Clean Tags、Fix Styles、CFR/VFR 帧率转换、Strip Tags 及已加载的 Lua 导出过滤器）与目标编码（UTF-8、UTF-8 BOM、UTF-16LE、GB18030、Big5、Shift_JIS）。
- 全界面中英文完整本地化（默认简体中文，设置中可实时切换英文）。

## 支持的格式

| 格式 | 扩展名 | 读取 | 写出 | 说明 |
|---|---|---|---|---|
| ASS | `.ass` | ✅ | ✅ | `[Script Info]`（保留注释）、`[Aegisub Project Garbage]`、`[V4+ Styles]`、`[Events]`（支持自定义 `Format:` 列顺序）、`[Fonts]` / `[Graphics]`、`[Aegisub Extradata]`（`{=<id>}`） |
| SSA | `.ssa` | ✅ | ✅ | SSA v4 18 列样式、十进制 BGR 颜色、SSA 对齐编号 ⇄ `\an` |
| SRT | `.srt` | ✅ | ✅ | 栈式 `<font color/face/size>`（支持 CSS 颜色名与十六进制）+ `<b>/<i>/<u>/<s>` ⇄ ASS 标签；HTML 实体解码；多行正文 ⇄ `\N` |
| WebVTT | `.vtt` | ✅ | ✅ | 解析 `NOTE`/`STYLE`/`REGION`、`<v 说话人>` → Actor、`align:/line:/position:` ⇄ `\an` 与 `\pos` |
| TTML / DFXP | `.ttml` `.dfxp` `.xml` | ✅ | ✅ | `<ttm:title>`、`<ttm:agent>`、Apple Music `<iTunesMetadata>` 译文/音译轨、`itunes:songPart`、嵌套 `x-bg` 逐词卡拉OK |
| 增强 LRC | `.lrc` | ✅ | ✅ | `<mm:ss.xx>` 逐字卡拉OK ⇄ `{\kf}`、空时间码清屏标记、同时间戳双语轨、`[ti:/ar:/al:/by:]` 元数据 |
| MicroDVD | `.sub` | ✅ | ✅ | `{f1}{f2}` 与 `[f1][f2]`、`{1}{1}<fps>` 帧率头、双向转换 `{Y/y:i,b,u,s}`、`{c:$BBGGRR}`、`{s:字号}`、`{f:字体}`、`{P:x,y}` ⇄ ASS 标签 |
| EBU Tech 3264 | `.stl` | ✅ | ✅ | 广播级二进制 `.stl`（1024 字节 GSI + 128 字节 TTI，支持 ISO 6937-2 / ISO 8859 / UTF-8、行内样式与对齐定位） |
| MPEG-4 TTXT | `.ttxt` | ✅ | ✅ | GPAC `<TextSampleDescription>`（`<FontTable>/<TextBox>/<Style>`）与 `<TextSample>` |
| TranStation / Adobe Encore | `.txt` | ✅ | ✅ | PAL 与标准 NTSC 29.97 SMPTE 丢帧（Drop-Frame）时间码 |
| 纯文本 | `.txt` | ✅ | ✅ | 支持说话人分隔符与注释前缀导入导出 |
| Matroska / WebM | `.mkv` `.webm` | 字幕轨 + 附件 | — | 支持 `S_TEXT/ASS`、`SSA`、`UTF8`、`WEBVTT`（含 `CodecPrivate` 样式头与 `zlib` 解压）及内嵌字体/图片；打开视频时自动弹窗提示 |
| Lua / MoonScript | `.lua` `.moon` | 运行 | — | Automation 4 宏与导出过滤器 |

## 键盘快捷键

默认键位（设置 → 热键 可自定义，冲突键位自动解绑并高亮提示）：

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

单键快捷键仅在文本输入框无焦点时触发；焦点在输入框内时正常响应单词级编辑热键（`Ctrl+Backspace`、`Ctrl+←/→`）及行内格式热键（`Ctrl+B/I/U`、`Shift+Enter`）。

## 工作流指南

1. **新建或导入**：首页新建 1920×1080 空白工程，导入 `.ass/.srt/.lrc/.ttml/.stl/…`（GBK/Big5/Shift_JIS 自动识别），或直接从系统文件管理器打开字幕文件。
2. **挂载媒体**（*视频 → 打开视频或音频文件*）或创建**虚拟视频**画布。若打开的是含内封字幕或字体的 `.mkv` / `.webm` 视频，可在自动弹出的轨道选择框中一键载入目标字幕轨与字体（或选择“保留当前字幕”）。
3. **打轴**：在 5 ms 峰值/RMS 波形或高分辨率 FFT 频谱上拖动手柄、用 `A` / `S` 拍轴，开启卡拉OK模式直接在逐字切分条上点击拆分 `\k/\kf/\ko` 音节，再用时间后处理器做提前/延后与关键帧吸附。
4. **翻译与润色**：在编辑框、保留标签的翻译助手或 SGMY 批量 AI 翻译/校对面板中完成译制。
5. **样式与排版**：在样式管理器调整样式，并在视频舞台上对着实时 **libass** 精确画面拖拽 `\pos`、`\move`、3D 旋转或三次贝塞尔矢量 `\clip` 遮罩。
6. **自动化**：一键运行内置的原版 `kara-templater.lua` 或加载任意自定义 `.lua` / `.moon` Automation 4 脚本。
7. **导出**（*文件 → 导出字幕与歌词*）：勾选 CFR/VFR 帧率转换、样式修复、清理标签或 Lua 导出过滤器并选择目标编码导出。

## 桌面版复刻对照

| 子系统 | 状态 | 复刻实现说明 |
|---|---|---|
| ASS / SSA / SRT / VTT / TTML / LRC / MicroDVD / EBU-STL / TTXT / Encore / TranStation / TXT | ✅ 完整复刻 | 支持 `[Aegisub Project Garbage]`、`[Aegisub Extradata]`、`[Fonts]`/`[Graphics]` UUEncode、栈式 HTML/SRT 与 MicroDVD 样式标签、WebVTT 定位对齐、Apple Music TTML 与增强 LRC、二进制 EBU Tech 3264 `.stl`、NTSC 丢帧 SMPTE。 |
| MKV 解复用与视频联动 | ✅ 完整复刻 | 纯 Kotlin EBML 解复用器（完整支持 `CodecPrivate` ASS 头、`zlib` 与头剥离解压、全部 Lacing 模式、`TimestampScale`、流式未知大小 `Cluster`）+ 打开 MKV 视频自动弹窗选轨与载入字体。 |
| 编辑、时间轴、汉字计时器与重采样 | ✅ 完整复刻 | 按帧/VFR 平移时间 + 历史记录、日语罗马音假名匹配 `KaraokeMatcher` 交互式汉字计时器、保留标签翻译助手、分辨率重采样（含 `\p` 矢量绘图、矢量 `\clip`、画幅黑边模式与 `YCbCr` 色彩矩阵换算）、字体收集器（打包 `.zip` 与一键内嵌）。 |
| Karaoke Templater 与 Lua Automation 4 | ✅ 完整复刻（沙箱内） | 直接运行上游原版 `kara-templater.lua`（`code once/line/syl/furi`、`retime`、`relayer`、`maxloop`、`!Lua!`），补齐 Lua 5.1 `setfenv`/`loadstring`、完整 `subs` 元表、`register_macro` 与 `register_filter`、VFR `frame_from_ms`/`ms_from_frame`、`keyframes`、`aegisub.re`、`aegisub.unicode`、`lpeg`/`re` 与 MoonScript。（沙箱禁用 `ffi` 与宿主任意磁盘/进程读写。） |
| 视频预览与可视化排版 | ✅ 完整复刻 | JNI 调用 libass 0.17.4（`arm64-v8a` / `armeabi-v7a` / `x86_64`），8 种可视化排版拖拽（含三次贝塞尔矢量裁剪）全程在 `libass` 实时画面上工作；内置回退渲染器同步实现三次 B 样条、`BlurMaskFilter` 真实高斯模糊、`Camera` 3D 透视旋转、`\q0/\q3` 智能均衡换行与 `BorderStyle=3`。 |
| 音频波形与高分频谱打轴台 | ✅ 完整复刻 | 5 ms/桶 峰值 + RMS 波形与流式抗混叠 Hann-FFT 高分辨率频谱（约 16 ms/列），支持跟随滚动、自动提交/手动暂存提交、提交后下一行、纵向振幅缩放与逐字单元格卡拉OK切分条。 |
| SGMY 中日韩、歌词工作台、批量 AI 与实时协作 | ✅ 完整复刻 | 6 模式 OpenCC 词库 Trie + ICU 简繁转换、振假名复合词拆词注音、6 合 1 LRC/TTML 歌词工作台、`AssTagProtector` 批量 AI 翻译/校对/Whisper 打轴，以及 RFC 6455 WebSocket 三路字段级合并实时多人协作。 |
| 桌面系统专属插件 | ➖ 平台不适用 | Android 平台不存在 Windows DirectShow、Avisynth / VapourSynth 与 LuaJIT C `ffi`；音视频解码由 Media3 硬解与回退解码器负责。 |

逐项细节对照表见 [docs/COMPARISON.md](docs/COMPARISON.md)，演进记录见 [ROADMAP.md](ROADMAP.md)，更新日志见 [CHANGELOG.md](CHANGELOG.md)。

## 设备形态与输入

| 形态 | 布局 |
|---|---|
| 手机竖屏 | 底部五栏导航：字幕 / 打轴 / 排版 / 样式 / 导出；可折叠媒体栏与全量工具箱面板 |
| 手机横屏 | 左右双栏：左侧视频 + 音频打轴区，右侧编辑框 + 字幕网格 |
| 平板 / Samsung DeX | 桌面菜单栏（文件 编辑 字幕 时间轴 视频与音频 自动化 工具 视图）+ 快捷工具栏，三区可拖动分隔条 |
| 折叠屏 | 书本双页（Book）与悬停避让铰链（Tabletop）自适应姿态 |

## 项目结构

```
aegisub-android/
├── core/domain/      # 纯 Kotlin/JVM，全量单测覆盖：12 种字幕格式（含二进制 EBU-STL）、Matroska 解复用（zlib/CodecPrivate）、
│                     #   ASS 模型（Project Garbage + Extradata）、编辑与时间轴算法、Kana/KaraokeMatcher、YCbCr 重采样、
│                     #   Automation 4 Lua/MoonScript/LPeg + 原版 kara-templater.lua、SGMY 中日韩/歌词工作台/标签保护/协作模型
├── core/data/        # Room（工程、快照、书签）、DataStore 设置 + 热键、批量 AI 与 Whisper 客户端、
│                     #   RFC 6455 WebSocket 实时多人协作控制器
├── feature/preview/  # Media3 TextureView 播放器、虚拟视频时钟、5ms 峰值/RMS 波形 + 流式 Hann-FFT 频谱、
│                     #   libass JNI 精确预览 + 完整 3D/高斯模糊/三次 B 样条 Compose 渲染器、实时可视化排版与贝塞尔裁剪
├── feature/editor/   # 样式管理器、实时字体选择器、保留标签的翻译助手与样式助手
└── app/              # 自适应工作台、桌面菜单与工具栏、全套桌面与 SGMY 对话框、工程首页、设置（中英双语资源）
```

## 构建与测试

环境要求：JDK 17、Android SDK 35（`platforms;android-35`、`build-tools;35.0.0`）。

```bash
./gradlew test lintDebug assembleRelease
```

GitHub Actions 在每次推送时运行完整单元测试套件、Android Lint 静态检查与 R8 混淆 Release APK 打包。

## 许可证与来源

随包附带的第三方组件（libass、LuaJ、LuLPeg、MoonScript、Aegisub `include` 与 `autoload` 脚本库）及其许可证清单见 [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md)。

BSD 3-Clause，详见 [LICENCE](LICENCE)。独立实现、移植并改编自 [samgum/Aegisub](https://github.com/samgum/Aegisub) 与上游 [Aegisub](http://www.aegisub.org)（BSD）。由 **伤感咩吖（`samgum`）** 维护。
