# Preserve source file names and line numbers for readable stack traces
-keepattributes SourceFile,LineNumberTable

# Keep Kotlin metadata & coroutines
-keep class kotlin.Metadata { *; }
-dontwarn kotlinx.coroutines.**

# Keep Room database entities and DAOs
-keep class io.github.samgum.aegisub.data.**Entity { *; }

# LuaJ (Automation 4 Lua 解释器)：JSR-223 javax.script 在 Android 上不存在；
# Java 1.4 字节码通过 Class.forName + LibFunction.bind (Class.newInstance) 反射加载内部类
-dontwarn javax.script.**
-dontwarn org.apache.bcel.**
-keep class org.luaj.vm2.lib.** { *; }
-keep class * extends org.luaj.vm2.lib.LibFunction { <init>(); }

# libass JNI wrapper: external funs are looked up by name
-keep class io.github.peerless2012.ass.** { *; }
