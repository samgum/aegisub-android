# Changelog

All notable changes to this project are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/) and versions follow the version name in `app/build.gradle.kts`.

## [1.0.1] — 2026-12-23

### Added
- **Lua automation (Automation 4)**: load and run user `.lua` scripts on an embedded Lua interpreter (LuaJ); `aegisub.register_macro` macros are listed in *自动化 → 运行 Lua 自动化脚本*; `aegisub.dialog.display` is rendered as a native form; bundled upstream `include` libraries (karaskel, utils, cleantags, unicode) so scripts such as the real `kara-templater.lua` run unchanged. File, process, `ffi`, `re` and MoonScript access are not available.
- **MKV import**: *文件 → 从 MKV 导入字幕轨与附件* reads text subtitle tracks (`S_TEXT/UTF8`, `S_TEXT/ASS`, `S_TEXT/SSA`, `S_TEXT/WEBVTT`) and embedded fonts/images from Matroska/WebM without decoding media; missing styles are added, fonts are re-embedded as ASS attachments and used by the preview.
- **Embedded fonts in preview**: `[Fonts]` attachments are unpacked and used when rendering subtitles.
- **Preview renderer**: `\p` vector drawings, glyph-width `\kf` sweep, per-span `\fs \fsp \bord \shad`, line collision avoidance, `\q2` (no wrap), `\fn` / `\r<style>` and legacy `\a` parsing, `\blur/\be` approximation, letterbox-aware mapping of the script canvas onto the video rectangle.
- **Import charset detection** (BOM → strict UTF-8 → GB18030 → Big5 → Shift_JIS) so GBK subtitles no longer open as mojibake.
- **Chinese / English string resources** for the grid, video stage, edit box, settings, dialogs, menus and workspace.
- Ctrl+Shift+Z as a redo alias; Ctrl+B/I/U wrap the selected text; Shift+Enter inserts `\N` at the caret.
- Bilingual README with a workflow guide and a full shortcut table, a feature comparison matrix with honest status levels and this changelog.

### Fixed
- **Hardware keyboard hotkeys never matched** (bindings were stored with Compose `Key.keyCode` constants while real events carry Android key codes); rebinding in Settings now stores the same encoding.
- ASS: UUEncoded attachment lines that look like a section header (`[…]`) truncated the attachment; dialogue whitespace was trimmed; raw newlines were written as real line breaks; `[Script Info]` comments were dropped; commas in Style/Actor/Effect broke the 10-column layout; `[Fonts]`/`[Graphics]` order; SSA v4 styles (18 fields, decimal colours, SSA alignment) failed to parse and were written with wrong alignment; `ScriptType` was not rewritten when saving as `.ssa`.
- SRT / WebVTT: trailing cue settings multiplied the end time by 60; cues separated by whitespace-only lines were merged; HTML markup was imported literally; `\N` was exported literally; multi-line cues were split across Dialogue lines.
- Karaoke Templater: `\k` tags sharing a block with other tags were ignored, `keeptags` had no effect, `template char` used line-level timing, `fx` was unsupported, and unsupported `!expressions!` produced garbage numbers.
- Transform Framerate kept the wrong direction (now keeps frame numbers like upstream and converts `\fad \fade \move \t \k`); Resolution Resampler ignored inline `\fs \fscx/y \fsp \bord \shad \org \clip`; Recombine Lines used a wrong time-based algorithm; Join (concatenate) lacked the space; Sort Selected Lines sorted everything without a selection.
- Soft keyboard Enter inserted a raw newline into the subtitle text; Ctrl+I was hijacked by "insert line before" (now Ctrl+Alt+I); Backspace deleted lines from buttons; time and numeric fields were reformatted on every keystroke.
- Deleting the active line jumped to line 1; project deletion had no confirmation; closing media kept the persisted URI; edits made within the autosave debounce window could be lost on exit; concurrent audio extractions overwrote newer results; waveform decoding ignored the real sample rate and the spectrogram covered only the first ~44 s; Media3 errors left a black pane; the dummy video clock drifted at low speeds.
- Karaoke and vector-clip drag handles cancelled their own gesture so `onCommit` never fired; `\p` drawing commands only consumed the first coordinate pair.
- Playback slider re-seeked on every pixel; dummy-video dialog silently reset invalid values; AI "write to line" was offered for grammar analysis; snapshot deletion had no confirmation.

