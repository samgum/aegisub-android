# Roadmap — Aegisub Android

> Author / Maintainer: 伤感咩吖 (`samgum`)

## Current status

`aegisub-android` is an independent Kotlin re-implementation of the desktop Aegisub workflow plus the SGMY tools. It is **not** a complete replica: the preview renderer approximates libass, there is no Lua interpreter and no Avisynth/VapourSynth. See [docs/COMPARISON.md](docs/COMPARISON.md) for the per-feature status.

What is in place and tested (domain layer, ~390 unit tests):

- ASS / SSA / SRT / WebVTT / TTML / LRC / TTXT / MicroDVD / TranStation / Encore / TXT reading and writing, attachments (UUEncode), charset detection on import.
- Line operations, timing post-processor, paste-over, find/replace, sort, resampler, framerate transform, karaoke tools.
- Karaoke Templater subset and the six other bundled Automation macros.
- SGMY tools.

In the app:

- Adaptive workspace for phones, tablets/DeX and foldables; keyboard + mouse support; visual typesetting tools; waveform/spectrogram timing deck; dummy video.
- Compose-based preview renderer with embedded-font support, `\p` drawings, glyph-width `\kf` sweep and collision avoidance (approximate).

## Known gaps (in priority order)

1. **libass JNI backend** — optional pixel-exact rendering next to the Compose renderer (NDK build of libass + FreeType/HarfBuzz/FriBidi, font provider for embedded fonts, blend onto the video surface).
2. **Lua / Automation 4 scripting** — an embedded Lua interpreter with the `aegisub.*` API so user scripts and `code line/syl/once`, `retime`, `relayer` work.
3. **MKV support** — subtitle-track and font-attachment extraction.
4. **Renderer polish** — `\blur/\be`, `\q0/\q3`, real B-splines, font-config style matching.
5. **Localization** — move the remaining hardcoded Chinese UI strings into resources.
6. **Full-resolution spectrum cache** and scroll-synced waveform like desktop Aegisub.

## Done

- Milestone 1 — Core domain: formats, attachments, edit ops, automation subset, SGMY suite.
- Milestone 2 — Data, HDR-aware Media3 player, dummy video, waveform/spectrogram extraction.
- Milestone 3 — Adaptive workspace UI, keyboard/mouse, dialogs, bilingual README.
- v1.0.0 release build configuration and CI.
- Upstream-parity pass: ASS/SSA/SRT/VTT parsing fixes, Karaoke Templater semantics (`keeptags`, `char`, `fx`), framerate/resampler semantics, Recombine Lines, renderer fidelity (`\p`, `\kf`, per-span tags, embedded fonts, letterbox-aware mapping), input and data-safety fixes.
