# Roadmap — Aegisub Android

> Author / Maintainer: 伤感咩吖 (`samgum`)

## Current status

`aegisub-android` is an independent Kotlin re-implementation of the desktop Aegisub workflow plus the SGMY tools. It is **not** a complete replica: the preview renderer approximates libass, Lua runs on a pure-Java interpreter with an Auto4-compatible API subset, and there is no Avisynth/VapourSynth. See [docs/COMPARISON.md](docs/COMPARISON.md) for the per-feature status.

What is in place and tested (domain layer, 400+ unit tests):

- ASS / SSA / SRT / WebVTT / TTML / LRC / TTXT / MicroDVD / TranStation / Encore / TXT reading and writing, attachments (UUEncode), charset detection on import.
- Matroska subtitle-track and attachment extraction.
- Line operations, timing post-processor, paste-over, find/replace, sort, resampler, framerate transform, karaoke tools.
- Karaoke Templater subset, the six other bundled Automation macros, and a Lua runtime that runs upstream Auto4 scripts (`kara-templater.lua` is covered by a test).
- SGMY tools.

In the app:

- Adaptive workspace for phones, tablets/DeX and foldables; keyboard + mouse support (hotkeys were re-based on Android key codes in 1.0.1); visual typesetting tools; waveform/spectrogram timing deck; dummy video.
- Compose-based preview renderer with embedded-font support, `\p` drawings, glyph-width `\kf` sweep and collision avoidance (approximate).
- MKV import and a Lua script runner with a generic `aegisub.dialog.display` form.

## Known gaps (in priority order)

1. **libass JNI backend** — optional pixel-exact rendering next to the Compose renderer (NDK build of libass + FreeType/HarfBuzz/FriBidi, font provider for embedded fonts, blend onto the video surface).
2. **Renderer polish** — exact `\blur/\be` (currently a layered approximation), `\q0/\q3` wrapping, real B-splines, font-config style matching.
3. **Lua runtime** — `re` (needs an lpeg port), remaining Auto4 API (`code line/syl/once` helpers, `retime`, `relayer`), `text_extents` with real font metrics, MoonScript.
4. **Full-resolution spectrum cache** and scroll-synced waveform like desktop Aegisub.
5. **Localization** — the last Chinese-only status messages; Japanese / French resources.
6. **Pixel-accurate dummy video** — optional checkerboard/solid canvas is available; a real frame-from-video preview for HDR sources follows the browser/hardware decoder.

## Done

- Milestone 1 — Core domain: formats, attachments, edit ops, automation subset, SGMY suite.
- Milestone 2 — Data, HDR-aware Media3 player, dummy video, waveform/spectrogram extraction.
- Milestone 3 — Adaptive workspace UI, keyboard/mouse, dialogs, bilingual README.
- v1.0.0 — Release build configuration and CI.
- v1.0.1 — Upstream-parity pass (ASS/SSA/SRT/VTT parsing, Karaoke Templater semantics, framerate/resampler, Recombine Lines), renderer fidelity (`\p`, `\kf`, per-span tags, embedded fonts, letterbox-aware mapping), hardware hotkeys fixed, input and data-safety fixes, MKV import, Lua (Automation 4) runtime, Chinese/English string resources, removal of the unrouted legacy screens.