### Changed
- Consecutive text edits on the same line are one undo step (as on desktop Aegisub, which commits the edit box on Enter / focus change).
- Subtitle grid rows cache their derived text / CPS values; overflow detection is debounced.
- Removed ~5 100 lines of unrouted legacy `EditorScreen` / `PreviewScreen` code.
- README, `docs/COMPARISON.md` and `ROADMAP.md` now state parity levels (ported / approximate / missing) instead of claiming a complete replica; GitHub Actions bumped to checkout@v5 / setup-java@v5 / upload-artifact@v5.

### Added (second pass)
- **libass exact preview**: subtitles in the video pane are rendered by libass 0.17.4 through JNI
  (`io.github.peerless2012:ass-kt`), pixel-identical to players; *View → Exact preview (libass)* toggles back to the
  built-in Compose renderer, which keeps powering the visual-typesetting drag handles.
- **`lpeg` / `re`** for Lua scripts via the bundled pure-Lua LuLPeg (one LuaJ compatibility patch), and **MoonScript**:
  `.moon` scripts are compiled on load by the bundled MoonScript 0.8.0 (pure-Lua generated parser).
- `require` inside scripts is now restricted to `package.loaded` / `preload` and the bundled `automation/` resources.
- **Font picker** (system fonts with live previews, embedded `[Fonts]`, or type a name) for `\fn…` and style fonts.
- **Input fields reworked**: commit-on-Done/focus-loss parsing with inline validation (details above).

### Fixed (second review round)
- Edit-area scrolling: the audio deck no longer consumes vertical drags (the audio + edit column scrolls again);
  Enter outside the text box commits & advances instead of activating a focused button; wider Layer/margin fields.
- Audio deck handle drags no longer crash for lines near the media end / zero-length lines; WebVTT is not
  detected as SRT; Big5 / Shift_JIS detection uses strict decoders; start-/end-only shifts never invert lines.
- Lua: `package.searchers/loaders/loadlib` removed (sandbox escape), Lua-compatible `require`, 15 s load watchdog,
  poisoned engines after an unstoppable thread, `sel`/active indices offset by info/style rows fixed,
  `script_name`/`script_description`, `retime`/`relayer`, host fps for frame conversions, `duration` on lines.
- libass preview: frame cache + bitmap recycling, async init, font self-test with automatic fallback, 200 ms
  reload debounce, built-in resolver skipped while active. Font picker: OK is a no-op unless the name changed.
- Sessions flushed synchronously and released on exit; hotkey editor ignores modifier-only keys and unbinds
  conflicts; SAF export names sanitised; imported SRT/VTT/LRC carry default script info/styles; LRC/TTML
  karaoke export strips override blocks; `allowBackup=false`; 32-bit x86 dropped (APK 15 MB).

### Fixed (independent review round)
- **Undo/redo persistence**: undo/redo now mark the project dirty so autosave/flush write them; text coalescing
  only when the previous step is undoable and reset by every other edit (typing after undo kept the original).
- **Lua sandbox & robustness**: no `IoLib`/`LuajavaLib`, `io`/`luajava`/`debug`/file/process access unavailable;
  `dialog.display` returns `(button, results)` per Auto4 and accepts `edit/intedit/floatedit/color…` classes;
  macros run on a dedicated thread with Cancel + 5-minute watchdog; `text_extents` measures with the system
  font engine (embedded fonts included); `style.align`, `include()` caching and `video_size` fixed.
- **MKV import**: commas kept in 9-column (mkvtoolnix) dialogue text, user styles preserved, buffered I/O,
  double-import guard.
- **Renderer**: layout cache keys include `\t` values and the font resolver; `\r` resets rotation/blur/pbo;
  last `\an`/`\a` wins; fully sung `\kf` spans skip the sweep.
- **Workspace**: Meta/Command as Ctrl; stale extraction cancelled when opening a dummy video; nearest-survivor
  selection after deleting non-contiguous lines; waveform cancellation not swallowed; embedded-font cache pruned.
- **Localization**: all remaining ViewModel/status messages, style manager, assistants, typesetting HUD,
  punctuation checker and AI assistant errors in zh/en; untitled export file names are ASCII.
## [1.0.0] — 2026-11-18

- Initial release: adaptive workspace (phone, landscape, tablet/DeX, foldables), ASS/SSA/SRT/WebVTT/TTML/LRC/TTXT/MicroDVD/TranStation/Encore/TXT formats, audio timing deck, visual typesetting tools, Automation macros, SGMY tool suite, export pipeline, snapshots and bookmarks.
