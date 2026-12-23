# Preserve source file names and line numbers for readable stack traces
-keepattributes SourceFile,LineNumberTable

# Keep Kotlin metadata & coroutines
-keep class kotlin.Metadata { *; }
-dontwarn kotlinx.coroutines.**

# Keep Room database entities and DAOs
-keep class io.github.samgum.aegisub.data.**Entity { *; }

# LuaJ (Automation 4 Lua 解释器) 的 javax.script 绑定在 Android 上不存在，不会用到
-dontwarn javax.script.**

# libass JNI wrapper: external funs are looked up by name
-keep class io.github.peerless2012.ass.** { *; }
