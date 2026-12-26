# Aegisub Android

**English** | [简体中文](README_CN.md)

[![CI](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml/badge.svg)](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/badge/release-v1.0.2-2563EB)](https://github.com/samgum/aegisub-android/releases/latest)
[![License](https://img.shields.io/badge/license-BSD%203--Clause-16A34A)](LICENCE)
[![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84)]()

Full-featured Android subtitle workstation replicating desktop [Aegisub](http://www.aegisub.org) and [samgum/Aegisub (SGMY)](https://github.com/samgum/Aegisub) — pixel-exact **libass** video preview with live visual typesetting handles, high-resolution **Hann-FFT spectrogram & peak/RMS waveform** audio timing deck, complete **Automation 4 Lua / MoonScript / LPeg / `kara-templater.lua`** runtime, lossless ASS (`[Aegisub Project Garbage]` / `[Aegisub Extradata]` / `[Fonts]`) and **12 subtitle formats + MKV demuxing**, plus the full SGMY CJK, Lyrics Workbench, tag-protected Batch AI, and Real-Time Collaboration suite. Built with Kotlin, Jetpack Compose, and Media3.

**Author / Maintainer**: 伤感咩吖 (`samgum`) · **APK**: [GitHub Releases](https://github.com/samgum/aegisub-android/releases/latest)

## Screenshots

| Workspace | Lua automation (Automation 4) |
| --- | --- |
| ![Workspace: subtitle grid, edit box, audio waveform and video preview](docs/screenshots/workspace.png) | ![Lua automation dialog listing the macros of a loaded script](docs/screenshots/lua-automation.png) |
| **Font picker** — system fonts with per-font previews, embedded `[Fonts]`, or type a name; writes `{\fn…}` to the selected lines | **Project home** — recent projects with search, import, new subtitles |
| ![Font picker dialog](docs/screenshots/font-picker.png) | ![Home screen](docs/screenshots/home.png) |

> **Architecture & desktop parity.** Re-implemented natively in Kotlin/JNI for Android rather than wrapping desktop wxWidgets C++, while matching upstream Aegisub and SGMY semantics end to end: video subtitles render through **libass 0.17.4** (including live during visual typesetting drags), backed by a secondary Compose/Canvas renderer supporting uniform cubic B-splines, `BlurMaskFilter` Gaussian `\blur`/`\be`, 3D `Camera` perspective `\frx/\fry`, `\q0/\q3` smart balanced wrapping, and `BorderStyle=3` opaque boxes. Lua runs on a sandboxed JVM interpreter with full Lua 5.1/Auto4 `setfenv`/`loadstring` compatibility, bundled upstream `karaskel` / `kara-templater.lua` / `utils` / `unicode` / `cleantags` / `aegisub.re` / `lpeg` / MoonScript. Only desktop OS-specific native hooks (`ffi`, host filesystem/process IO, Avisynth/VapourSynth) are excluded by Android sandboxing. See [Desktop Parity](#desktop-parity).

## Table of contents

- [Features](#features)
- [Supported formats](#supported-formats)
- [Keyboard shortcuts](#keyboard-shortcuts)
- [Workflow guide](#workflow-guide)
- [Desktop parity](#desktop-parity)
- [Devices and input](#devices-and-input)
- [Project layout](#project-layout)
- [Building and testing](#building-and-testing)
- [License and provenance](#license-and-provenance)

## Features

### Editing & desktop tools
- Synchronised **video stage**, **audio timing deck**, **edit box**, and **subtitle grid** (`# / L / Start / End / CPS / Style / Actor / Effect / L / R / V / Text`, sortable headers, multi-select, comment and overflow/CPS badges). Every edit is undoable with action descriptions; consecutive typing on the same line coalesces into one undo step.
- Edit box with ASS syntax highlighting, `B / I / U / S`, colour picker (HSV / RGB / hex / `&HBBGGRR&`), per-line style/actor/margins/effect/layer/comment toggles, `\N` insertion, quick-tag strip, character and CPS readout, and CJK IME-safe live cursor handling.
- Line & timing operations:
  - **Split** (midpoint / by karaoke / at video time), **Join** (keep first / concatenate / as karaoke), **Recombine Lines** (upstream algorithm), duplicate, insert before/after, move, delete, sort (all or selected).
  - **Shift Times**: shift by `H:MM:SS.cc` time or **by exact frames** (CFR & VFR timecodes), `All rows / Selected rows / Selection onward`, optional inline `\move/\t/\fad` shifting, and persistent **Shift History**.
  - **Timing Post-Processor** (style filter, lead-in/out with full-script collision checks, adjacent snapping with bias, frame-accurate keyframe snapping), **Snap to Scene**, **Shift to Current Frame**, **Make Times Continuous**, **Paste Over** (11 selectable fields + clipboard auto-load), **Select Lines** (field/mode/case/comment filters + set/add/subtract/intersect), **Find & Replace** (regex + tag-skipping).
  - **Interactive Kanji Timer**: visual 2-row Source Syllable ↔ Target Character group linker powered by a full Japanese romaji↔kana/kanji `KaraokeMatcher` lookahead engine, plus batch style projection.
  - **Tag-preserving Translation Assistant** (steps per `DialogueBlock.Plain` segment without touching `{...}` override tags or `Actor`, with Play Audio/Video, Insert Original, Auto-Seek) and **Styling Assistant** (type-ahead filter, Play Audio/Video, Auto-Seek).
  - **Style Manager** (live preview, editable style name, 9-grid `\an`, `BorderStyle` 1/3, storage library), **Script Properties** (`LayoutResX/Y`, `YCbCr Matrix`, `WrapStyle` selector, `From video`, full authorship metadata), **Resolution Resampler** (aspect-ratio border modes, `\p` drawing & vector `\clip` scaling, `YCbCr` `TV.601`↔`TV.709` colour conversion, `template`/`code` protection), **Attachments Manager** (multi-file font/graphic embed, batch extract & delete), **Fonts Collector** (used-style/glyph verification, `.zip` font archive export, one-click embed into `[Fonts]`), and **Spell Checker**.

### Audio and video
- Media3 hardware-accelerated playback (`TextureView` compositing), `0.25×–4×` speed, audio track switching, volume control, HDR10/HLG flagging, embedded subtitle suppression (no double-burn underneath `libass`), playable **dummy video** (fractional FPS e.g. `24000/1001`, frame/duration calculator, custom RGB colour), `Jump To` (`Ctrl+G`), frame stepping, keyframes (`# keyframe format v1`) and VFR timecodes (`v1`/`v2`) import/export.
- **Automatic MKV subtitle & font prompt on video open**: opening an `.mkv` / `.webm` video automatically probes embedded subtitle tracks (`CodecPrivate` styles/info + `zlib`-compressed blocks supported) and muxed fonts, popping up a non-destructive track selector (*"Keep current subtitles"* or import any embedded track + fonts in one tap).
- **High-resolution waveform & spectrogram deck**: streaming **5 ms/bucket peak + RMS** dual-envelope waveform and anti-aliased **Hann-windowed FFT spectrogram** (~16 ms/column × 96 frequency bins rendered via viewport bitmaps), zoom (`2 s – 60 s`), vertical amplitude zoom, pixel-proportional keyframe snapping, **Auto-Scroll**, **Auto-Commit** (staged pending timing when off), **Next-Line-on-Commit**, 500 ms before/after/first/last/to-end audition, and an interactive **Karaoke Character-Cell Syllable Split Bar** (`\k` / `\kf` / `\ko`).

### Visual typesetting (live on `libass`)
Eight tools running **directly over live pixel-exact `libass` preview** (with header-cached sub-millisecond `[Events]` reloads during drags and a single undo step on release): crosshair, `\pos`, `\move` (preserving `t1, t2`), `\frz`, `\frx/\fry` + `\org`, `\fscx/\fscy`, rectangular `\clip/\iclip`, and **structured spline vector `\clip/\iclip`** (`Drag`, `+Line`, `+Cubic Bézier` with tangent handles, `Insert`, `Delete`, shaded outside mask); live coordinate HUD, pinch / `Ctrl+wheel` zoom (50 %–300 %), aspect-ratio overrides, safe-area guides, right-click video menu.

### Automation (complete Automation 4)
- **Lua & MoonScript runtime**: loads any `.lua` or `.moon` script; supports `aegisub.register_macro` (including validation/active hooks and `(sel, act)` selection return values) and `aegisub.register_filter` (wired into Export Filters); renders `aegisub.dialog.display` natively (including Auto4 `{ ok = ..., cancel = ... }` button maps).
- Full Lua 5.1/Auto4 environment compatibility (`setfenv`, `getfenv`, `loadstring`, `unpack`), full `subs` metatable (`subs.n`, `subs[0]` append, `subs[i] = nil` delete, multi-index/table `subs.delete`, vararg section-aware `subs.append`, `section`/`raw`/`extra` extradata), VFR-aware `aegisub.frame_from_ms` / `ms_from_frame`, `aegisub.keyframes`, `aegisub.video_size`, `aegisub.text_extents` (system + embedded `[Fonts]` metrics), `aegisub.re` (regex module), `aegisub.unicode` (full Unicode case/codepoint iteration), `aegisub.clipboard`, pure-Lua `lpeg`/`re`, and bundled upstream `karaskel`, `utils`, `cleantags`, `unicode`.
- **Built-in Karaoke Templater** runs the **genuine upstream `kara-templater.lua`** — 100 % support for `code once / line / syl / furi`, `template line / pre-line / syl / char / furi`, `multi`, `fxgroup`, `tenv.retime`, `tenv.relayer`, `tenv.maxloop`, and arbitrary Lua `!expressions!`, alongside Clean Tags, Strip Tags, Add Edge Blur, Make Fullwidth, Karaoke Auto Lead-In, and Select Overlaps.

### SGMY tools (full parity with `samgum/Aegisub`)
- **CJK & timing**: Fix Common Errors, Lyric Scroll Generator (style pairing, motion-conflict cleanup), **OpenCC-lexicon Greedy-Trie Simplified ↔ Traditional Chinese Converter** (`S2T`, `T2S`, `S2TWP`, `TW2SP`, `S2HK`, `HK2S` + Android ICU), Subtitle Text Cleaner (smart closing-quote period handling), Paired-Punctuation Checker, **Japanese Furigana Annotator** (Ext-B–F kanji, sub-compound longest-prefix matching, transparent ruby alignment), VFR-aware Timing Stitcher, Same-Style Overlap Checker, overflow & high-CPS highlighting.
- **LRC / TTML Lyrics Workbench**: timestamp anomaly scanner & bracket syntax repair, untimed translation mapper (auto-skipping credits & `[Chorus]` headers across 4 merge modes), bilingual line splitter, linear drift correction (`t' = a·t + b`), word-to-line converter, and lyrics cleaner.
- **Tag-Protected AI Suite**: deterministic `⟦0⟧` `AssTagProtector` ensuring LLMs never corrupt `{...}` override tags or `\N`; **Batch Multi-Line AI Translation** (4 bilingual/replace modes, context window, glossary), **Batch Multi-Line AI Proofreading / QA Review** (selective diff apply), **Whisper / ASR Audio Timing** (`verbose_json` segment & word-level `{\kf}` generation), model list fetching, and `thinking` reasoning support (API keys held in memory or local settings only).
- **Real-Time Collaboration**: WebSocket collaborative room sync (`aegisub-sync://` / `ws://` / `wss://`), roles (`Host`, `Editor`, `Timer`, `Translator`, `Typesetter`, `Viewer`), per-line locks, chat, and conflict-free **3-way per-field line merging**.

### Project and data
- Room persistence with revision-ordered background autosave + `ON_STOP` synchronous flush, **history snapshots** with restore, bookmarks, duplicate/rename, and global `ACTION_VIEW` external file opening from any screen.
- Import charset detection: BOM → strict UTF-8 → GB18030 → Big5 → Shift_JIS.
- Export filters (Karaoke Templater, Clean Tags, Fix Styles, Transform Framerate CFR/VFR, Strip Tags, plus registered Lua export filters) and charsets (UTF-8, UTF-8 BOM, UTF-16LE, GB18030, Big5, Shift_JIS).
- Complete Chinese (default) and English UI localization.

## Supported formats

| Format | Extensions | Read | Write | Notes |
|---|---|---|---|---|
| ASS | `.ass` | ✅ | ✅ | `[Script Info]` (comments kept), `[Aegisub Project Garbage]`, `[V4+ Styles]`, `[Events]` (custom `Format:` columns), `[Fonts]` / `[Graphics]`, `[Aegisub Extradata]` (`{=<id>}`) |
| SSA | `.ssa` | ✅ | ✅ | SSA v4 18-field styles, decimal BGR colours, SSA alignment ⇄ `\an` |
| SRT | `.srt` | ✅ | ✅ | Stack-based `<font color/face/size>` (CSS names & hex) + `<b>/<i>/<u>/<s>` ⇄ ASS tags; HTML entities; multi-line cues ⇄ `\N` |
| WebVTT | `.vtt` | ✅ | ✅ | `NOTE`/`STYLE`/`REGION` parsing, `<v Speaker>` → Actor, `align:/line:/position:` ⇄ `\an` & `\pos` |
| TTML / DFXP | `.ttml` `.dfxp` `.xml` | ✅ | ✅ | `<ttm:title>`, `<ttm:agent>`, Apple Music `<iTunesMetadata>` translations/transliterations, `itunes:songPart`, nested `x-bg` word karaoke |
| Enhanced LRC | `.lrc` | ✅ | ✅ | `<mm:ss.xx>` word karaoke ⇄ `{\kf}`, empty-timestamp clear-markers, same-timestamp bilingual tracks, `[ti:/ar:/al:/by:]` metadata |
| MicroDVD | `.sub` | ✅ | ✅ | `{f1}{f2}` & `[f1][f2]`, `{1}{1}<fps>` header, bidirectional `{Y/y:i,b,u,s}`, `{c:$BBGGRR}`, `{s:size}`, `{f:font}`, `{P:x,y}` ⇄ ASS tags |
| EBU Tech 3264 | `.stl` | ✅ | ✅ | Binary 1024-byte GSI + 128-byte TTI broadcast subtitles (ISO 6937-2 / ISO 8859 / UTF-8, inline styles, row/box alignment) |
| MPEG-4 TTXT | `.ttxt` | ✅ | ✅ | GPAC `<TextSampleDescription>` (`<FontTable>/<TextBox>/<Style>`) & `<TextSample>` |
| TranStation / Adobe Encore | `.txt` | ✅ | ✅ | PAL & true NTSC 29.97 SMPTE drop-frame timecodes |
| Plain text | `.txt` | ✅ | ✅ | Actor separator & comment prefix support |
| Matroska / WebM | `.mkv` `.webm` | subtitle tracks + attachments | — | `S_TEXT/ASS`, `SSA`, `UTF8`, `WEBVTT` (`CodecPrivate` headers + `zlib` decompression) & muxed fonts/graphics; auto-prompted on video open |
| Lua / MoonScript | `.lua` `.moon` | run | — | Automation 4 macros & export filters |

## Keyboard shortcuts

Default bindings (customisable in Settings → 热键 / Hotkeys, with automatic conflict unbinding):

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

Single-key bindings only fire when text inputs are unfocused; inside text fields standard editing shortcuts (`Ctrl+Backspace`, `Ctrl+←/→`) and inline formatting (`Ctrl+B/I/U`, `Shift+Enter`) work naturally.

## Workflow guide

1. **Create or import** a project on Home (blank 1920×1080 script, import `.ass/.srt/.lrc/.ttml/.stl/…`, or open directly from your system file manager).
2. **Attach media** (*Video → Open Video or Audio*) or create a **dummy video** canvas. If the video is an `.mkv` / `.webm` with embedded subtitles or fonts, pick a track in the popup (or choose *Keep current subtitles*).
3. **Time** in the audio deck using the 5 ms peak/RMS waveform or high-resolution FFT spectrogram: drag handles, press `A` / `S`, toggle Karaoke mode to split characters into `\k/\kf/\ko` syllables, and run the Timing Post-Processor.
4. **Translate & edit** in the edit box, tag-preserving Translation Assistant, or SGMY Batch AI Translation / Proofreading panel.
5. **Style & typeset** in the Style Manager and drag `\pos`, `\move`, 3D rotations, or cubic Bézier `\clip` handles directly over live **libass** video preview.
6. **Automate** with the real `kara-templater.lua` or any custom `.lua` / `.moon` Automation 4 script.
7. **Export** (*File → Export Subtitles*) with CFR/VFR framerate, tag, style, or Lua filters and target charset.

## Desktop parity

| Subsystem | Status | Implementation details |
|---|---|---|
| ASS / SSA / SRT / VTT / TTML / LRC / MicroDVD / EBU-STL / TTXT / Encore / TranStation / TXT | ✅ Full parity | `[Aegisub Project Garbage]`, `[Aegisub Extradata]`, `[Fonts]`/`[Graphics]` UUEncode, stack-based HTML/SRT & MicroDVD tags, WebVTT cue positioning, Apple Music TTML & Enhanced LRC, binary EBU Tech 3264 `.stl`, NTSC drop-frame SMPTE. |
| MKV demuxer & video integration | ✅ Full parity | Pure-Kotlin EBML demuxer (`CodecPrivate` ASS headers, `zlib` & header-stripping decompression, all lacing modes, `TimestampScale`, unknown-size clusters) + automatic track/font picker popup on MKV video open. |
| Editing, timing, Kanji Timer & Resampler | ✅ Full parity | Frame/VFR `Shift Times` + history, `KaraokeMatcher` Japanese Kanji Timer, tag-preserving `Translation Assistant`, `Resolution Resampler` (`\p` drawings, vector `\clip`, aspect borders, `YCbCr` colour matrix), `Fonts Collector` (`.zip` export & `[Fonts]` embed). |
| Karaoke Templater & Lua Automation 4 | ✅ Full parity (sandboxed) | Bundled upstream `kara-templater.lua` (`code once/line/syl/furi`, `retime`, `relayer`, `maxloop`, `!Lua!`), Lua 5.1 `setfenv`/`loadstring`, full `subs` metatable, `register_macro` & `register_filter`, VFR `frame_from_ms`/`ms_from_frame`, `keyframes`, `aegisub.re`, `aegisub.unicode`, `lpeg`/`re`, MoonScript. (`ffi` and raw host file/process IO excluded by sandbox.) |
| Video preview & visual typesetting | ✅ Full parity | libass 0.17.4 via JNI (`arm64-v8a`, `armeabi-v7a`, `x86_64`) stays active during live 8-mode visual typesetting drags (including cubic Bézier vector clips). Secondary Compose renderer also implements exact cubic B-splines, `BlurMaskFilter` `\blur/\be`, 3D `Camera` `\frx/\fry`, `\q0/\q3` smart wrap, and `BorderStyle=3`. |
| Audio waveform & spectrogram | ✅ Full parity | 5 ms/bucket peak + RMS waveform and streaming anti-aliased Hann-FFT spectrogram (~16 ms/column), Auto-Scroll, Auto-Commit, Next-Line-on-Commit, vertical amplitude zoom, and character-cell Karaoke syllable split bar. |
| SGMY CJK, Lyrics, Batch AI & Collaboration | ✅ Full parity | 6-variant OpenCC-Trie + ICU Chinese conversion, Furigana sub-compound matcher, 6-tool LRC/TTML Workbench, `AssTagProtector` Batch AI Translate / Review / Whisper Timing, and RFC 6455 WebSocket 3-way-merge Real-Time Collaboration. |
| Desktop OS-only plugins | ➖ Platform N/A | Windows DirectShow, Avisynth / VapourSynth, and LuaJIT C `ffi` do not exist on Android; Media3 hardware/fallback decoders handle media playback. |

Detailed per-feature matrix: [docs/COMPARISON.md](docs/COMPARISON.md) · Roadmap & milestone log: [ROADMAP.md](ROADMAP.md) · Release history: [CHANGELOG.md](CHANGELOG.md).

## Devices and input

| Posture | Layout |
|---|---|
| Phone portrait | Bottom navigation: 字幕 / 打轴 / 排版 / 样式 / 导出; collapsible media bar & full Studio Toolbox |
| Phone landscape | Two columns: video + audio deck on the left, edit box + grid on the right |
| Tablet / Samsung DeX | Desktop menu bar (文件 编辑 字幕 时间轴 视频与音频 自动化 工具 视图) + toolbar, three-zone layout with draggable splitters |
| Foldables | Book (dual page) and tabletop (hinge-aware) postures |

## Project layout

```
aegisub-android/
├── core/domain/      # Pure Kotlin/JVM, unit-tested: 12 subtitle formats + EBU-STL, Matroska demuxer (zlib/CodecPrivate),
│                     #   ASS model (Project Garbage + Extradata), edit ops, Kana/KaraokeMatcher, YCbCr Resampler,
│                     #   Automation 4 Lua/MoonScript/LPeg + upstream kara-templater.lua, SGMY CJK/Lyrics/TagProtector/Collab
├── core/data/        # Room (projects, snapshots, bookmarks), DataStore settings + hotkeys, Batch AI & Whisper client,
│                     #   RFC 6455 WebSocket real-time collaboration controller
├── feature/preview/  # Media3 TextureView player, dummy video clock, 5ms peak/RMS waveform + streaming Hann-FFT spectrogram,
│                     #   libass JNI exact preview + full 3D/blur/B-spline Compose renderer, live visual typesetting & Bezier clip
├── feature/editor/   # Style manager, font picker, tag-preserving Translation Assistant & Styling Assistant
└── app/              # Adaptive workspace, desktop menus/toolbar, full desktop & SGMY dialogs, home, settings (zh / en)
```

## Building and testing

Requirements: JDK 17, Android SDK 35 (`platforms;android-35`, `build-tools;35.0.0`).

```bash
./gradlew test lintDebug assembleRelease
```

GitHub Actions runs the full unit test suite, Android Lint, and R8-minified Release APK build on every push.

## License and provenance

Bundled third-party components (libass, LuaJ, LuLPeg, MoonScript, Aegisub include & autoload libraries) and their licences are listed in [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md).

BSD 3-Clause — see [LICENCE](LICENCE). Independently implemented, ported, and adapted from [samgum/Aegisub](https://github.com/samgum/Aegisub) and upstream [Aegisub](http://www.aegisub.org) (BSD). Maintained by **伤感咩吖 (`samgum`)**.
