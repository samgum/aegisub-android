# Aegisub Android

**English** | [简体中文](README_CN.md)

[![CI](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml/badge.svg)](https://github.com/samgum/aegisub-android/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/badge/release-v1.0.0-2563EB)](https://github.com/samgum/aegisub-android/releases/latest)
[![License](https://img.shields.io/badge/license-BSD%203--Clause-16A34A)](LICENCE)
[![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84)]()

A subtitle editor for Android that follows the workflow of desktop [Aegisub](http://www.aegisub.org) (grid + edit box + audio timing + visual typesetting) and ports the CJK tools of [samgum/Aegisub (SGMY)](https://github.com/samgum/Aegisub). Kotlin + Jetpack Compose + Media3.

**Author / Maintainer**: 伤感咩吖 (`samgum`) · **APK**: [GitHub Releases](https://github.com/samgum/aegisub-android/releases/latest)

> **What this is not.** This is an independent re-implementation, not a port of Aegisub's C++ code. It does not contain libass, a Lua interpreter, Avisynth/VapourSynth or an MKV demuxer. The preview renderer is written in Compose Canvas and approximates libass; it is good enough for timing, translation, styling and simple typesetting, but it is *not* pixel-identical to what a player will show. See [Fidelity](#fidelity-what-matches-and-what-does-not) below.

## Highlights

### Editor workflow
- Synchronised video stage, zoomable waveform/spectrogram timing deck, syntax-highlighted ASS edit box and a subtitle grid (`# / L / Start / End / CPS / Style / Actor / Effect / L / R / V / Text`), with undo/redo for every edit.
- Audio timing: drag start/end handles, lead-in/lead-out, play 500 ms before/after/first/last, karaoke syllable splitting, keyframe snapping (`# keyframe format v1`).
- Visual typesetting tools: crosshair, `\pos`, `\move`, `\frz`, `\frx/\fry` + `\org`, `\fscx/\fscy`, rectangular and vector `\clip/\iclip`.
- Playable dummy video with a customisable canvas, `Jump To` (`Ctrl+G`), VFR timecodes (`v1`/`v2`).
- Desktop-style dialogs: timing post-processor, 11-field paste-over, find/replace stepper, style manager, styling/translation assistants, kanji timer, select lines, sort, spell checker, fonts collector, resolution resampler, history snapshots, bookmarks.
- Export filters (Karaoke Templater, Clean Tags, Transform Framerate, Strip Tags) with UTF-8 / UTF-8 BOM / UTF-16LE / GB18030 / Big5 / Shift_JIS output.

### Automation (built-in scripts only)
- Karaoke Templater (`template line / pre-line / syl / char`, `all`, `noblank`, `notext`, `keeptags`, `fx`, `repeat N`, `$start/$end/$dur/$mid/$kdur/$x/$y/$si/$ci`, `!expression!`) — reimplemented in Kotlin, following `kara-templater.lua`.
- Clean Tags, Strip Tags, Add Edge Blur, Make Fullwidth, Karaoke Auto Lead-In, Select Overlaps.

### SGMY tools (from `samgum/Aegisub`)
- Fix Common Errors, lyric scroll generator, Simplified/Traditional Chinese conversion, text cleanup, paired-punctuation checker, Japanese furigana annotator, timing stitcher, same-style overlap checker, enhanced LRC / TTML lyric import, overflow and high-CPS highlighting, `0.25×–4×` speed, HDR detection, OpenAI-compatible AI assistant (key kept in memory only).

### Devices and input
- Adaptive layouts: phone portrait (bottom navigation), phone landscape, tablets/DeX (three-zone desktop layout with menu bar), foldables (book and tabletop postures).
- Hardware keyboard and mouse/trackpad: customisable hotkeys, right-click context menus, `Ctrl/Shift+Click` multi-select, wheel pan/zoom.

## Supported formats

| Format | Extensions | Read | Write | Notes |
|---|---|---|---|---|
| ASS | `.ass` | ✅ | ✅ | `[Script Info]`, `[V4+ Styles]`, `[Events]`, `[Fonts]` / `[Graphics]` UUEncoded attachments |
| SSA | `.ssa` | ✅ | ✅ | SSA v4 styles (18 fields, decimal colours, SSA alignment numbers) are converted |
| SRT | `.srt` | ✅ | ✅ | `<i>/<b>/<u>/<s>/<font color>` ⇄ ASS tags, multi-line cues ⇄ `\N` |
| WebVTT | `.vtt` | ✅ | ✅ | cue settings ignored; cue identifiers become the actor |
| TTML / DFXP | `.ttml`, `.dfxp`, `.xml` | ✅ | ✅ | word-level `<span>` karaoke, `ttm:role="x-bg"` |
| Enhanced LRC | `.lrc` | ✅ | ✅ | `<mm:ss.xx>` word karaoke → `{\kf}`, Apple Music end timestamps |
| MPEG-4 TTXT | `.ttxt` | ✅ | ✅ | |
| MicroDVD | `.sub` | ✅ | ✅ | frame-based; `{y:i}` style codes are kept as text |
| TranStation | `.transtation.txt` | ✅ | ✅ | |
| Adobe Encore | `.encore.txt` | ✅ | ✅ | |
| Plain text | `.txt` | ✅ | ✅ | |

Import detects the charset (UTF-8/16 with BOM, strict UTF-8, then GB18030 / Big5 / Shift_JIS).

## Fidelity: what matches and what does not

| Area | Status | Details |
|---|---|---|
| ASS/SSA/SRT/VTT parsing and writing | ✅ matches Aegisub | Round-trip of attachments, `[Script Info]` comments, dialogue whitespace, comma sanitising; covered by unit tests (`UpstreamParityRegressionTest`, ~390 domain tests). |
| Line operations, timing processor, paste-over, sort, resampler, framerate transform | ✅ ported from upstream logic | Behaviour compared against `TypesettingTools/Aegisub` sources. |
| Karaoke Templater and built-in macros | 🟡 subset | Only the bundled scripts; `code line/syl/once`, `retime`, `relayer`, `maxloop` and user `.lua` scripts are **not** supported. Unsupported `!expressions!` are left verbatim. |
| Preview rendering | 🟡 approximation | `\an`, margins, `\pos/\move`, `\fad/\fade`, `\t`, `\frz`, `\fscx/y`, `\fsp`, per-span `\fs \bord \shad` colours, `\clip/\iclip`, `\k/\ko/\kf`, `\p` drawings and line collision are rendered. `\blur/\be`, `\frx/\fry`, `\q0/\q3` wrapping and B-spline drawings are approximations. |
| Fonts | 🟡 | Embedded `[Fonts]` are unpacked and used for preview; system fonts are matched by name family only (sans/serif/mono). |
| Video | 🟡 | Media3 decoding; no Avisynth/VapourSynth, no MKV subtitle-track extraction. |
| Lua / Automation 4 scripting | ❌ | Not available. |

The detailed matrix lives in [docs/COMPARISON.md](docs/COMPARISON.md); the roadmap in [ROADMAP.md](ROADMAP.md).

## Project layout

```
aegisub-android/
├── core/domain/      # Pure Kotlin/JVM: formats, ASS model, automation, edit ops, SGMY tools (unit-tested)
├── core/data/        # Room (projects, snapshots, bookmarks), DataStore settings/hotkeys, AI client
├── feature/preview/  # Media3 player, dummy video clock, waveform/spectrogram, renderer, visual tools
├── feature/editor/   # Style manager and assistants
└── app/              # Adaptive workspace, menus/toolbar, dialogs, home, settings
```

## Building and testing

Requirements: JDK 17, Android SDK 35 (`platforms;android-35`, `build-tools;35.0.0`).

```bash
./gradlew test lintDebug assembleRelease
```

GitHub Actions runs the same command on every push.

## License

BSD 3-Clause — see [LICENCE](LICENCE). Ported and adapted from [samgum/Aegisub](https://github.com/samgum/Aegisub) and upstream [Aegisub](http://www.aegisub.org). Maintained by **伤感咩吖 (`samgum`)**.
