# Feature comparison: desktop Aegisub / SGMY ↔ Aegisub Android

Status legend:

- ✅ **Ported** — behaviour follows the upstream source and is covered by unit tests where it is pure logic.
- 🟡 **Approximate** — exists, but the implementation differs from upstream in documented ways.
- ❌ **Missing** — not available on Android in this project.

"Upstream" refers to [TypesettingTools/Aegisub](https://github.com/TypesettingTools/Aegisub) `master`; "SGMY" to [samgum/Aegisub](https://github.com/samgum/Aegisub).

## 1. File formats

| Feature | Status | Notes |
|---|---|---|
| ASS read/write | ✅ | `[Script Info]` comments kept verbatim, dialogue whitespace preserved, unknown keys kept, attachments round-trip |
| `[Fonts]` / `[Graphics]` UUEncode | ✅ | Port of `libaegisub/ass/uuencode.cpp` (80-column lines, `+33` alphabet) |
| SSA v4 read/write | ✅ | 18-field styles, decimal BGR colours, SSA alignment numbers ⇄ `\an` |
| SRT / WebVTT | ✅ | HTML markup ⇄ ASS tags, cue splitting on every timing line, anchored timestamp parsing |
| TTML / DFXP, Enhanced LRC, TTXT, MicroDVD, TranStation, Encore, TXT | 🟡 | Readers/writers exist and are tested on sample files; uncommon edge cases of each dialect are not exhaustively covered. MicroDVD `{y:i}` style codes are kept as text. |
| Export charsets | ✅ | UTF-8, UTF-8 BOM, UTF-16LE, GB18030, Big5, Shift_JIS |
| Import charset detection | ✅ | BOM → strict UTF-8 → GB18030 → Big5 → Shift_JIS |

## 2. Editing and timing

| Feature | Status | Notes |
|---|---|---|
| Grid, edit box, undo/redo | ✅ | Snapshot undo with structural sharing; no-op edits do not create undo points |
| Line ops (join ×3, split, recombine, duplicate, swap, delete) | ✅ | `Recombine Lines` follows the text-based upstream algorithm |
| Timing post-processor, paste-over, shift times, make continuous, sort | ✅ | |
| Find / replace (field selector, skip tags) | ✅ | |
| Karaoke mode (split/join syllables, drag boundaries) | ✅ | |
| Audio waveform + spectrogram + keyframes | 🟡 | Decoded with MediaCodec; spectrogram is a coarse overview (fixed sample budget), not Aegisub's full-resolution cache |
| Resolution resampler | ✅ | Scales `\pos \move \org \clip \fs \fscx/y \fsp \bord \shad` and styles |
| Transform framerate | ✅ | Keeps frame numbers like the upstream export filter; converts `\fad \fade \move \t \k` |

## 3. Rendering (preview)

| Feature | Status | Notes |
|---|---|---|
| `\an1..9`, margins, `\pos`, `\move`, `\fad`, `\fade` | ✅ | Mapped onto the displayed video rectangle (letterbox-aware) |
| `\t(...)` animation, `\frz` + `\org`, `\fscx/\fscy` | ✅ | |
| Per-span `\fs \fsp \bord \shad` and colours/alpha | ✅ | |
| `\clip` / `\iclip` (rectangle and polygon) | ✅ | Bezier/spline control points are treated as vertices |
| `\k` / `\ko` / `\kf` | ✅ | `\kf` sweeps by glyph width |
| `\p` drawings | 🟡 | `m l b c n` and quadratic approximation for `s`/`p` |
| Line collision avoidance | 🟡 | Simple per-band pushing; disabled for `\pos`/`\move`/`\org`/`\t` lines |
| `\blur` / `\be` | 🟡 | Approximated with layered fading outline strokes |
| `\frx` / `\fry` | 🟡 | Approximated with `cos` compression |
| `\q0` / `\q3` wrapping styles | 🟡 | Treated like `\q1` (word wrap); `\q2` disables wrapping |
| Embedded fonts | 🟡 | `[Fonts]` are unpacked and used; system fonts are matched by family name only |
| Pixel-identical libass output | ✅ | libass 0.17.4 through JNI (`io.github.peerless2012:ass-kt`, MIT wrapper; ISC libass). *View → Exact preview (libass)*; the Compose approximation remains as fallback and for typesetting handles |

## 4. Visual typesetting tools

Crosshair, `\pos`, `\move`, `\frz`, `\frx/\fry` + `\org`, scale, rectangle clip, vector clip: ✅ all eight modes are available with mouse and touch.

## 4b. MKV / Matroska

| Feature | Status | Notes |
|---|---|---|
| Subtitle track import (`S_TEXT/UTF8`, `S_TEXT/ASS`, `S_TEXT/SSA`, `S_TEXT/WEBVTT`) | ✅ | Pure-Kotlin EBML demuxer; tracks, `BlockDuration`, all lacing modes, `TimestampScale`; tested on an ffmpeg-generated sample |
| Embedded font / image attachments | ✅ | `Attachments > AttachedFile`; fonts are re-embedded as ASS `[Fonts]` and used by the preview |
| Bitmap subtitles (PGS, VobSub, DVB) | ❌ | Reported as unsupported |
| Playing / decoding MKV video | ✅ via Media3 | No subtitle-track selection in the player; use the import dialog |

## 5. Automation

| Script / API | Status | Notes |
|---|---|---|
| User `.lua` scripts (Automation 4) | 🟡 | Runs on LuaJ (Lua 5.2 semantics, pure Java). API: `register_macro`, `dialog.display`, `progress`, `debug.out`, `text_extents` (system font metrics, embedded fonts included), `video_size`, `project_properties`, `parse_karaoke_data`, `clipboard`, `set_undo_point`; `subs` supports `insert/append/delete/deleterange`, negative-index assignment, `script_resolution()`. `include` loads bundled upstream libraries (karaskel, utils, cleantags, unicode). `require "lpeg"` / `"re"` are served by the bundled pure-Lua LuLPeg (LPeg 0.12 semantics), `.moon` scripts by the bundled MoonScript 0.8 compiler. Not supported: `ffi`, `io`/`os` file and process access, `dofile`/`loadfile`. The real upstream `kara-templater.lua` passes the unit test. |
| Built-in Karaoke Templater (Kotlin) | 🟡 | `line / pre-line / syl / char`, `all`, `noblank`, `notext`, `keeptags`, `fx`, `repeat N`, `$vars`, `!math!` reimplemented. `code line/syl/once`, `retime`, `relayer`, `maxloop` are **not** supported here; use the Lua runtime with `kara-templater.lua` for those. Unsupported expressions are left verbatim. |
| Clean Tags, Strip Tags, Edge Blur, Make Fullwidth, Karaoke Auto Lead-In, Select Overlaps | ✅ | |
| `.moon` scripts | ✅ | Bundled MoonScript 0.8.0 (MIT) compiles `.moon` on load; syntax errors carry line/column |

## 6. SGMY tools

Fix Common Errors, Lyric Scroll Generator, Simplified↔Traditional conversion (ICU), text cleanup, paired punctuation check, furigana annotator, stitch timings, style overlap check, LRC/TTML lyric import, overflow / high-CPS highlighting, `0.25×–4×` speed, HDR detection, AI assistant: ✅ ported. OpenCC phrase coverage is smaller than the desktop fork's dictionary; ambiguous one-to-many characters may be mistranslated in the fallback table (🟡).

## 7. Platform

| Capability | Status |
|---|---|
| Phone portrait / landscape, tablet, DeX, foldable postures | ✅ |
| Hardware keyboard hotkeys (customisable), mouse right-click menus, wheel zoom | ✅ |
| Media decoding (Media3) | ✅ hardware decoding; HDR10/HLG flagged, Dolby Vision profile 5 not tone-mapped |
| Avisynth / VapourSynth, DirectShow | ❌ |
| MKV subtitle-track and attachment extraction | ✅ | (import dialog; no in-player track selection) |
| Localization | 🟡 Chinese (default) and English string resources for the grid, video stage, edit box, settings, dialogs, menus and workspace; a few ViewModel status messages remain Chinese-only |


