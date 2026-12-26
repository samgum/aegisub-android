# Feature comparison: desktop Aegisub / SGMY ↔ Aegisub Android

Status legend:

- ✅ **Full Parity / Ported** — behaviour replicates upstream [TypesettingTools/Aegisub](https://github.com/TypesettingTools/Aegisub) and/or [samgum/Aegisub (SGMY)](https://github.com/samgum/Aegisub) and is covered by unit tests where pure logic applies.
- 🔒 **Sandboxed by Design** — runs securely inside the Android app sandbox without raw host filesystem/process/C-ABI access.
- ➖ **Desktop OS Only** — relies on Windows/macOS/Linux native driver frameworks not present on Android.

## 1. File formats

| Feature | Status | Notes |
|---|---|---|
| ASS read/write | ✅ | `[Script Info]` comments kept verbatim, `[Aegisub Project Garbage]` & `[Aegisub Extradata]` (`{=<id>}`) round-trip, custom `[Events]` `Format:` columns, dialogue whitespace & commas preserved |
| `[Fonts]` / `[Graphics]` UUEncode & Attachments Manager | ✅ | Port of `libaegisub/ass/uuencode.cpp` (80-column, `+33` alphabet); multi-file attach, multi-select batch extract & delete |
| SSA v4 read/write | ✅ | 18-field styles, decimal BGR colours, SSA alignment numbers ⇄ `\an`, `ScriptType: v4.00` |
| SRT | ✅ | Stack-based `<font color/face/size>` (CSS colour names, `#RGB`/`#RRGGBB`) + `<b>/<i>/<u>/<s>` ⇄ ASS tags, HTML entities, blank-line-in-cue recovery |
| WebVTT | ✅ | `NOTE`/`STYLE`/`REGION` blocks, `<v Speaker>` → `Actor`, `align:` / `line:` / `position:` cue settings ⇄ `\an` & `\pos` |
| TTML / DFXP | ✅ | `<ttm:title>`, `<ttm:agent>` ↔ `Actor`, Apple Music `<iTunesMetadata>` translations/transliterations, `itunes:songPart`, nested `x-bg` word karaoke, rich TTML export |
| Enhanced LRC | ✅ | `<mm:ss.xx>` word karaoke ⇄ `{\kf}`, empty-timestamp clear-markers, same-timestamp bilingual tracks, `[ti:/ar:/al:/by:]` metadata |
| MicroDVD (`.sub`) | ✅ | `{f1}{f2}` & `[f1][f2]`, `{1}{1}<fps>` header, bidirectional `{Y/y:i,b,u,s}`, `{C/c:$BBGGRR}`, `{S/s:size}`, `{F/f:font}`, `{P:x,y}` ⇄ ASS tags |
| EBU Tech 3264 (`.stl`) | ✅ | Binary 1024-byte GSI + 128-byte TTI reader/writer (ISO 6937-2, ISO 8859, UTF-8, inline styles, row/box alignment) |
| MPEG-4 TTXT, TranStation, Adobe Encore, TXT | ✅ | GPAC `<FontTable>/<TextBox>/<Style>` TTXT; PAL & true NTSC 29.97 SMPTE drop-frame timecodes; actor separator & comment prefix TXT |
| Export charsets & import charset detection | ✅ | Export: UTF-8, UTF-8 BOM, UTF-16LE, GB18030, Big5, Shift_JIS; Import auto-detect: BOM → strict UTF-8 → GB18030 → Big5 → Shift_JIS |

## 2. Editing and timing

| Feature | Status | Notes |
|---|---|---|
| Grid, edit box, undo/redo with action descriptions | ✅ | Snapshot undo with structural sharing, action labels, revision-ordered background autosave & `ON_STOP` flush; CJK IME-safe edit box |
| Line ops (join ×3, split ×3, recombine, duplicate, swap, delete, sort) | ✅ | `Recombine Lines` follows the upstream text-based algorithm |
| Shift Times (time & exact frames + history) | ✅ | `H:MM:SS.cc` or CFR/VFR frame shifting, `All / Selected / Selection onward` (row order), inline `\move/\t/\fad` shifting, persisted Shift History |
| Timing post-processor, snap to scene, shift to current frame, make continuous | ✅ | Full-script style collision check on lead-in/out; half-open frame boundary keyframe snapping |
| Paste Over, Select Lines, Find & Replace | ✅ | 11-field Paste Over with clipboard auto-load; Select Lines with case/comment/regex validation & set ops |
| Interactive Kanji Timer (`KaraokeMatcher`) | ✅ | Full Japanese romaji↔kana/kanji lookahead interpolation + interactive 2-row syllable↔character group linker |
| Tag-preserving Translation Assistant & Styling Assistant | ✅ | Translates per `DialogueBlock.Plain` segment without stripping `{...}` tags or overwriting `Actor`; Play Audio/Video & Auto-Seek |
| High-resolution waveform + streaming FFT spectrogram + keyframes | ✅ | 5 ms/bucket peak + RMS waveform and streaming anti-aliased Hann-FFT spectrogram (~16 ms/col × 96 bins), Auto-Scroll, Auto-Commit, Next-on-Commit, vertical amplitude zoom, and character-cell Karaoke syllable split bar |
| Resolution Resampler (`YCbCr` & `\p` drawings) | ✅ | Aspect-ratio border modes (`Stretch / Add borders / Remove borders / Manual`), scales `\pos \move \org \clip \p \fs \fscx/y \fsp \xbord/ybord \xshad/yshad \blur \be`, `LayoutResX/Y`, `TV.601`↔`TV.709` colour conversion, skips `template`/`code` |
| Transform Framerate & Export Filters | ✅ | CFR & VFR timecode sub-frame interpolation + reverse mode; Karaoke Templater, Clean Tags, Fix Styles, Strip Tags, and Lua export filters |
| Fonts Collector & Spell Checker | ✅ | Used-style (`\r` included) & codepoint analysis, `.zip` font archive packaging, one-click embed into `[Fonts]` |

## 3. Rendering & visual typesetting

| Feature | Status | Notes |
|---|---|---|
| Pixel-identical libass preview | ✅ | libass 0.17.4 via JNI (`arm64-v8a`, `armeabi-v7a`, `x86_64`), unpacked `[Fonts]` & MKV fonts |
| Live visual typesetting directly over `libass` | ✅ | Header-cached sub-millisecond `[Events]` reload keeps `libass` live during all 8 visual tools with a single undo point on release |
| 8 visual tools + cubic Bézier vector `\clip` | ✅ | Crosshair, `\pos`, `\move` (keeps `t1, t2`), `\frz`, `\frx/\fry` + `\org`, `\fscx/\fscy`, rect `\clip/\iclip`, spline vector `\clip/\iclip` (`Drag / +Line / +Bezier / Insert / Delete` + outside shade mask) |
| Secondary Compose renderer (when `libass` toggled off) | ✅ | `\an1..9`, `\pos/\move`, `\fad/\fade`, `\t`, `\k/\ko/\kf` glyph-width sweep, exact uniform cubic B-splines (`s/p/c`), `BlurMaskFilter` Gaussian `\blur/\be`, 3D `Camera` perspective `\frx/\fry`, `\q0/\q3` smart balanced wrapping, `BorderStyle=3` opaque box |

## 4. MKV / Matroska

| Feature | Status | Notes |
|---|---|---|
| Subtitle track import (`S_TEXT/ASS`, `SSA`, `UTF8`, `WEBVTT`) | ✅ | Pure-Kotlin EBML demuxer: `CodecPrivate` ASS headers/styles, `ContentCompression` (`zlib` + header stripping), all lacing modes, `TimestampScale`, unknown-size clusters |
| Embedded font / graphic attachments | ✅ | Extracted into ASS `[Fonts]` / `[Graphics]` and immediately available to `libass` & Font Picker |
| Automatic track & font selector on MKV video open | ✅ | Opening an `.mkv`/`.webm` video auto-prompts to import an embedded subtitle track + fonts (or keep current subtitles); Media3 text track suppressed by default to prevent double rendering |
| Bitmap subtitles (PGS, VobSub, DVB) | ➖ | Reported clearly as bitmap tracks (require OCR outside Aegisub, same as upstream desktop Aegisub) |

## 5. Automation (Automation 4)

| Script / API | Status | Notes |
|---|---|---|
| User `.lua` & `.moon` scripts | ✅ | LuaJ + Lua 5.1 `setfenv`/`getfenv`/`loadstring`/`unpack` compatibility, MoonScript 0.8.0 compiler, pure-Lua LuLPeg (`lpeg`/`re`), `aegisub.re` (`Pattern`), `aegisub.unicode`, `aegisub.clipboard`, bundled upstream `karaskel`, `utils`, `cleantags`, `unicode` |
| Auto4 host & `subs` API | ✅ | `register_macro` (with validation & `(sel, act)` return), `register_filter`, `dialog.display` (string-keyed button maps), `progress`, `debug.out`, `text_extents` (system + embedded `[Fonts]`), `video_size`, VFR `frame_from_ms`/`ms_from_frame`, `keyframes`, `project_properties`, `parse_karaoke_data`, full `subs` metatable (`subs.n`, `subs[0]`, `subs[i]=nil`, multi-index/table `delete`, section-aware vararg `append`, `section`/`raw`/`extra`) |
| Built-in Karaoke Templater | ✅ | Executes the genuine bundled upstream `kara-templater.lua` (`code once/line/syl/furi`, `template line/pre-line/syl/char/furi`, `multi`, `fxgroup`, `retime`, `relayer`, `maxloop`, `!Lua!`) |
| Clean Tags, Strip Tags, Edge Blur, Make Fullwidth, Karaoke Auto Lead-In, Select Overlaps | ✅ | |
| LuaJIT C `ffi` & raw host `io`/`os.execute` | 🔒 | Disabled by the JVM/Android security sandbox |

## 6. SGMY tools (`samgum/Aegisub` parity)

| Tool | Status | Notes |
|---|---|---|
| Fix Common Errors, Lyric Scroll Generator, Text Cleaner, Paired Punctuation, Stitch Timings, Style Overlap, Overflow/CPS badges | ✅ | Includes closing-quote Chinese period handling, bilingual style pairing, motion-tag conflict cleanup, and VFR frame stitching |
| OpenCC-Trie + ICU Simplified ↔ Traditional Chinese Converter | ✅ | 6 variants (`S2T`, `T2S`, `S2TWP`, `TW2SP`, `S2HK`, `HK2S`) with 360+ polysemous phrase & regional idiom Greedy-Trie + Android ICU |
| Japanese Furigana Annotator | ✅ | CJK Ext B–F, sub-compound longest-prefix matching, transparent ruby alignment, `{sgmy-furigana}` compatibility |
| LRC / TTML Lyrics Workbench | ✅ | Timing anomaly scan & bracket repair, untimed translation mapper, bilingual splitter, `a·t + b` linear drift transform, word→line, lyrics cleaner |
| Tag-Protected Batch AI Suite | ✅ | Deterministic `⟦0⟧` `AssTagProtector`, Batch Multi-Line Translate (4 merge modes), Batch Proofreading/Review, Whisper/ASR Audio Timing (`{\kf}` word timing), model list fetch, `thinking` support |
| Real-Time Collaboration | ✅ | RFC 6455 WebSocket room sync (`aegisub-sync://` / `ws://` / `wss://`), roles, line locks, chat, conflict-free 3-way field merge |

## 7. Platform

| Capability | Status |
|---|---|
| Phone portrait / landscape, tablet, Samsung DeX, foldable book & tabletop postures | ✅ |
| Hardware keyboard hotkeys (customisable + conflict unbinding), mouse right-click menus, wheel zoom | ✅ |
| Media3 hardware + fallback decoding, multi-audio track selection, HDR10/HLG flagging | ✅ |
| Full Chinese (`values`) and English (`values-en`) UI string resources | ✅ |
| Windows DirectShow, Avisynth / VapourSynth | ➖ |
