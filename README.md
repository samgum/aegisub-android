# Aegisub Android

**English** | [简体中文](README_CN.md)

[![CI](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml/badge.svg)](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/badge/release-v1.0.2-2563EB)](https://github.com/samgum/aegisub-android/releases/latest)
[![License](https://img.shields.io/badge/license-BSD%203--Clause-16A34A)](LICENCE)
[![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84)]()

A subtitle editor for Android that follows the workflow of desktop [Aegisub](http://www.aegisub.org) (subtitle grid + edit box + audio timing + visual typesetting), ports the CJK tools of [samgum/Aegisub (SGMY)](https://github.com/samgum/Aegisub), and can run Aegisub **Automation 4 Lua scripts**. Kotlin + Jetpack Compose + Media3.

**Author / Maintainer**: 伤感咩吖 (`samgum`) · **APK**: [GitHub Releases](https://github.com/samgum/aegisub-android/releases/latest)

## Screenshots

Captured from the v1.0.1 build on an Android 15 tablet-size screen (1600×1000, English UI; the default UI language is Chinese).

| Workspace | Lua automation (Automation 4) |
| --- | --- |
| ![Workspace: subtitle grid, edit box, audio waveform and video preview](docs/screenshots/workspace.png) | ![Lua automation dialog listing the macros of a loaded script](docs/screenshots/lua-automation.png) |
| **Font picker** — system fonts with per-font previews, embedded `[Fonts]`, or type a name; writes `{\fn…}` to the selected lines | **Project home** — recent projects with search, import, new subtitles |
| ![Font picker dialog](docs/screenshots/font-picker.png) | ![Home screen](docs/screenshots/home.png) |


> **What this is and is not.** This is an independent re-implementation, not a port of Aegisub's C++ code. The video preview renders subtitles with **libass** (the same library mpV/VLC use), so what you see is what a player shows; a Compose-Canvas approximation remains as a fallback and powers the drag handles of the visual typesetting tools. Lua runs on a pure-Java interpreter with an Auto4-compatible API subset, `lpeg`/`re` and MoonScript. Media3 plays the attached video/audio (decoder fallback enabled); there is no Avisynth/VapourSynth or MKV *video* subtitle-track selection. See [Fidelity](#fidelity-what-matches-and-what-does-not).

## Table of contents

- [Features](#features)
- [Supported formats](#supported-formats)
- [Keyboard shortcuts](#keyboard-shortcuts)
- [Workflow guide](#workflow-guide)
- [Fidelity: what matches and what does not](#fidelity-what-matches-and-what-does-not)
- [Devices and input](#devices-and-input)
- [Project layout](#project-layout)
- [Building and testing](#building-and-testing)
- [Known limitations and roadmap](#known-limitations-and-roadmap)
- [License and provenance](#license-and-provenance)

## Features

### Editing
- Synchronised **video stage**, **audio timing deck**, **edit box** and **subtitle grid** (`# / L / Start / End / CPS / Style / Actor / Effect / L / R / V / Text`, sortable headers, multi-select, comment and overflow/CPS badges). Every edit is undoable; continuous typing is one undo step.
- Edit box with ASS syntax highlighting, `B / I / U / S`, colour picker (HSV / RGB / hex / `&HBBGGRR&`), per-line style/actor/margins/effect/layer/comment toggles, `\N` insertion, quick-tag strip, character and CPS readout.
- Line operations: split (midpoint / by karaoke / at video time), join (keep first / concatenate / as karaoke), recombine, duplicate, insert before/after, move, delete, sort (start/end/layer/style/actor/effect/text, all or selected), select by criteria, find & replace with field selector and regex; font picker (system + embedded fonts with live previews) for `{\fn…}` and style fonts; time/number fields keep what you type and validate on commit.
- Timing tools: timing post-processor (style filter, lead-in/out, make adjacent with bias, keyframe snapping), shift times, snap to scene, make times continuous, kanji timer, bookmarks, stitch timings, same-style overlap check.
- Styles: manager with live preview, 9-grid `\an` selector, batch style replacement, resolution resampler, spelling/typo checker, fonts collector, SGMY fix-common-errors and text cleanup.

### Audio and video
- Media3 playback with hardware decoding, `0.25×–4×` speed, HDR10/HLG flagging, playable **dummy video** with custom canvas, `Jump To` (`Ctrl+G`), frame stepping, keyframes (`# keyframe format v1`) and VFR timecodes (`v1`/`v2`) import/export.
- Waveform + spectrum timing deck with zoom (`2 s – 60 s` window), drag handles, lead-in/out, 500 ms before/after/first/last audition, karaoke syllable splitting.
- **MKV import**: reads subtitle tracks (`S_TEXT/UTF8`, `S_TEXT/ASS`, `S_TEXT/SSA`, `S_TEXT/WEBVTT`) and embedded fonts/images from Matroska/WebM files without decoding audio or video; missing styles are added automatically.

### Visual typesetting
Eight tools: crosshair, `\pos`, `\move`, `\frz`, `\frx/\fry` + `\org`, `\fscx/\fscy`, rectangular `\clip/\iclip`, vector `\clip/\iclip`; live coordinate HUD, pinch / `Ctrl+wheel` zoom (50 %–300 %), safe-area guides, right-click video menu.

### Automation
- **Lua scripts (Automation 4)**: load any `.lua` script; macros registered with `aegisub.register_macro` are listed and can be run; `aegisub.dialog.display` is rendered as a native form. Ships the upstream `include` libraries (`karaskel`, `utils`, `cleantags`, `unicode`), so scripts like `kara-templater.lua` work. `require "lpeg"` / `"re"` are served by a bundled pure-Lua LPeg, `.moon` scripts are compiled by a bundled MoonScript, `text_extents` measures with the system font engine (embedded fonts included). Scripts run in a sandbox (no file or process access, no Java interop) with a Cancel button and a 5-minute watchdog; errors are reported, never crash the app. Limitation: no `ffi`.
- Built-in Automation macros (Kotlin): Karaoke Templater (`line / pre-line / syl / char`, `all`, `noblank`, `notext`, `keeptags`, `fx`, `repeat N`, `$vars`, `!expressions!`), Clean Tags, Strip Tags, Add Edge Blur, Make Fullwidth, Karaoke Auto Lead-In, Select Overlaps.

### SGMY tools (ported from `samgum/Aegisub`)
Fix Common Errors, lyric scroll generator, Simplified/Traditional Chinese conversion, subtitle text cleanup, paired-punctuation checker, Japanese furigana annotator, timing stitcher, style overlap checker, enhanced LRC / TTML lyric import, overflow and high-CPS highlighting, OpenAI-compatible AI assistant (API key kept in memory only).

### Project and data
- Projects stored in Room with autosave (debounced + flush on exit), **history snapshots** with restore, bookmarks, duplicate/rename.
- Import charset detection: BOM → strict UTF-8 → GB18030 → Big5 → Shift_JIS.
- Export filters (Karaoke Templater, Clean Tags, Transform Framerate, Strip Tags) and charsets (UTF-8, UTF-8 BOM, UTF-16LE, GB18030, Big5, Shift_JIS); share through the system file picker.
- Chinese (default) and English UI via the language setting.

## Supported formats

| Format | Extensions | Read | Write | Notes |
|---|---|---|---|---|
| ASS | `.ass` | ✅ | ✅ | `[Script Info]` (comments kept), `[V4+ Styles]`, `[Events]`, `[Fonts]` / `[Graphics]` attachments |
| SSA | `.ssa` | ✅ | ✅ | SSA v4 styles (18 fields, decimal colours, SSA alignment numbers) are converted |
| SRT | `.srt` | ✅ | ✅ | `<i>/<b>/<u>/<s>/<font color>` ⇄ ASS tags; multi-line cues ⇄ `\N` |
| WebVTT | `.vtt` | ✅ | ✅ | cue settings ignored; cue identifiers become the actor |
| TTML / DFXP | `.ttml` `.dfxp` `.xml` | ✅ | ✅ | word-level `<span>` karaoke, `ttm:role="x-bg"` |
| Enhanced LRC | `.lrc` | ✅ | ✅ | `<mm:ss.xx>` word karaoke → `{\kf}`, Apple Music end timestamps |
| MPEG-4 TTXT | `.ttxt` | ✅ | ✅ | |
| MicroDVD | `.sub` | ✅ | ✅ | frame-based; `{y:i}` codes kept as text |
| TranStation / Adobe Encore | `.txt` | ✅ | ✅ | |
| Plain text | `.txt` | ✅ | ✅ | with text import (actor separator) |
| Matroska / WebM | `.mkv` `.webm` | subtitle tracks + attachments | — | see MKV import |
| Lua | `.lua` | run | — | Automation 4 scripts |

## Keyboard shortcuts

Default bindings (customisable in Settings → 热键 / Hotkeys):

| Action | Keys | Action | Keys |
|---|---|---|---|
| Undo / Redo | `Ctrl+Z` / `Ctrl+Y` (also `Ctrl+Shift+Z`) | Play / pause | `Space` |
| Save snapshot / Export | `Ctrl+S` / `Ctrl+E` | Play line | `R` |
| Find & replace | `Ctrl+F` | Seek back / forward | `←` / `→` |
| Duplicate line | `Ctrl+D` | Frame back / forward | `Ctrl+←` / `Ctrl+→` |
| Delete lines | `Ctrl+Del` | Speed down / up / reset | `Ctrl+[` / `Ctrl+]` / `Ctrl+0` |
| Split line | `Ctrl+Shift+K` | Set start / end to video | `A` / `S` |
| Join keep first / concatenate / as karaoke | `Ctrl+J` / `Ctrl+Shift+J` / `Shift+Alt+J` | Add lead-in / lead-out | `C` / `V` |
| Insert before / after | `Ctrl+Alt+I` / `Ctrl+Shift+I` | Select previous / next line | `W` / `D` |
| Copy / paste lines | `Ctrl+Shift+C` / `Ctrl+Shift+V` | Commit and go to next line | `Enter` or `G` |
| Select all | `Ctrl+Shift+A` | Bold / italic / underline in edit box | `Ctrl+B` / `Ctrl+I` / `Ctrl+U` |
| Move line up / down | `Alt+↑` / `Alt+↓` | Insert `\N` at caret | `Shift+Enter` |
| Jump to time / frame | `Ctrl+G` | Cycle tag display | `Ctrl+Shift+T` |
| Fix common errors / lyric scroll | `Ctrl+Shift+F` / `Ctrl+Shift+L` | | |

Single-key bindings only fire when the edit box is not focused; inside the edit box only `Ctrl`/`Alt` combinations apply.

## Workflow guide

1. **Create or import** a project on the home screen (new blank 1920×1080 script, or import `.ass/.srt/.lrc/…`; GBK files are detected automatically).
2. **Attach media** (视频 → 打开视频或音频文件) or use a dummy video canvas when you only need a frame of reference.
3. **Time** in the audio deck: click to set the start, drag handles, use `A` / `S` to snap to the current position, run the timing post-processor for lead-in/out and snapping.
4. **Translate / edit** in the edit box; `Enter` commits and moves to the next line. Use the translation assistant or the AI sheet for drafts.
5. **Style** in the style manager; use the visual typesetting tools on the video stage for `\pos` / `\move` / clipping.
6. **Automate**: apply Karaoke Templater or load a Lua script (自动化 → 运行 Lua 自动化脚本). Results are undoable.
7. **Export** (文件 → 导出字幕与歌词) with filters and the target charset, or share the `.ass` directly.

## Fidelity: what matches and what does not

| Area | Status | Details |
|---|---|---|
| ASS/SSA/SRT/VTT parsing and writing | ✅ matches Aegisub | Attachments, `[Script Info]` comments, dialogue whitespace, comma sanitising; covered by unit tests (`UpstreamParityRegressionTest`, Matroska and Lua tests, ~450 tests). |
| Line operations, timing processor, paste-over, sort, resampler, framerate transform, recombine | ✅ ported from upstream logic | Behaviour compared against `TypesettingTools/Aegisub` sources. |
| Karaoke Templater (built-in) | 🟡 subset | Bundled behaviour only; for `code line/syl/once`, `retime`, `relayer` use the Lua runtime with the real `kara-templater.lua`. |
| Lua / Automation 4 | 🟡 subset of the API | `register_macro`, `dialog.display`, `progress`, `debug`, `text_extents` (system font metrics), `video_size`, `parse_karaoke_data`, `include` of bundled libraries, `lpeg`/`re` (pure-Lua LPeg), MoonScript (`.moon`). No `ffi` or file IO. |
| Preview rendering | ✅ libass (View → Exact preview) with a 🟡 Compose fallback | libass renders the real thing (blur, 3D rotation, wrapping, splines, fonts). The fallback and the typesetting handles use the built-in approximation: `\an`, margins, `\pos/\move`, `\fad/\fade`, `\t`, `\frz`, `\fscx/y`, `\fsp`, per-span `\fs \bord \shad` colours, `\clip/\iclip`, `\k/\ko/\kf` (glyph-width sweep), `\p` drawings, collision avoidance, `\q2`. `\blur/\be`, `\frx/\fry`, `\q0/\q3`, B-splines are approximations. |
| Fonts | 🟡 | Embedded `[Fonts]` (and MKV fonts) are unpacked and used for preview; system fonts are matched by family only. |
| Video | 🟡 | Media3 decoding; no Avisynth/VapourSynth; Dolby Vision profile 5 is not tone-mapped. |
| Pixel-identical libass output | ✅ | libass 0.17.4 via JNI (`io.github.peerless2012:ass-kt`); toggle *View → Exact preview (libass)*. |

The per-feature matrix lives in [docs/COMPARISON.md](docs/COMPARISON.md); the roadmap in [ROADMAP.md](ROADMAP.md); release history in [CHANGELOG.md](CHANGELOG.md).

## Devices and input

| Posture | Layout |
|---|---|
| Phone portrait | Bottom navigation: 字幕 / 打轴 / 排版 / 样式 / 导出; collapsible media bar |
| Phone landscape | Two columns: video + audio deck on the left, edit box + grid on the right |
| Tablet / Samsung DeX | Desktop menu bar (文件 编辑 字幕 时间轴 视频与音频 自动化 工具 视图) + toolbar, three-zone layout with draggable splitters |
| Foldables | Book (dual page) and tabletop (hinge-aware) postures |

Hardware keyboard and mouse/trackpad: customisable hotkeys, right-click context menus, `Ctrl/Shift+Click` multi-select, wheel pan / `Ctrl+wheel` zoom, hover coordinates. Soft keyboard: Enter inserts `\N`; use the commit button next to the text field (or `G` on a hardware keyboard) to commit and move on.

## Project layout

```
aegisub-android/
├── core/domain/      # Pure Kotlin/JVM, unit-tested: formats (ASS/SSA/SRT/VTT/TTML/LRC/…), Matroska demuxer,
│                     #   ASS model, edit ops, Automation engine, Lua runtime (LuaJ), SGMY tools
├── core/data/        # Room (projects, snapshots, bookmarks), DataStore settings + hotkeys, AI client
├── feature/preview/  # Media3 player, dummy video clock, waveform/spectrogram extractor, Compose renderer, typesetting tools
├── feature/editor/   # Style manager and assistants
└── app/              # Adaptive workspace, menus/toolbar, dialogs, home, settings, resources (zh default, en)
```

Resources include the upstream Aegisub `automation/include` Lua libraries (BSD), used by the Lua runtime.

## Building and testing

Requirements: JDK 17, Android SDK 35 (`platforms;android-35`, `build-tools;35.0.0`). The Lua runtime is a pure-Java dependency (`org.luaj:luaj-jse`), no NDK needed.

```bash
./gradlew test lintDebug assembleRelease
```

GitHub Actions runs the same command on every push and uploads the release APK as an artifact.

## Known limitations and roadmap

1. Renderer polish of the Compose fallback (used for typesetting handles): `\blur/\be`, `\q0/\q3`, real B-splines.
2. Lua: remaining Auto4 API (`retime`, `relayer`, `code line/syl/once` helpers).
3. Full-resolution spectrum cache like desktop Aegisub.

## License and provenance

Bundled third-party components (libass, LuaJ, LuLPeg, MoonScript, Aegisub include libraries) and their licences are listed in [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md).

BSD 3-Clause — see [LICENCE](LICENCE). Independently implemented, ported and adapted from [samgum/Aegisub](https://github.com/samgum/Aegisub) and upstream [Aegisub](http://www.aegisub.org) (BSD); bundles Aegisub's `automation/include` Lua libraries (BSD) and [LuaJ](https://github.com/luaj/luaj) 3.0.1 (MIT). Maintained by **伤感咩吖 (`samgum`)**.



