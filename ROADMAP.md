# Roadmap — Aegisub Android

> Author / Maintainer: 伤感咩吖 (`samgum`)

## Current status (`v1.0.2`)

`aegisub-android` is a full-featured native Kotlin + JNI Android replication of desktop [Aegisub](http://www.aegisub.org) and [samgum/Aegisub (SGMY)](https://github.com/samgum/Aegisub). Every core editing, rendering, audio timing, Automation 4, format, and SGMY subsystem has been brought to functional parity with the desktop workstation (see [docs/COMPARISON.md](docs/COMPARISON.md)):

- **12 subtitle formats + Matroska demuxer**: Lossless ASS (`[Script Info]`, `[Aegisub Project Garbage]`, `[V4+ Styles]`, `[Fonts]`/`[Graphics]`, custom `[Events]` `Format:`, `[Aegisub Extradata]`), SSA v4, stack-based SRT & WebVTT (with cue positioning & `<v>` speakers), Apple Music TTML & Enhanced LRC, MicroDVD tag conversion, binary EBU Tech 3264 `.stl`, GPAC TTXT, PAL/NTSC drop-frame Encore & TranStation, TXT, and MKV (`CodecPrivate` + `zlib` decompression + auto-prompt on video open).
- **Live `libass` preview & visual typesetting**: JNI `libass 0.17.4` stays active during all 8 visual typesetting tools (including cubic Bézier spline vector clips) via header-cached sub-millisecond `[Events]` reloads; secondary Compose renderer implements exact cubic B-splines, `BlurMaskFilter` Gaussian `\blur`/`\be`, 3D `Camera` perspective `\frx`/`\fry`, `\q0`/`\q3` smart balanced wrapping, and `BorderStyle=3`.
- **High-resolution audio deck**: Streaming 5 ms/bucket peak + RMS waveform and anti-aliased Hann-FFT spectrogram (~16 ms/column × 96 bins), Auto-Scroll, Auto-Commit, Next-Line-on-Commit, vertical amplitude zoom, and character-cell Karaoke syllable split bar.
- **Complete Automation 4**: Sandboxed LuaJ + Lua 5.1 `setfenv`/`loadstring` compatibility, MoonScript 0.8.0, pure-Lua LPeg (`lpeg`/`re`), `aegisub.re`, `aegisub.unicode`, VFR `frame_from_ms`/`ms_from_frame`, `keyframes`, `register_macro` & `register_filter`, and the genuine upstream `kara-templater.lua` (`code once/line/syl/furi`, `retime`, `relayer`, `maxloop`, `!Lua!`).
- **Desktop & SGMY workstation suite**: Frame/VFR `Shift Times` with history, `KaraokeMatcher` interactive `Kanji Timer`, tag-preserving `Translation Assistant`, `YCbCr` & `\p`-aware `Resolution Resampler`, `Fonts Collector` (`.zip` export & `[Fonts]` embed), 6-variant OpenCC-Trie + ICU Chinese Converter, Furigana sub-compound matcher, 6-tool `LrcTtmlWorkbench`, `AssTagProtector` Batch AI Translation / Proofreading / Whisper Audio Timing, and RFC 6455 WebSocket 3-way-merge Real-Time Collaboration.

## Future enhancements

1. **Additional UI localizations** — Japanese (`values-ja`) and Traditional Chinese (`values-zh-rTW`) UI string packs alongside Simplified Chinese and English.
2. **OCR import helper** — optional on-device OCR import workflow for bitmap subtitle tracks (PGS / VobSub).
3. **Custom shader tone-mapping** — optional GL tone-mapping preview pass for Dolby Vision Profile 5 streams on non-DV displays.

## Completed milestones

- **Milestone 1** — Core domain: formats, attachments, edit ops, initial automation, SGMY CJK tools.
- **Milestone 2** — Room persistence, HDR-aware Media3 player, dummy video, waveform/spectrogram extraction.
- **Milestone 3** — Adaptive workspace UI (phone, tablet/DeX, foldables), hardware keyboard/mouse, bilingual docs.
- **v1.0.0** — Initial public release and GitHub Actions CI.
- **v1.0.1** — Hardware keycode hotkeys, `libass` JNI exact preview, Lua Automation 4 + MoonScript + LuLPeg, MKV import, Font Picker, commit-on-blur inputs.
- **v1.0.2** — Two-pass full-repository bug-fix audit (R8 LuaJ reflection keep rules, CJK IME edit-box stability, `libass` gap/generation & `TextureView` fixes, 24/32-bit PCM audio) + complete desktop Aegisub & SGMY replication (live `libass` visual typesetting + cubic Bézier vector clips, B-spline/Gaussian blur/3D perspective/smart-wrap Compose renderer, 5 ms peak/RMS + streaming Hann-FFT spectrogram & character-cell Karaoke bar, genuine `kara-templater.lua` `code/retime/relayer` & full Auto4 API, lossless `[Aegisub Project Garbage]`/`[Aegisub Extradata]`/EBU-STL/MicroDVD/VTT/MKV-zlib+auto-prompt, interactive `Kanji Timer`, tag-preserving `Translation Assistant`, `YCbCr` resampler, `.zip` Fonts Collector, OpenCC-Trie variants, `LrcTtmlWorkbench`, `AssTagProtector` Batch AI Translate/Review/Whisper, and WebSocket Real-Time Collaboration).
