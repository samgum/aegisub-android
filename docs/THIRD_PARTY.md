# Third-party components / 第三方组件

Aegisub Android bundles or links the following third-party software. The project itself is BSD 3-Clause (see LICENCE).

| Component | Version | Licence | Used for |
| --- | --- | --- | --- |
| [libass](https://github.com/libass/libass) | 0.17.4 | ISC | Exact subtitle preview rendering (native, via `io.github.peerless2012:ass-kt`) |
| [libass-android / ass-kt](https://github.com/peerless2012/libass-android) | 0.5.1 | MIT | JNI + Kotlin wrapper around libass |
| [LuaJ](https://github.com/luaj/luaj) | 3.0.1 | MIT | Embedded Lua interpreter for Automation 4 scripts |
| [LuLPeg](https://github.com/pygy/LuLPeg) | master (2024) | Romantic WTF Public License | Pure-Lua implementation of LPeg and `re` (`lulpeg.lua`, one LuaJ compatibility patch applied) |
| [MoonScript](https://github.com/leafo/moonscript) | 0.8.0 | MIT | MoonScript compiler (`automation/moonscript/**.lua`, compiled Lua sources from the source rock; `parse.lua` patched to use the bundled pure-Lua parser) |
| Aegisub `automation/include` libraries (`karaskel`, `utils`, `cleantags`, `unicode`, …) | upstream | BSD 3-Clause | Bundled include libraries for Lua scripts |
| AndroidX / Jetpack Compose / Media3 / Dagger Hilt | as in Gradle | Apache 2.0 | App framework |

Licence texts: libass (ISC) and the libass-android wrapper (MIT) are available at the linked repositories; LuLPeg's licence text is at the end of `lulpeg.lua`; MoonScript is MIT (Copyright (c) leaf corcoran).
