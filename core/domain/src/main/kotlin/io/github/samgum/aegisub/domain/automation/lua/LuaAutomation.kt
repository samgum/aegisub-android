package io.github.samgum.aegisub.domain.automation.lua

import io.github.samgum.aegisub.domain.model.AssColor
import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.Margins
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import org.luaj.vm2.Globals
import org.luaj.vm2.LuaClosure
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaString
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.UpValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.OneArgFunction
import org.luaj.vm2.lib.TwoArgFunction
import org.luaj.vm2.lib.VarArgFunction
import org.luaj.vm2.lib.ZeroArgFunction
import org.luaj.vm2.lib.jse.JsePlatform
import java.util.Locale
import java.util.regex.Pattern

/**
 * Automation 4 / Lua 脚本运行时（基于纯 Java 的 LuaJ 3.0.1，完整兼容桌面 Aegisub Lua 5.1 / Auto4 语义）。
 *
 * @author 伤感咩吖
 */
class LuaAutomation private constructor(
    private val globals: Globals,
    private val scriptName: String,
) {

    /** `register_macro` 注册的宏。 */
    data class Macro(val index: Int, val name: String, val description: String)

    /** `register_filter` 注册的导出滤镜。 */
    data class ExportFilter(val index: Int, val name: String, val description: String, val priority: Int = 0)

    /** 视频尺寸与宽高比信息（对应 `aegisub.video_size()` 的 4 个返回值）。 */
    data class VideoSize(
        val width: Int,
        val height: Int,
        val aspectRatio: Double = if (height > 0) width.toDouble() / height else 0.0,
        val aspectRatioType: Int = 0,
    )

    /** 一次宏或导出滤镜运行的结果。 */
    data class RunResult(
        val script: AssScript,
        val log: List<String>,
        val error: String?,
        val cancelled: Boolean,
        val selectedIds: Set<Long>? = null,
        val activeId: Long? = null,
    )

    /** 宿主需要提供的 UI / 环境能力。 */
    interface Host {
        /** 显示对话框；返回用户按下的按钮序号（0 起），取消返回 null。用户输入通过修改 [LuaDialogControl.value] 回写。 */
        fun displayDialog(controls: List<LuaDialogControl>, buttons: List<String>): Int?

        /** 用户是否在进度框按了取消。 */
        fun isCancelled(): Boolean = false

        /** 进度回调。 */
        fun onProgress(percent: Int, task: String?) {}

        /** 读取剪贴板文本（不可用时返回空串）。 */
        fun getClipboard(): String = ""

        /**
         * 用真实字体引擎测量纯文本（已剥离标签）。返回 `[宽, 高, 下伸, 上伸]`（像素），不可用时返回 null（退回估算）。
         * 与 Auto4 一致：`text_extents` 返回 `width, height, descent, ext_lead`。
         */
        fun measureText(font: String, fontSize: Double, bold: Boolean, italic: Boolean, spacing: Double, text: String): DoubleArray? = null

        /** 视频帧率；用于 `frame_from_ms` / `ms_from_frame`，默认 23.976。 */
        fun fps(): Double = 23.976

        /** 可选视频帧率（返回 null 表示未加载视频，`frame_from_ms` / `ms_from_frame` 返回 `nil`）；默认委托给 [fps]。 */
        fun videoFps(): Double? = fps()

        /** VFR 时间码表（每帧起始毫秒）；非空时 `frame_from_ms` / `ms_from_frame` 按 VFR 精确换算。 */
        fun timecodesMs(): List<Long> = emptyList()

        /** 视频关键帧列表（帧号）。 */
        fun keyframes(): List<Int> = emptyList()

        /** 视频尺寸信息；返回 null 时退回脚本 `PlayResX` / `PlayResY`。 */
        fun videoSize(): VideoSize? = null

        /** 当前字幕文件名。 */
        fun fileName(): String = ""

        /** 解析 `?data` / `?user` / `?temp` / `?script` / `?video` / `?audio` 等虚拟路径前缀。 */
        fun decodePath(path: String): String = decodeVirtualPathDefault(path)

        /** 更新宿主状态栏提示文本。 */
        fun setStatusText(text: String) {}

        /** 当前音频选区起止毫秒 `(startMs, endMs)`。 */
        fun audioSelection(): Pair<Long, Long>? = null

        /** 当前视频帧的时间（毫秒），供 `aegisub.retime` 使用；没有视频时返回 null。 */
        fun currentVideoMs(): Long? = null

        /** 写入剪贴板。 */
        fun setClipboard(text: String) {}
    }

    /** 对话框控件（对应 Auto4 `dialog.display` 的 config 条目）。 */
    data class LuaDialogControl(
        val name: String,
        val kind: String,
        val label: String,
        val text: String?,
        /** 当前值：宿主对话框直接修改该字段以回写用户输入。 */
        var value: Any?,
        val min: Double?,
        val max: Double?,
        val step: Double?,
        val items: List<String>,
        val isInteger: Boolean,
        val x: Int = 0,
        val y: Int = 0,
        val width: Int = 1,
        val height: Int = 1,
        val hint: String = "",
    )

    private data class MacroEntry(
        val macro: Macro,
        val processFn: LuaValue,
        val validateFn: LuaValue?,
        val isActiveFn: LuaValue?,
    )

    private data class FilterEntry(
        val filter: ExportFilter,
        val processFn: LuaValue,
        val configDialogFn: LuaValue?,
    )

    private class SubsProxy(
        val table: LuaTable,
        val lines: ArrayList<LuaTable>,
    )

    private val macros = mutableListOf<MacroEntry>()
    private val registeredFilters = mutableListOf<FilterEntry>()
    private val log = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var host: Host = DefaultHost

    private val patternRewritesBase = globalPatternRewrites.get()

    companion object {
        /** 单个宏的最长运行时间；超过后强制停止脚本线程。 */
        const val MACRO_TIMEOUT_MS = 5 * 60 * 1000L
        /** 脚本顶层代码（注册宏）的最长执行时间。 */
        const val LOAD_TIMEOUT_MS = 15 * 1000L

        val DefaultHost: Host = object : Host {
            override fun displayDialog(controls: List<LuaDialogControl>, buttons: List<String>): Int? = null
        }

        private fun decodeVirtualPathDefault(path: String): String {
            if (!path.startsWith("?")) return path
            val slashIdx = path.indexOfFirst { it == '/' || it == '\\' }
            val tag = (if (slashIdx >= 0) path.substring(0, slashIdx) else path).lowercase(Locale.ROOT)
            val rest = if (slashIdx >= 0) path.substring(slashIdx + 1) else ""
            val base = when (tag) {
                "?temp" -> (System.getProperty("java.io.tmpdir") ?: "").trimEnd('/', '\\')
                "?user", "?data", "?local", "?script", "?video", "?audio", "?dictionary" -> "."
                else -> return path
            }
            return if (rest.isEmpty()) base else "$base/$rest"
        }

        /** 全局模式重写计数（无状态包装器使用，不捕获任何 LuaAutomation 实例）。 */
        private val globalPatternRewrites = java.util.concurrent.atomic.AtomicInteger(0)

        /** 无状态的 Lua 模式包装器：不引用 LuaAutomation 实例，避免被进程级 LuaString.s_metatable 泄漏。 */
        private class PurePatternWrapper(
            private val original: LuaValue,
            private val isFind: Boolean = false,
        ) : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                if (isFind && args.narg() >= 4 && args.arg(4).toboolean()) {
                    return original.invoke(args)
                }
                if (args.narg() >= 2 && args.isstring(1) && args.isstring(2)) {
                    val pattern = args.checkjstring(2)
                    val fixed = escapeStrayClosingBraces(pattern)
                    if (fixed != pattern) {
                        globalPatternRewrites.incrementAndGet()
                        val copy = Array(args.narg()) { i -> args.arg(i + 1) }
                        copy[1] = LuaValue.valueOf(fixed)
                        return original.invoke(LuaValue.varargsOf(copy))
                    }
                }
                return original.invoke(args)
            }
        }

        private fun wrapStringTable(table: LuaValue) {
            if (!table.istable()) return
            for (name in listOf("find", "gmatch", "gfind", "gsub", "match")) {
                val original = table.get(name)
                if (original.isfunction() && original !is PurePatternWrapper) {
                    table.set(name, PurePatternWrapper(original, isFind = name == "find"))
                }
            }
        }

        private fun usePureStringPatterns(globals: Globals) {
            val stringTable = globals.get("string")
            wrapStringTable(stringTable)
            runCatching {
                val meta = LuaString.s_metatable
                val metaIndex = meta.get(LuaValue.INDEX)
                if (metaIndex.istable()) {
                    wrapStringTable(metaIndex)
                } else if (stringTable.istable()) {
                    meta.set(LuaValue.INDEX, stringTable)
                }
            }
        }

        /** 把 Lua 模式中字符类 `[...]` 之外、未被 `%` 转义的 `}` 改写为单元素字符类 `[}]`（`%bxy` 的两个字符原样保留）。 */
        internal fun escapeStrayClosingBraces(pattern: String): String {
            val sb = StringBuilder(pattern.length + 8)
            var inClass = false
            var i = 0
            while (i < pattern.length) {
                val c = pattern[i]
                when {
                    c == '%' && i + 3 < pattern.length && pattern[i + 1] == 'b' -> {
                        sb.append(pattern, i, i + 4); i += 4; continue
                    }
                    c == '%' && i + 1 < pattern.length -> {
                        sb.append(c).append(pattern[i + 1]); i += 2; continue
                    }
                    c == '[' && !inClass -> {
                        inClass = true
                        sb.append(c)
                        if (i + 1 < pattern.length && pattern[i + 1] == '^') { sb.append('^'); i++ }
                        if (i + 1 < pattern.length && pattern[i + 1] == ']') { sb.append(']'); i++ }
                    }
                    c == ']' && inClass -> { inClass = false; sb.append(c) }
                    c == '}' && !inClass -> sb.append("[}]")
                    else -> sb.append(c)
                }
                i++
            }
            return sb.toString()
        }

        /** `aegisub.util`：移植自上游 `automation/include/aegisub/util.moon`。 */
        private val UTIL_LUA = """
            local util = {}
            function util.copy(tbl)
                local c = {}
                for k, v in pairs(tbl) do c[k] = v end
                return c
            end
            function util.deep_copy(tbl)
                local seen = {}
                local function cp(v)
                    if type(v) ~= "table" then return v end
                    if seen[v] then return seen[v] end
                    local r = {}
                    seen[v] = r
                    for k, x in pairs(v) do r[k] = cp(x) end
                    return r
                end
                return cp(tbl)
            end
            local function sformat(...) return string.format(...) end
            function util.ass_color(r, g, b) return sformat("&H%02X%02X%02X&", b, g, r) end
            function util.ass_alpha(a) return sformat("&H%02X&", a) end
            function util.ass_style_color(r, g, b, a) return sformat("&H%02X%02X%02X%02X", a, b, g, r) end
            function util.extract_color(s)
                local a, b, g, r = s:match("&H(%x%x)(%x%x)(%x%x)(%x%x)")
                if a then return tonumber(r, 16), tonumber(g, 16), tonumber(b, 16), tonumber(a, 16) end
                b, g, r = s:match("&H(%x%x)(%x%x)(%x%x)&")
                if b then return tonumber(r, 16), tonumber(g, 16), tonumber(b, 16), 0 end
                a = s:match("&H(%x%x)&")
                if a then return 0, 0, 0, tonumber(a, 16) end
                local rr, gg, bb, aa = s:match("#(%x%x)(%x?%x?)(%x?%x?)(%x?%x?)")
                if rr then return tonumber(rr, 16), tonumber(gg, 16) or 0, tonumber(bb, 16) or 0, tonumber(aa, 16) or 0 end
                return 0, 0, 0, 0
            end
            function util.alpha_from_style(s) local _, _, _, a = util.extract_color(s); return util.ass_alpha(a) end
            function util.color_from_style(s) local r, g, b = util.extract_color(s); return util.ass_color(r or 0, g or 0, b or 0) end
            function util.clamp(v, lo, hi) if v < lo then return lo elseif v > hi then return hi else return v end end
            function util.interpolate(pct, first, last)
                if pct <= 0 then return first elseif pct >= 1 then return last else return pct * (last - first) + first end
            end
            function util.interpolate_color(pct, first, last)
                local r1, g1, b1 = util.extract_color(first)
                local r2, g2, b2 = util.extract_color(last)
                return util.ass_color(util.interpolate(pct, r1, r2), util.interpolate(pct, g1, g2), util.interpolate(pct, b1, b2))
            end
            function util.interpolate_alpha(pct, first, last)
                local _, _, _, a1 = util.extract_color(first)
                local _, _, _, a2 = util.extract_color(last)
                return util.ass_alpha(util.interpolate(pct, a1, a2))
            end
            local function to_rgb(r, g, b) return math.floor(r + 0.5), math.floor(g + 0.5), math.floor(b + 0.5) end
            function util.HSV_to_RGB(H, S, V)
                local r, g, b = 0, 0, 0
                if S == 0 then
                    r = util.clamp(V * 255, 0, 255); g = r; b = r
                else
                    H = math.abs(H) % 360
                    local Hi = math.floor(H / 60)
                    local f = H / 60.0 - Hi
                    local p = V * (1 - S); local q = V * (1 - f * S); local t = V * (1 - (1 - f) * S)
                    if Hi == 0 then r, g, b = V * 255, t * 255, p * 255
                    elseif Hi == 1 then r, g, b = q * 255, V * 255, p * 255
                    elseif Hi == 2 then r, g, b = p * 255, V * 255, t * 255
                    elseif Hi == 3 then r, g, b = p * 255, q * 255, V * 255
                    elseif Hi == 4 then r, g, b = t * 255, p * 255, V * 255
                    else r, g, b = V * 255, p * 255, q * 255 end
                end
                return r, g, b
            end
            function util.HSL_to_RGB(H, S, L)
                H = math.abs(H) % 360; S = util.clamp(S, 0, 1); L = util.clamp(L, 0, 1)
                local r, g, b
                if S == 0 then r, g, b = L, L, L
                else
                    local Q = L < 0.5 and L * (1 + S) or L + S - L * S
                    local P = 2 * L - Q
                    local Hk = H / 360
                    local function comp(T)
                        if T < 1 / 6 then return P + (Q - P) * 6 * T
                        elseif T < 1 / 2 then return Q
                        elseif T < 2 / 3 then return P + (Q - P) * (2 / 3 - T) * 6
                        else return P end
                    end
                    local Tr, Tg, Tb
                    if Hk < 1 / 3 then Tr, Tg, Tb = Hk + 1 / 3, Hk, Hk + 2 / 3
                    elseif Hk > 2 / 3 then Tr, Tg, Tb = Hk - 2 / 3, Hk, Hk - 1 / 3
                    else Tr, Tg, Tb = Hk + 1 / 3, Hk, Hk - 1 / 3 end
                    r, g, b = comp(Tr), comp(Tg), comp(Tb)
                end
                return to_rgb(r * 255), to_rgb(g * 255), to_rgb(b * 255)
            end
            function util.trim(s) return (s:gsub("^%s*(.-)%s*$", "%1")) end
            function util.headtail(s)
                local head, tail = s:match("(.-)%s+(.*)")
                if head then return head, tail end
                return s, ""
            end
            function util.words(s)
                return function()
                    if s == "" then return nil end
                    local head, tail = util.headtail(s)
                    s = tail
                    return head
                end
            end
            return util
        """.trimIndent()

        private fun loadInclude(name: String): String? {
            val base = name.removePrefix("aegisub/").removeSuffix(".lua").removeSuffix(".moon")
            val candidates = listOf("$base.lua", "$base.moon")
            for (c in candidates) {
                val stream = LuaAutomation::class.java.classLoader?.getResourceAsStream("automation/include/$c")
                if (stream != null) return stream.use { it.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF") }
            }
            return null
        }

        private fun loadResource(path: String): String? =
            LuaAutomation::class.java.classLoader?.getResourceAsStream(path)
                ?.use { it.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF") }

        /** 用随包的 MoonScript 编译器把 `.moon` 源码翻译成 Lua；返回 (代码, 块名)。 */
        private fun compileMoon(g: Globals, source: String, scriptName: String): Pair<String, String> {
            val moon = g.load("local ok, ms = pcall(require, 'moonscript'); if not ok then error(ms) end return ms", "=moonscript-loader").call()
            runCatching { moon.get("remove_loader").call() }
            g.get("package").let { pkg ->
                if (pkg.istable()) {
                    pkg.set("searchers", LuaValue.NIL)
                    pkg.set("loaders", LuaTable())
                }
            }
            val result = moon.get("to_lua").invoke(LuaValue.varargsOf(arrayOf(LuaValue.valueOf(source))))
            val code = result.arg(1)
            if (!code.isstring()) throw LuaError("moonscript: $scriptName: " + result.arg(2).luaErrorText())
            return code.checkjstring() to "@${scriptName.removeSuffix(".moon")}.lua"
        }

        private fun LuaValue.luaErrorText(): String = when {
            istable() -> (1..length()).joinToString(": ") { get(it).luaErrorText() }
            else -> tojstring()
        }

        /** 编译并执行脚本的顶层代码，收集注册的宏与导出滤镜。失败时 [Result.error] 为错误信息（不会抛出）。 */
        fun load(source: String, scriptName: String = "macro.lua"): Result {
            val engine = LuaAutomation(sandboxedGlobals(), scriptName)
            return try {
                usePureStringPatterns(engine.globals)
                engine.installAegisubApi(AssScript.default(), LuaTable())
                val stem = scriptName.substringAfterLast('/').substringBeforeLast('.')
                engine.globals.set("script_name", stem)
                engine.globals.set("script_description", "")
                engine.globals.set("lua_automation_version", LuaValue.valueOf(4))
                val (code, chunkName) = if (scriptName.endsWith(".moon", true)) {
                    compileMoon(engine.globals, source, scriptName)
                } else {
                    source to scriptName
                }
                val finished = engine.runWithWatchdog(LOAD_TIMEOUT_MS) { engine.globals.load(code, chunkName).call() }
                if (engine.cancelled) {
                    throw LuaError(
                        if (finished) "script did not finish loading within ${LOAD_TIMEOUT_MS / 1000} s (infinite loop at top level?)"
                        else "cancelled: the script thread could not be stopped",
                    )
                }
                Result(
                    macros = engine.macros.map { it.macro },
                    error = null,
                    engine = engine,
                    log = engine.log.toList(),
                    registeredFilters = engine.registeredFilters.map { it.filter },
                )
            } catch (e: Throwable) {
                Result(emptyList(), e.luaMessage(), null, engine.log.toList(), emptyList())
            }
        }

        private fun findEnvUpvalueIndex(closure: LuaClosure): Int {
            val descs = closure.p?.upvalues
            if (descs != null) {
                for (i in descs.indices) {
                    val name = descs[i]?.name?.tojstring()
                    if (name == "_ENV") return i
                }
            }
            return if (closure.upValues != null && closure.upValues.isNotEmpty()) 0 else -1
        }

        private fun sandboxedGlobals(): Globals = JsePlatform.standardGlobals().also { g ->
            g.set("io", LuaValue.NIL)
            g.set("dofile", LuaValue.NIL)
            g.set("loadfile", LuaValue.NIL)

            // Lua 5.1 兼容：loadstring 编译失败返回 (nil, errMsg) 而不是抛出 LuaError
            g.set("loadstring", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val chunk = args.checkjstring(1)
                    val name = args.optjstring(2, "=(loadstring)")
                    return try {
                        g.load(chunk, name)
                    } catch (e: LuaError) {
                        LuaValue.varargsOf(LuaValue.NIL, LuaValue.valueOf(e.message ?: e.toString()))
                    } catch (t: Throwable) {
                        LuaValue.varargsOf(LuaValue.NIL, LuaValue.valueOf(t.message ?: t.toString()))
                    }
                }
            })

            // Lua 5.1 兼容：setfenv / getfenv（为 LuaClosure 分配独立 UpValue，避免污染全局环境 globals）
            g.set("setfenv", object : TwoArgFunction() {
                override fun call(fnOrLevel: LuaValue, env: LuaValue): LuaValue {
                    val envTable = env.checktable()
                    if (fnOrLevel.isnumber()) {
                        val level = fnOrLevel.checkint()
                        if (level == 0) return g
                        throw LuaError("'setfenv' cannot change environment of given level")
                    }
                    val fn = fnOrLevel.checkfunction()
                    val closure = fn as? LuaClosure
                        ?: throw LuaError("'setfenv' cannot change environment of given object")
                    val idx = findEnvUpvalueIndex(closure)
                    if (idx >= 0 && idx < closure.upValues.size) {
                        closure.upValues[idx] = UpValue(arrayOf<LuaValue>(envTable), 0)
                    }
                    return closure
                }
            })
            g.set("getfenv", object : OneArgFunction() {
                override fun call(fnOrLevel: LuaValue): LuaValue {
                    if (fnOrLevel.isnil() || fnOrLevel.isnumber()) return g
                    val fn = fnOrLevel.checkfunction()
                    val closure = fn as? LuaClosure ?: return g
                    val idx = findEnvUpvalueIndex(closure)
                    return if (idx >= 0 && idx < closure.upValues.size) {
                        closure.upValues[idx]?.value ?: g
                    } else {
                        g
                    }
                }
            })

            // Lua 5.1 标准库别名：unpack / table.getn / math.mod / string.gfind
            val tblLib = g.get("table")
            if (tblLib.istable()) {
                if (g.get("unpack").isnil() && !tblLib.get("unpack").isnil()) {
                    g.set("unpack", tblLib.get("unpack"))
                }
                if (tblLib.get("getn").isnil()) {
                    tblLib.set("getn", object : OneArgFunction() {
                        override fun call(t: LuaValue): LuaValue = t.checktable().len()
                    })
                }
            }
            val mathLib = g.get("math")
            if (mathLib.istable() && mathLib.get("mod").isnil()) {
                mathLib.set("mod", mathLib.get("fmod"))
            }
            val strLib = g.get("string")
            if (strLib.istable() && strLib.get("gfind").isnil()) {
                strLib.set("gfind", strLib.get("gmatch"))
            }

            // 让 ipairs / pairs 尊重元表中的 __ipairs / __pairs（LuaJ 3.0.1 默认 BaseLib.ipairs 忽略 __ipairs）
            val origIpairs = g.get("ipairs")
            if (origIpairs.isfunction()) {
                g.set("ipairs", object : VarArgFunction() {
                    override fun invoke(args: Varargs): Varargs {
                        val t = args.arg(1)
                        val mt = t.getmetatable()
                        if (mt != null && mt.istable()) {
                            val mm = mt.rawget("__ipairs")
                            if (mm.isfunction()) return mm.invoke(t)
                        }
                        return origIpairs.invoke(args)
                    }
                })
            }
            val origPairs = g.get("pairs")
            if (origPairs.isfunction()) {
                g.set("pairs", object : VarArgFunction() {
                    override fun invoke(args: Varargs): Varargs {
                        val t = args.arg(1)
                        val mt = t.getmetatable()
                        if (mt != null && mt.istable()) {
                            val mm = mt.rawget("__pairs")
                            if (mm.isfunction()) return mm.invoke(t)
                        }
                        return origPairs.invoke(args)
                    }
                })
            }

            g.get("os").let { os ->
                if (os.istable()) {
                    for (k in listOf("execute", "remove", "rename", "exit", "getenv", "tmpname")) os.set(k, LuaValue.NIL)
                }
            }
            g.get("package").let { pkg ->
                if (pkg.istable()) {
                    pkg.get("loaded").let { loaded ->
                        if (loaded.istable()) {
                            loaded.set("io", LuaValue.NIL)
                            loaded.set("luajava", LuaValue.NIL)
                        }
                    }
                    pkg.set("loaders", LuaTable())
                    for (k in listOf("searchers", "loadlib", "searchpath")) pkg.set(k, LuaValue.NIL)
                    pkg.set("path", "")
                    pkg.set("cpath", "")
                }
            }
            g.set("luajava", LuaValue.NIL)
            installResourceLoader(g)
        }

        private fun installResourceLoader(g: Globals) {
            val preload = g.get("package").get("preload")
            g.set("require", object : OneArgFunction() {
                override fun call(arg: LuaValue): LuaValue {
                    val name = arg.checkjstring()
                    val loaded = g.get("package").get("loaded")
                    val cached = loaded.get(name)
                    if (cached.isboolean() && !cached.toboolean()) throw LuaError("loop or previous error loading module '$name'")
                    cached.takeIf { !it.isnil() }?.let { return it }
                    if (name == "lpeg" || name == "re") {
                        var lib = loaded.get("lpeg")
                        if (!lib.istable()) {
                            val src = loadResource("automation/include/lulpeg.lua") ?: throw LuaError("lulpeg.lua missing")
                            lib = runCatching { g.load(src, "@lulpeg.lua").call() }.getOrElse { throw LuaError("lulpeg: ${it.luaMessage()}") }
                            loaded.set("lpeg", lib)
                            loaded.set("re", lib.get("re"))
                        }
                        return if (name == "re") lib.get("re") else lib
                    }
                    if (name == "io" || name == "luajava" || name == "ffi" || name == "lfs" || name == "debug") {
                        throw LuaError("module '$name' is not available in the sandbox")
                    }
                    val sentinel = loaded.get(name)
                    if (sentinel.isboolean() && !sentinel.toboolean()) throw LuaError("loop or previous error loading module '$name'")
                    loaded.set(name, LuaValue.FALSE)
                    preload.get(name).takeIf { it.isfunction() }?.let { return finishModule(loaded, name, it.call(LuaValue.valueOf(name))) }
                    val path = name.replace('.', '/') + ".lua"
                    var found: Pair<String, String>? = null
                    for (root in listOf("automation/", "automation/moonscript/", "automation/include/")) {
                        found = loadResource("$root$path")?.let { it to "$root$path" }
                            ?: loadResource("${root}${name.replace('.', '/')}/init.lua")?.let { it to "${root}${name.replace('.', '/')}/init.lua" }
                        if (found != null) break
                    }
                    val (src, loadedName) = found ?: run {
                        loaded.set(name, LuaValue.NIL)
                        throw LuaError("module '$name' is not available in the sandbox")
                    }
                    val value = runCatching { g.load(src, "@$loadedName").call() }
                        .getOrElse { loaded.set(name, LuaValue.NIL); throw LuaError(it.luaMessage()) }
                    return finishModule(loaded, name, value)
                }
            })
        }

        private fun finishModule(loaded: LuaValue, name: String, value: LuaValue): LuaValue {
            val stored = if (value.isnil()) LuaValue.TRUE else value
            loaded.set(name, stored)
            return stored
        }

        private fun Throwable.luaMessage(): String = when (this) {
            is LuaError -> message ?: toString()
            is StackOverflowError -> "stack overflow (infinite recursion?)"
            is OutOfMemoryError -> "out of memory"
            else -> "${javaClass.simpleName}: $message"
        }
    }

    /** [load] 的结果：宏列表、导出滤镜列表，或加载错误。 */
    class Result(
        val macros: List<Macro>,
        val error: String?,
        private val engine: LuaAutomation?,
        val log: List<String>,
        val registeredFilters: List<ExportFilter> = emptyList(),
    ) {
        internal fun enginePatternRewrites(): Int = engine?.let { globalPatternRewrites.get() - it.patternRewritesBase } ?: -1
        val ok: Boolean get() = error == null

        /** 执行指定全局块代码（仅限内部集成钩子使用）。 */
        internal fun evalInternal(code: String, chunkName: String = "=hook") {
            val e = engine ?: return
            e.globals.load(code, chunkName).call()
        }

        fun run(macroIndex: Int, script: AssScript, selectedIds: Set<Long>, activeId: Long?, host: Host): RunResult {
            val e = engine ?: return RunResult(script, log, error ?: "script not loaded", false)
            if (e.poisoned) return RunResult(script, log, "cancelled: the previous run could not be stopped; reload the script", true)
            return e.runMacro(macroIndex, script, selectedIds, activeId, host)
        }

        fun runFilter(
            filterIndex: Int,
            script: AssScript,
            config: Map<String, Any?> = emptyMap(),
            host: Host = DefaultHost,
        ): RunResult {
            val e = engine ?: return RunResult(script, log, error ?: "script not loaded", false)
            if (e.poisoned) return RunResult(script, log, "cancelled: the previous run could not be stopped; reload the script", true)
            return e.executeFilter(filterIndex, script, config, host)
        }

        fun validateMacro(
            macroIndex: Int,
            script: AssScript,
            selectedIds: Set<Long>,
            activeId: Long?,
            host: Host = DefaultHost,
        ): Pair<Boolean, String?> {
            val e = engine ?: return false to (error ?: "script not loaded")
            return e.checkMacroValidation(macroIndex, script, selectedIds, activeId, host)
        }

        fun isMacroActive(
            macroIndex: Int,
            script: AssScript,
            selectedIds: Set<Long>,
            activeId: Long?,
            host: Host = DefaultHost,
        ): Boolean {
            val e = engine ?: return false
            return e.checkMacroActive(macroIndex, script, selectedIds, activeId, host)
        }

        /** 请求停止正在运行的宏。 */
        fun cancel() { engine?.cancelled = true }
    }

    // ------------------------------------------------------------------ 运行

    @Volatile
    private var cancelled = false
    private var currentScript: AssScript = AssScript.default()

    private var currentSubs: LuaTable = LuaTable()
    private var currentSelected: LuaTable = LuaTable()
    private var currentActiveIndex: Int? = null

    private fun logSnapshot(): List<String> = synchronized(log) { log.toList() }

    private fun checkCancelled() {
        if (cancelled || host.isCancelled()) {
            cancelled = false
            throw LuaError("cancelled")
        }
    }

    private fun buildSelectionArgs(script: AssScript, selectedIds: Set<Long>, activeId: Long?): Pair<LuaTable, Int?> {
        val dialogueOffset = script.info.size + script.styles.size
        fun subsIndexOf(id: Long): Int? =
            script.events.indexOfFirst { e -> e.id == id }.takeIf { it >= 0 }?.let { it + dialogueOffset + 1 }

        val selected = LuaTable().also { t ->
            var n = 0
            for (id in selectedIds) {
                subsIndexOf(id)?.let { idx -> t.set(++n, LuaValue.valueOf(idx)) }
            }
        }
        val activeIndex = activeId?.let { subsIndexOf(it) }
        return selected to activeIndex
    }

    private fun checkMacroValidation(
        macroIndex: Int,
        script: AssScript,
        selectedIds: Set<Long>,
        activeId: Long?,
        host: Host,
    ): Pair<Boolean, String?> {
        val entry = macros.firstOrNull { it.macro.index == macroIndex } ?: return false to "no macro"
        val fn = entry.validateFn ?: return true to null
        this.host = host
        currentScript = script
        val proxy = toSubsProxy(script)
        val (selected, activeIndex) = buildSelectionArgs(script, selectedIds, activeId)
        val activeArg = activeIndex?.let { LuaValue.valueOf(it) } ?: LuaValue.NIL
        return runCatching {
            installAegisubApi(script, proxy.table)
            val res = fn.invoke(LuaValue.varargsOf(proxy.table, selected, activeArg))
            res.arg(1).toboolean() to res.arg(2).optjstring(null)
        }.getOrElse { false to it.luaMessage() }
    }

    private fun checkMacroActive(
        macroIndex: Int,
        script: AssScript,
        selectedIds: Set<Long>,
        activeId: Long?,
        host: Host,
    ): Boolean {
        val entry = macros.firstOrNull { it.macro.index == macroIndex } ?: return false
        val fn = entry.isActiveFn ?: return false
        this.host = host
        currentScript = script
        val proxy = toSubsProxy(script)
        val (selected, activeIndex) = buildSelectionArgs(script, selectedIds, activeId)
        val activeArg = activeIndex?.let { LuaValue.valueOf(it) } ?: LuaValue.NIL
        return runCatching {
            installAegisubApi(script, proxy.table)
            fn.invoke(LuaValue.varargsOf(proxy.table, selected, activeArg)).arg(1).toboolean()
        }.getOrDefault(false)
    }

    private fun runMacro(macroIndex: Int, script: AssScript, selectedIds: Set<Long>, activeId: Long?, host: Host): RunResult {
        this.host = host
        cancelled = false
        currentScript = script
        val entry = macros.firstOrNull { it.macro.index == macroIndex }
            ?: return RunResult(script, log.toList(), "no macro #${macroIndex + 1} registered", false)
        log.clear()
        val proxy = toSubsProxy(script)
        val subs = proxy.table
        val (selected, activeIndex) = buildSelectionArgs(script, selectedIds, activeId)
        // 对齐桌面 auto4_lua.cpp:876：第 3 个参数 act 为 1-based 行下标（无活动行时为 nil）
        val activeArg: LuaValue = activeIndex?.let { LuaValue.valueOf(it) } ?: LuaValue.NIL

        val outcome = arrayOfNulls<RunResult>(1)
        val stopped = runWithWatchdog(MACRO_TIMEOUT_MS) {
            try {
                installAegisubApi(script, subs)
                currentSubs = subs
                currentSelected = selected
                currentActiveIndex = activeIndex
                val ret = entry.processFn.invoke(LuaValue.varargsOf(subs, selected, activeArg))
                val (newScript, subsIdxToEventId) = fromSubsWithIndexMap(proxy.lines, script)
                val returnedSel: Set<Long>? = ret.arg(1).takeIf { it.istable() }?.let { selVal ->
                    val selTbl = selVal as LuaTable
                    val out = LinkedHashSet<Long>()
                    val len = selTbl.length()
                    if (len > 0) {
                        for (i in 1..len) {
                            val idx = selTbl.get(i).optint(-1)
                            subsIdxToEventId[idx]?.let { out += it }
                        }
                    } else {
                        for (k in selTbl.keys()) {
                            val idx = selTbl.get(k).optint(-1)
                            subsIdxToEventId[idx]?.let { out += it }
                        }
                    }
                    out
                }
                val returnedAct: Long? = when {
                    ret.arg(2).isnumber() -> subsIdxToEventId[ret.arg(2).toint()]
                    else -> null
                }
                outcome[0] = RunResult(
                    script = newScript,
                    log = logSnapshot(),
                    error = null,
                    cancelled = false,
                    selectedIds = returnedSel,
                    activeId = returnedAct,
                )
            } catch (e: Throwable) {
                val reason = if (cancelled || host.isCancelled() || e.message?.endsWith("cancelled") == true && e is LuaError && e.message == "cancelled") {
                    "cancelled"
                } else {
                    e.luaMessage()
                }
                val isCancel = reason == "cancelled" || reason.endsWith(": cancelled")
                outcome[0] = RunResult(script, logSnapshot(), reason, isCancel)
            }
        }
        return outcome[0] ?: RunResult(
            script,
            logSnapshot(),
            if (stopped) "script did not stop within ${MACRO_TIMEOUT_MS / 1000} s and could not be interrupted"
            else "cancelled: the script thread could not be stopped; the engine was discarded",
            cancelled,
        )
    }

    private fun executeFilter(
        filterIndex: Int,
        script: AssScript,
        config: Map<String, Any?>,
        host: Host,
    ): RunResult {
        this.host = host
        cancelled = false
        currentScript = script
        val entry = registeredFilters.firstOrNull { it.filter.index == filterIndex }
            ?: return RunResult(script, log.toList(), "no filter #${filterIndex + 1} registered", false)
        log.clear()
        val proxy = toSubsProxy(script)
        val subs = proxy.table
        val cfgTable = LuaTable().also { t ->
            for ((k, v) in config) t.setv(k, v)
        }
        val outcome = arrayOfNulls<RunResult>(1)
        val stopped = runWithWatchdog(MACRO_TIMEOUT_MS) {
            try {
                installAegisubApi(script, subs)
                currentSubs = subs
                currentSelected = LuaTable()
                currentActiveIndex = null
                entry.processFn.invoke(LuaValue.varargsOf(subs, cfgTable))
                val (newScript, _) = fromSubsWithIndexMap(proxy.lines, script)
                outcome[0] = RunResult(newScript, logSnapshot(), null, false)
            } catch (e: Throwable) {
                val reason = if (cancelled || host.isCancelled()) "cancelled" else e.luaMessage()
                val isCancel = reason == "cancelled" || reason.endsWith(": cancelled")
                outcome[0] = RunResult(script, logSnapshot(), reason, isCancel)
            }
        }
        return outcome[0] ?: RunResult(
            script,
            logSnapshot(),
            if (stopped) "filter did not stop within ${MACRO_TIMEOUT_MS / 1000} s"
            else "cancelled: the filter thread could not be stopped",
            cancelled,
        )
    }

    @Volatile
    private var poisoned = false

    private fun runWithWatchdog(timeoutMs: Long, body: () -> Unit): Boolean {
        if (poisoned) { body(); return true }
        val failure = arrayOfNulls<Throwable>(1)
        val worker = Thread({ try { body() } catch (t: Throwable) { failure[0] = t } }, "aegisub-lua")
        worker.isDaemon = true
        worker.start()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (worker.isAlive) {
            worker.join(50)
            if (worker.isAlive && (cancelled || host.isCancelled() || System.currentTimeMillis() > deadline)) {
                cancelled = true
                @Suppress("DEPRECATION")
                runCatching { worker.stop() }
                worker.join(3_000)
                if (worker.isAlive) poisoned = true
                return !worker.isAlive
            }
        }
        failure[0]?.takeUnless { it is ThreadDeath }?.let { throw it }
        return true
    }

    // ------------------------------------------------------------------ aegisub API

    private fun frameFromMsInternal(ms: Double): LuaValue {
        val tcs = host.timecodesMs()
        if (tcs.size >= 2) {
            val target = ms.toLong()
            if (target <= tcs.first()) return LuaValue.valueOf(0)
            if (target >= tcs.last()) {
                val span = (tcs.last() - tcs.first()).coerceAtLeast(1L).toDouble()
                val avgStep = span / (tcs.size - 1)
                val extra = ((ms - tcs.last()) / avgStep).toInt()
                return LuaValue.valueOf(tcs.lastIndex + extra)
            }
            var lo = 0
            var hi = tcs.lastIndex
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (tcs[mid] <= target) lo = mid else hi = mid - 1
            }
            return LuaValue.valueOf(lo)
        }
        val vfps = host.videoFps()
        if (vfps == null || vfps <= 0.0) return LuaValue.NIL
        return LuaValue.valueOf((ms * vfps / 1000.0).toInt())
    }

    private fun msFromFrameInternal(frame: Double): LuaValue {
        val tcs = host.timecodesMs()
        if (tcs.size >= 2) {
            val idx = frame.toInt()
            if (idx <= 0) return LuaValue.valueOf(tcs.first().toInt())
            if (idx < tcs.size) return LuaValue.valueOf(tcs[idx].toInt())
            val span = (tcs.last() - tcs.first()).coerceAtLeast(1L).toDouble()
            val avgStep = span / (tcs.size - 1)
            val extrapolated = (tcs.last() + (idx - tcs.lastIndex) * avgStep).toInt()
            return LuaValue.valueOf(extrapolated)
        }
        val vfps = host.videoFps()
        if (vfps == null || vfps <= 0.0) return LuaValue.NIL
        return LuaValue.valueOf((frame * 1000.0 / vfps).toInt())
    }

    private fun installAegisubApi(script: AssScript, subs: LuaTable) {
        val ag = LuaTable()
        ag.set("lua_automation_version", LuaValue.valueOf(4))
        val versionTable = LuaTable().also {
            it.setv("major", 3)
            it.setv("minor", 2)
            it.setv("micro", 2)
            it.setv("build_credit", "Aegisub Android")
        }
        ag.set("version", versionTable)

        ag.set("register_macro", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val name = args.checkjstring(1)
                val desc = if (args.narg() >= 3) args.optjstring(2, "") else ""
                val fn = if (args.narg() >= 3) args.checkfunction(3) else args.checkfunction(2)
                val validateFn = if (args.narg() >= 4 && args.isfunction(4)) args.arg(4) else null
                val isActiveFn = if (args.narg() >= 5 && args.isfunction(5)) args.arg(5) else null
                macros += MacroEntry(Macro(macros.size, name, desc), fn, validateFn, isActiveFn)
                return LuaValue.TRUE
            }
        })
        ag.set("register_filter", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val name = args.checkjstring(1)
                val desc = args.optjstring(2, "")
                val priority = args.optint(3, 0)
                val fn = args.checkfunction(4)
                val cfgFn = if (args.narg() >= 5 && args.isfunction(5)) args.arg(5) else null
                registeredFilters += FilterEntry(
                    ExportFilter(registeredFilters.size, name, desc, priority),
                    fn,
                    cfgFn,
                )
                return LuaValue.TRUE
            }
        })
        ag.set("set_undo_point", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.TRUE
        })
        ag.set("set_status_text", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                host.setStatusText(arg.optjstring(""))
                return LuaValue.NIL
            }
        })
        ag.set("cancel", object : ZeroArgFunction() {
            override fun call(): LuaValue {
                cancelled = true
                throw LuaError("cancelled")
            }
        })
        ag.set("gettext", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf(arg.optjstring(""))
        })
        ag.set("decode_path", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf(host.decodePath(arg.checkjstring()))
        })
        ag.set("file_name", object : ZeroArgFunction() {
            override fun call(): LuaValue = LuaValue.valueOf(host.fileName())
        })
        ag.set("keyframes", object : ZeroArgFunction() {
            override fun call(): LuaValue = LuaTable().also { t ->
                host.keyframes().forEachIndexed { i, frame -> t.rawset(i + 1, LuaValue.valueOf(frame)) }
            }
        })
        ag.set("get_audio_selection", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val (s, e) = host.audioSelection() ?: (0L to 0L)
                return LuaValue.varargsOf(LuaValue.valueOf(s.toDouble()), LuaValue.valueOf(e.toDouble()))
            }
        })
        ag.set("getversion", object : ZeroArgFunction() {
            override fun call(): LuaValue = versionTable
        })

        val progress = LuaTable()
        progress.set("set", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                checkCancelled()
                host.onProgress(arg.toint(), null)
                return LuaValue.NIL
            }
        })
        progress.set("task", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                checkCancelled()
                host.onProgress(-1, arg.optjstring(""))
                return LuaValue.NIL
            }
        })
        progress.set("title", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.NIL
        })
        progress.set("is_cancelled", object : ZeroArgFunction() {
            override fun call(): LuaValue = if (cancelled || host.isCancelled()) LuaValue.TRUE else LuaValue.FALSE
        })
        ag.set("progress", progress)

        val debug = LuaTable()
        debug.set("out", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                checkCancelled()
                val (level, rest) = if (args.isnumber(1)) args.toint(1) to args.subargs(2) else 3 to args
                if (level > 5) return LuaValue.NIL
                val msg = formatLua(rest)
                log += msg
                return LuaValue.NIL
            }
        })
        ag.set("debug", debug)

        ag.set("video_size", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val vs = host.videoSize()
                if (vs != null) {
                    return LuaValue.varargsOf(
                        arrayOf(
                            LuaValue.valueOf(vs.width),
                            LuaValue.valueOf(vs.height),
                            LuaValue.valueOf(vs.aspectRatio),
                            LuaValue.valueOf(vs.aspectRatioType),
                        ),
                    )
                }
                val w = currentScript.getScriptInfo("PlayResX")?.toIntOrNull() ?: 384
                val h = currentScript.getScriptInfo("PlayResY")?.toIntOrNull() ?: 288
                val ar = if (h > 0) w.toDouble() / h else 0.0
                return LuaValue.varargsOf(
                    arrayOf(
                        LuaValue.valueOf(w),
                        LuaValue.valueOf(h),
                        LuaValue.valueOf(ar),
                        LuaValue.valueOf(0),
                    ),
                )
            }
        })
        ag.set("project_properties", object : ZeroArgFunction() {
            override fun call(): LuaValue = LuaTable().also { t ->
                t.setv("res_x", currentScript.getScriptInfo("PlayResX")?.toIntOrNull() ?: 384)
                t.setv("res_y", currentScript.getScriptInfo("PlayResY")?.toIntOrNull() ?: 288)
                t.setv("automation_scripts", "")
                t.setv("export_filters", "")
                t.setv("export_encoding", "UTF-8")
                t.setv("style_storage", "Default")
                t.setv("audio_file", "")
                t.setv("video_file", "")
                t.setv("timecodes_file", "")
                t.setv("keyframes_file", "")
                t.setv("style_directory", "")
                t.setv("video_zoom", 1.0)
                t.setv("ar_value", 0.0)
                t.setv("ar_mode", 0)
                t.setv("active_row", 0)
                t.setv("scroll_position", 0)
                t.setv("video_position", 0)
                for ((k, v) in currentScript.properties) {
                    val keyNorm = k.trim().lowercase(Locale.ROOT).replace(' ', '_')
                    val intVal = v.toIntOrNull()
                    val dblVal = v.toDoubleOrNull()
                    when {
                        keyNorm in setOf("ar_mode", "active_row", "scroll_position", "video_position") && intVal != null ->
                            t.setv(keyNorm, intVal)
                        keyNorm in setOf("video_zoom", "ar_value") && dblVal != null ->
                            t.setv(keyNorm, dblVal)
                        else -> {
                            t.setv(keyNorm, v)
                            if (keyNorm != k) t.setv(k, v)
                        }
                    }
                }
            }
        })
        ag.set("frame_from_ms", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = frameFromMsInternal(arg.todouble())
        })
        ag.set("ms_from_frame", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = msFromFrameInternal(arg.todouble())
        })

        val eachSelected = { action: (LuaTable) -> Unit ->
            val indices = currentSelected
            if (indices.length() == 0) {
                currentActiveIndex?.let { currentSubs.get(it) }?.takeIf { it.istable() }?.let { action(it as LuaTable) }
            } else {
                for (i in 1..indices.length()) {
                    currentSubs.get(indices.get(i).toint()).takeIf { it.istable() }?.let { action(it as LuaTable) }
                }
            }
        }
        ag.set("relayer", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val layer = arg.toint()
                eachSelected { it.set("layer", layer) }
                return LuaValue.NIL
            }
        })
        ag.set("retime", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val mode = args.checkjstring(1)
                val adjustStart = args.arg(2).optint(0)
                val adjustEnd = args.arg(3).optint(0)
                val current = host.currentVideoMs()
                eachSelected { l ->
                    val start = l.get("start_time").tolong()
                    val end = l.get("end_time").tolong()
                    val ns: Long = when (mode) {
                        "s2c" -> current ?: throw LuaError("retime: no video position available")
                        "s", "s2s", "shift" -> start + adjustStart
                        "abs", "set" -> adjustStart.toLong()
                        "presyl" -> start + adjustStart
                        "postsyl" -> end + adjustStart
                        else -> start
                    }
                    val ne: Long = when (mode) {
                        "c2e" -> current ?: throw LuaError("retime: no video position available")
                        "e", "e2e", "shift" -> end + (if (args.narg() >= 3) adjustEnd else adjustStart)
                        "abs", "set" -> (if (args.narg() >= 3) adjustEnd else adjustStart).toLong()
                        "presyl" -> start + adjustEnd
                        "postsyl" -> end + adjustEnd
                        else -> end
                    }
                    if (mode !in setOf("s2c", "c2e", "s", "e", "s2s", "e2e", "shift", "abs", "set", "presyl", "postsyl", "line", "start2syl", "syl2end", "syl", "sylpct")) {
                        throw LuaError("retime: unknown mode '$mode'")
                    }
                    val newStartMs: Long = ns.coerceAtLeast(0L)
                    val newEndMs: Long = ne.coerceAtLeast(newStartMs)
                    l.setv("start_time", newStartMs)
                    l.setv("end_time", newEndMs)
                    l.setv("duration", newEndMs - newStartMs)
                }
                return LuaValue.NIL
            }
        })

        val clipboardModule = createClipboardModule()
        ag.set("clipboard", clipboardModule)

        ag.set("text_extents", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                checkCancelled()
                val style = args.checktable(1)
                val text = args.checkstring(2)
                val fontSize = style.get("fontsize").optdouble(40.0)
                val scaleX = style.get("scale_x").optdouble(100.0) / 100.0
                val scaleY = style.get("scale_y").optdouble(100.0) / 100.0
                val spacing = style.get("spacing").optdouble(0.0)
                val plain = text.optjstring("")
                    .replace(Regex("""\{[^}]*\}"""), "")
                    .replace("\\N", " ")
                    .replace("\\n", " ")
                    .replace("\\h", " ")
                host.measureText(
                    style.get("fontname").optjstring(""),
                    fontSize,
                    style.get("bold").toboolean(),
                    style.get("italic").toboolean(),
                    spacing,
                    plain,
                )?.let { m ->
                    return LuaValue.varargsOf(
                        arrayOf(
                            LuaValue.valueOf(m[0]),
                            LuaValue.valueOf(m[1]),
                            LuaValue.valueOf(m[2]),
                            LuaValue.valueOf(m[3]),
                        ),
                    )
                }
                var width = 0.0
                var charCount = 0
                for (ch in plain) {
                    width += when {
                        ch.isWhitespace() -> 0.3
                        ch.code < 0x2000 -> if (ch.isUpperCase()) 0.62 else 0.52
                        ch.code < 0x2E80 -> 0.6
                        else -> 1.0
                    } * fontSize * scaleX
                    charCount++
                }
                if (charCount > 0 && spacing != 0.0) {
                    width += charCount * spacing * scaleX
                }
                val height = fontSize * scaleY
                return LuaValue.varargsOf(
                    arrayOf(
                        LuaValue.valueOf(width.toInt()),
                        LuaValue.valueOf(height.toInt()),
                        LuaValue.valueOf((height * 0.2).toInt()),
                        LuaValue.valueOf((height * 0.1).toInt()),
                    ),
                )
            }
        })

        val utilModule = try { globals.load(UTIL_LUA, "@aegisub/util.lua").call() } catch (_: LuaError) { LuaTable() }
        ag.set("util", utilModule)

        val unicodeModule = createUnicodeModule()
        ag.set("unicode", unicodeModule)

        val reModule = createReModule()
        ag.set("re", reModule)

        val pkg = globals.get("package")
        if (pkg.istable()) {
            val loaded = pkg.get("loaded")
            val preload = pkg.get("preload")
            if (loaded.istable()) {
                loaded.set("aegisub.util", utilModule)
                loaded.set("aegisub.unicode", unicodeModule)
            }
            if (preload.istable()) {
                preload.set("aegisub.util", object : OneArgFunction() { override fun call(arg: LuaValue): LuaValue = utilModule })
                preload.set("aegisub.unicode", object : OneArgFunction() { override fun call(arg: LuaValue): LuaValue = unicodeModule })
                preload.set("aegisub.re", object : OneArgFunction() { override fun call(arg: LuaValue): LuaValue = reModule })
                preload.set("aegisub.clipboard", object : OneArgFunction() { override fun call(arg: LuaValue): LuaValue = clipboardModule })
            }
        }

        // aegisub.parse_karaoke_data(line)：对齐桌面 auto4_lua_assfile.cpp + ass_karaoke.cpp
        // - 跳过 {*...} 注释块中的伪 \k 标签
        // - 用 findAll 拆分同一个 {...} 块内的多个 \k/\kf/\ko/\K 标签
        // - kara[0] 恒为空占位音节（2.1.x 兼容），所有真实音节（或无 \k 行的整行文本）从 kara[1] 开始
        ag.set("parse_karaoke_data", object : OneArgFunction() {
            private val blockRe = Regex("""\{[^}]*\}""")
            private val kTagRe = Regex("""\\([kK][fo]?)\s*(-?\d+(?:\.\d+)?)""")

            override fun call(line: LuaValue): LuaValue {
                checkCancelled()
                val lt = line.checktable()
                val text = lt.get("text").checkjstring()
                val kara = LuaTable()
                kara.rawset(0, makeSyllable(0L, 0L, "", "", ""))

                var sylIdx = 0
                var curStartMs = 0L
                var curDurMs = 0L
                var curTag = "k"
                var hasSeenKTag = false
                val curText = StringBuilder()
                val curStripped = StringBuilder()

                fun pushCurrent() {
                    sylIdx++
                    kara.rawset(
                        sylIdx,
                        makeSyllable(curStartMs, curDurMs, curTag, curText.toString(), curStripped.toString()),
                    )
                    curStartMs += curDurMs
                    curDurMs = 0L
                    curText.setLength(0)
                    curStripped.setLength(0)
                }

                var pos = 0
                while (pos < text.length) {
                    val m = blockRe.find(text, pos)
                    val blockStart = m?.range?.first ?: text.length
                    val plain = text.substring(pos, blockStart)
                    if (plain.isNotEmpty()) {
                        curText.append(plain)
                        curStripped.append(plain)
                    }
                    if (m == null) break
                    val block = m.value
                    // {*...} 是 ASS 注释块，不是覆盖标签块，绝不能当成 \k 切分
                    if (block.startsWith("{*")) {
                        curText.append(block)
                    } else {
                        val inner = block.substring(1, block.length - 1)
                        val kMatches = kTagRe.findAll(inner).toList()
                        if (kMatches.isEmpty()) {
                            curText.append(block)
                        } else {
                            for (mi in kMatches.indices) {
                                val km = kMatches[mi]
                                if (hasSeenKTag || curDurMs > 0L || curStripped.isNotEmpty()) {
                                    pushCurrent()
                                }
                                hasSeenKTag = true
                                val rawTag = km.groupValues[1]
                                curTag = if (rawTag == "K") "kf" else rawTag
                                val cs = km.groupValues[2].toDoubleOrNull() ?: 0.0
                                curDurMs = (cs * 10.0).toLong().coerceAtLeast(0L)
                                val segStart = if (mi == 0) 0 else km.range.first
                                val segEnd = kMatches.getOrNull(mi + 1)?.range?.first ?: inner.length
                                val segBody = inner.substring(segStart, segEnd)
                                curText.append('{').append(segBody).append('}')
                            }
                        }
                    }
                    pos = m.range.last + 1
                }
                pushCurrent()
                return kara
            }

            private fun makeSyllable(
                startMs: Long,
                durMs: Long,
                tag: String,
                rawText: String,
                stripped: String,
            ): LuaTable = LuaTable().also {
                it.setv("start_time", startMs)
                it.setv("end_time", startMs + durMs)
                it.setv("duration", durMs)
                it.setv("tag", tag)
                it.setv("text", rawText)
                it.setv("text_stripped", stripped)
            }
        })

        // dialog.display(config, buttons?, button_ids?)
        ag.set("dialog", LuaTable().also { dlg ->
            dlg.set("display", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    checkCancelled()
                    val config = args.checktable(1)
                    val buttonTable = args.arg(2).let { if (it.istable()) it as LuaTable else null }
                    val buttons = if (buttonTable != null && buttonTable.length() > 0) {
                        (1..buttonTable.length()).map { buttonTable.get(it).checkjstring() }
                    } else {
                        listOf("OK", "Cancel")
                    }.let { list ->
                        // 未显式传 buttons 时，默认单按钮 "OK" 保持与旧行为兼容（除非 button_ids 指定了多个）
                        if (buttonTable == null && !args.arg(3).istable()) listOf("OK") else list
                    }
                    val idsTable = args.arg(3).let { if (it.istable()) it as LuaTable else null }
                    val controls = (1..config.length()).map { i -> toControl(config.get(i).checktable()) }
                    val pressed = host.displayDialog(controls, buttons)
                        ?: return LuaValue.varargsOf(LuaValue.FALSE, LuaTable())

                    val results = LuaTable()
                    for (i in 1..config.length()) {
                        val c = controls[i - 1]
                        val lv = c.toLuaValue()
                        val cfgEntry = config.get(i)
                        if (cfgEntry.istable()) {
                            cfgEntry.set("value", lv)
                            if (c.kind == "text" || c.kind == "textbox") {
                                if (!cfgEntry.get("text").isnil()) cfgEntry.set("text", lv)
                            }
                        }
                        if (c.kind != "label" && c.name.isNotEmpty()) {
                            results.set(c.name, lv)
                        }
                    }

                    val pressedLabel = buttons[pressed.coerceIn(buttons.indices)]
                    val cancelIds = setOf("cancel", "close", "no")
                    val buttonReturn: LuaValue = when {
                        idsTable == null -> LuaValue.valueOf(pressedLabel)
                        idsTable.length() > 0 -> {
                            // 数组风格 button_ids = { "ok", "cancel" }
                            val idStr = idsTable.get(pressed + 1).optjstring(null)
                            when {
                                idStr == null -> LuaValue.valueOf(pressedLabel)
                                idStr.lowercase(Locale.ROOT) in cancelIds -> LuaValue.FALSE
                                else -> LuaValue.valueOf(idStr)
                            }
                        }
                        else -> {
                            // 桌面 Auto4 字典风格 button_ids = { ok = "Apply", cancel = "Cancel" }
                            var matchedStdKey: String? = null
                            for (k in idsTable.keys()) {
                                val v = idsTable.get(k)
                                if (k.isstring() && v.isstring() && v.tojstring() == pressedLabel) {
                                    matchedStdKey = k.tojstring().lowercase(Locale.ROOT)
                                    break
                                }
                            }
                            if (matchedStdKey != null && matchedStdKey in cancelIds) {
                                LuaValue.FALSE
                            } else {
                                LuaValue.valueOf(pressedLabel)
                            }
                        }
                    }
                    return LuaValue.varargsOf(buttonReturn, results)
                }
            })
        })

        globals.set("aegisub", ag)
        val tbl = globals.get("table")
        if (tbl.istable()) {
            tbl.set("copy", utilModule.get("copy"))
            tbl.set("copy_deep", utilModule.get("deep_copy"))
        }

        globals.set("include", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val name = arg.checkjstring()
                val key = "automation_include:$name"
                val loaded = globals.get("package").get("loaded")
                if (loaded.get("$key:loaded").toboolean()) return loaded.get(key)
                val base = name.removePrefix("aegisub/").removeSuffix(".lua").removeSuffix(".moon")
                if (base == "clipboard") {
                    loaded.set(key, clipboardModule)
                    loaded.set("$key:loaded", LuaValue.TRUE)
                    return clipboardModule
                }
                val src = loadInclude(name) ?: throw LuaError("include: module '$name' is not available")
                val chunk = globals.load(src, "@$name")
                val result = chunk.call()
                loaded.set(key, result)
                loaded.set("$key:loaded", LuaValue.TRUE)
                return result
            }
        })
    }

    private fun createClipboardModule(): LuaTable = LuaTable().also { t ->
        t.set("get", object : ZeroArgFunction() {
            override fun call(): LuaValue = LuaValue.valueOf(host.getClipboard())
        })
        t.set("set", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                host.setClipboard(arg.optjstring(""))
                return LuaValue.TRUE
            }
        })
    }

    private fun createUnicodeModule(): LuaTable {
        fun u8CharWidth(bytes: ByteArray, zeroBasedIdx: Int): Int {
            if (zeroBasedIdx !in bytes.indices) return 0
            val b = bytes[zeroBasedIdx].toInt() and 0xFF
            return when {
                b < 0x80 -> 1
                b < 0xE0 -> 2
                b < 0xF0 -> 3
                else -> 4
            }
        }

        val m = LuaTable()
        m.set("charwidth", object : TwoArgFunction() {
            override fun call(sVal: LuaValue, iVal: LuaValue): LuaValue {
                val ls = sVal.checkstring()
                val idx = iVal.optint(1) - 1
                if (idx !in 0 until ls.m_length) return LuaValue.valueOf(0)
                val b = ls.m_bytes[ls.m_offset + idx].toInt() and 0xFF
                val w = when {
                    b < 0x80 -> 1
                    b < 0xE0 -> 2
                    b < 0xF0 -> 3
                    else -> 4
                }
                return LuaValue.valueOf(w)
            }
        })
        m.set("len", object : OneArgFunction() {
            override fun call(sVal: LuaValue): LuaValue {
                val str = sVal.checkjstring()
                return LuaValue.valueOf(str.codePointCount(0, str.length))
            }
        })
        m.set("chars", object : OneArgFunction() {
            override fun call(sVal: LuaValue): LuaValue {
                val bytes = sVal.checkjstring().toByteArray(Charsets.UTF_8)
                var pos = 0
                var charIndex = 0
                return object : VarArgFunction() {
                    override fun invoke(args: Varargs): Varargs {
                        if (pos >= bytes.size) return LuaValue.NIL
                        val w = u8CharWidth(bytes, pos).coerceAtLeast(1).coerceAtMost(bytes.size - pos)
                        val ch = LuaString.valueOf(bytes, pos, w)
                        pos += w
                        charIndex++
                        return LuaValue.varargsOf(ch, LuaValue.valueOf(charIndex))
                    }
                }
            }
        })
        m.set("iters", m.get("chars"))
        m.set("codepoint", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val str = args.checkjstring(1)
                if (str.isEmpty()) return LuaValue.NIL
                val cps = str.codePoints().toArray()
                val total = cps.size
                val iRaw = args.optint(2, 1)
                val i = (if (iRaw < 0) total + iRaw + 1 else iRaw).coerceAtLeast(1)
                val jRaw = args.optint(3, i)
                val j = if (jRaw < 0) total + jRaw + 1 else jRaw
                if (i > j || i > total) return LuaValue.NIL
                val end = j.coerceAtMost(total)
                val out = Array<LuaValue>(end - i + 1) { k -> LuaValue.valueOf(cps[i - 1 + k]) }
                return LuaValue.varargsOf(out)
            }
        })
        m.set("char", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val sb = StringBuilder(args.narg())
                for (k in 1..args.narg()) {
                    val cp = args.checkint(k)
                    sb.appendCodePoint(cp)
                }
                return LuaValue.valueOf(sb.toString())
            }
        })
        val toLowerFn = object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue =
                LuaValue.valueOf(arg.checkjstring().lowercase(Locale.ROOT))
        }
        val toUpperFn = object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue =
                LuaValue.valueOf(arg.checkjstring().uppercase(Locale.ROOT))
        }
        val toFoldFn = object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue =
                LuaValue.valueOf(arg.checkjstring().uppercase(Locale.ROOT).lowercase(Locale.ROOT))
        }
        m.set("to_lower", toLowerFn)
        m.set("to_lower_case", toLowerFn)
        m.set("to_upper", toUpperFn)
        m.set("to_upper_case", toUpperFn)
        m.set("to_fold_case", toFoldFn)
        return m
    }

    /** `aegisub.re`（基于 `java.util.regex.Pattern`，使用 UTF-8 1-based 字节区间以对齐 LuaString:sub）。 */
    private fun createReModule(): LuaTable {
        val flagICase = 1
        val flagNoSub = 2
        val flagNewlineAlt = 4
        val flagNoModM = 8
        val flagModS = 16
        val flagNoEmptySub = 32

        fun makeFlag(name: String, bit: Int): LuaTable = LuaTable().also {
            it.setv("name", name)
            it.setv("__re_flag", bit)
        }

        fun extractFlagBit(v: LuaValue): Int? {
            if (!v.istable()) return null
            val b = v.get("__re_flag")
            return if (b.isnumber()) b.toint() else null
        }

        data class Utf8IndexMap(
            val str: String,
            val utf8Len: Int,
            val charToByte: IntArray,
            val byteToChar: IntArray,
        )

        fun buildUtf8Map(s: String): Utf8IndexMap {
            val charToByte = IntArray(s.length + 1)
            var bytePos = 0
            var ci = 0
            while (ci < s.length) {
                charToByte[ci] = bytePos
                val ch = s[ci]
                if (Character.isHighSurrogate(ch) && ci + 1 < s.length && Character.isLowSurrogate(s[ci + 1])) {
                    charToByte[ci + 1] = bytePos
                    bytePos += 4
                    ci += 2
                } else {
                    bytePos += when {
                        ch.code < 0x80 -> 1
                        ch.code < 0x800 -> 2
                        else -> 3
                    }
                    ci++
                }
            }
            charToByte[s.length] = bytePos
            val byteToChar = IntArray(bytePos + 1)
            var curChar = 0
            for (b in 0..bytePos) {
                while (curChar < s.length && charToByte[curChar + 1] <= b) curChar++
                byteToChar[b] = curChar
            }
            return Utf8IndexMap(s, bytePos, charToByte, byteToChar)
        }

        fun compileJavaPattern(rawPattern: String, mask: Int): Pattern {
            if (rawPattern.isEmpty()) throw LuaError("Regular expression must not be empty")
            var jFlags = Pattern.UNICODE_CHARACTER_CLASS
            if ((mask and flagICase) != 0) jFlags = jFlags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
            if ((mask and flagNoModM) == 0) jFlags = jFlags or Pattern.MULTILINE
            if ((mask and flagModS) != 0) jFlags = jFlags or Pattern.DOTALL
            val effectivePat = if ((mask and flagNewlineAlt) != 0) rawPattern.replace('\n', '|') else rawPattern
            return try {
                Pattern.compile(effectivePat, jFlags)
            } catch (e: Exception) {
                throw LuaError("aegisub.re: ${e.message}")
            }
        }

        fun matchEntryTable(sub: String, firstByte1: Int, lastByte1: Int): LuaTable = LuaTable().also {
            it.setv("str", sub)
            it.setv("first", firstByte1)
            it.setv("last", lastByte1)
        }

        fun translatePerlReplacement(repl: String, matcher: java.util.regex.Matcher): String {
            val sb = StringBuilder(repl.length + 8)
            var i = 0
            while (i < repl.length) {
                val c = repl[i]
                if ((c == '\\' || c == '$') && i + 1 < repl.length) {
                    val nx = repl[i + 1]
                    when {
                        c == '\\' && nx == '&' -> {
                            sb.append(matcher.group(0) ?: "")
                            i += 2
                            continue
                        }
                        nx in '0'..'9' -> {
                            val g = nx - '0'
                            if (g <= matcher.groupCount()) sb.append(matcher.group(g) ?: "")
                            i += 2
                            continue
                        }
                        c == '\\' && (nx == '\\' || nx == '$') -> {
                            sb.append(nx)
                            i += 2
                            continue
                        }
                    }
                }
                sb.append(c)
                i++
            }
            return sb.toString()
        }

        fun buildRegexObject(pattern: Pattern, mask: Int): LuaTable {
            val rx = LuaTable()
            val noSub = (mask and flagNoSub) != 0
            val noEmptySub = (mask and flagNoEmptySub) != 0

            rx.set("gfind", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val str = args.checkjstring(2)
                    val map = buildUtf8Map(str)
                    val matcher = pattern.matcher(str)
                    var searchCharIdx = 0
                    return object : VarArgFunction() {
                        override fun invoke(iterArgs: Varargs): Varargs {
                            if (searchCharIdx > str.length || !matcher.find(searchCharIdx)) return LuaValue.NIL
                            val cs = matcher.start()
                            val ce = matcher.end()
                            val sub = str.substring(cs, ce)
                            val firstB = map.charToByte[cs] + 1
                            val lastB = map.charToByte[ce]
                            searchCharIdx = if (ce > cs) {
                                ce
                            } else if (cs < str.length) {
                                str.offsetByCodePoints(cs, 1)
                            } else {
                                str.length + 1
                            }
                            return LuaValue.varargsOf(
                                arrayOf(LuaValue.valueOf(sub), LuaValue.valueOf(firstB), LuaValue.valueOf(lastB)),
                            )
                        }
                    }
                }
            })

            rx.set("find", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val self = args.checktable(1)
                    val str = args.checkjstring(2)
                    val iter = self.get("gfind").call(self, LuaValue.valueOf(str))
                    val out = LuaTable()
                    var n = 0
                    while (true) {
                        val step = iter.invoke()
                        if (step.arg(1).isnil()) break
                        out.rawset(++n, matchEntryTable(step.arg(1).tojstring(), step.arg(2).toint(), step.arg(3).toint()))
                    }
                    return if (n == 0) LuaValue.NIL else out
                }
            })

            rx.set("gmatch", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val str = args.checkjstring(2)
                    val startByte1 = args.optint(3, 1).coerceAtLeast(1)
                    val map = buildUtf8Map(str)
                    if (startByte1 - 1 > map.utf8Len) {
                        return object : ZeroArgFunction() { override fun call(): LuaValue = LuaValue.NIL }
                    }
                    val startChar = map.byteToChar[(startByte1 - 1).coerceIn(0, map.utf8Len)]
                    val matcher = pattern.matcher(str)
                    val matched = matcher.find(startChar)
                    val entries = ArrayList<LuaTable>()
                    if (matched) {
                        entries += matchEntryTable(
                            str.substring(matcher.start(), matcher.end()),
                            map.charToByte[matcher.start()] + 1,
                            map.charToByte[matcher.end()],
                        )
                        if (!noSub) {
                            for (g in 1..matcher.groupCount()) {
                                val gs = matcher.start(g)
                                val ge = matcher.end(g)
                                if (gs < 0 || ge < 0) continue
                                if (noEmptySub && gs == ge) continue
                                entries += matchEntryTable(
                                    str.substring(gs, ge),
                                    map.charToByte[gs] + 1,
                                    map.charToByte[ge],
                                )
                            }
                        }
                    }
                    var idx = 0
                    return object : ZeroArgFunction() {
                        override fun call(): LuaValue =
                            if (idx < entries.size) entries[idx++] else LuaValue.NIL
                    }
                }
            })

            rx.set("match", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val self = args.checktable(1)
                    val str = args.checkjstring(2)
                    val start = args.arg(3)
                    val iter = self.get("gmatch").invoke(LuaValue.varargsOf(self, LuaValue.valueOf(str), start)).arg(1)
                    val out = LuaTable()
                    var n = 0
                    while (true) {
                        val item = iter.call()
                        if (item.isnil()) break
                        out.rawset(++n, item)
                    }
                    return if (n == 0) LuaValue.NIL else out
                }
            })

            rx.set("sub", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val str = args.checkjstring(2)
                    val replArg = args.arg(3)
                    val maxCountRaw = args.optint(4, 0)
                    val maxCount = if (maxCountRaw <= 0) Int.MAX_VALUE else maxCountRaw
                    val matcher = pattern.matcher(str)
                    val out = StringBuilder(str.length)
                    var lastEnd = 0
                    var searchFrom = 0
                    var count = 0
                    while (count < maxCount && searchFrom <= str.length && matcher.find(searchFrom)) {
                        val ms = matcher.start()
                        val me = matcher.end()
                        out.append(str, lastEnd, ms)
                        val replacement = when {
                            replArg.isfunction() -> {
                                val callArgs: Array<LuaValue> = if (!noSub && matcher.groupCount() >= 1) {
                                    Array(matcher.groupCount()) { g ->
                                        val grp = matcher.group(g + 1)
                                        if (grp != null) LuaValue.valueOf(grp) else LuaValue.NIL
                                    }
                                } else {
                                    arrayOf(LuaValue.valueOf(str.substring(ms, me)))
                                }
                                val r = replArg.invoke(LuaValue.varargsOf(callArgs)).arg(1)
                                if (r.isstring() || r.isnumber()) r.tojstring() else str.substring(ms, me)
                            }
                            else -> translatePerlReplacement(replArg.checkjstring(), matcher)
                        }
                        out.append(replacement)
                        count++
                        lastEnd = me
                        if (me > ms) {
                            searchFrom = me
                        } else if (ms < str.length) {
                            val nextChar = str.offsetByCodePoints(ms, 1)
                            out.append(str, me, nextChar)
                            lastEnd = nextChar
                            searchFrom = nextChar
                        } else {
                            break
                        }
                    }
                    out.append(str, lastEnd, str.length)
                    return LuaValue.varargsOf(LuaValue.valueOf(out.toString()), LuaValue.valueOf(count))
                }
            })

            rx.set("gsplit", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val str = args.checkjstring(2)
                    val skipEmpty = args.optboolean(3, false)
                    val maxSplitRaw = args.optint(4, 0)
                    var remainingSplits = if (maxSplitRaw <= 0) Int.MAX_VALUE else maxSplitRaw
                    val matcher = pattern.matcher(str)
                    val pieces = ArrayList<String>()
                    if (str.isNotEmpty()) {
                        var prev = 0
                        var searchAt = 0
                        while (remainingSplits > 0 && searchAt <= str.length && matcher.find(searchAt)) {
                            val ms = matcher.start()
                            val me = matcher.end()
                            if (me == prev && ms == me) {
                                searchAt = if (ms < str.length) str.offsetByCodePoints(ms, 1) else str.length + 1
                                continue
                            }
                            val piece = str.substring(prev, ms)
                            prev = me
                            searchAt = if (me > ms) me else if (ms < str.length) str.offsetByCodePoints(ms, 1) else str.length + 1
                            if (skipEmpty && piece.isEmpty()) continue
                            pieces += piece
                            remainingSplits--
                        }
                        val tail = str.substring(prev)
                        if (!(skipEmpty && tail.isEmpty())) pieces += tail
                    }
                    var idx = 0
                    return object : ZeroArgFunction() {
                        override fun call(): LuaValue =
                            if (idx < pieces.size) LuaValue.valueOf(pieces[idx++]) else LuaValue.NIL
                    }
                }
            })

            rx.set("split", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val self = args.checktable(1)
                    val iter = self.get("gsplit").invoke(args).arg(1)
                    val out = LuaTable()
                    var n = 0
                    while (true) {
                        val v = iter.call()
                        if (v.isnil()) break
                        out.rawset(++n, v)
                    }
                    return out
                }
            })

            return rx
        }

        fun splitStaticArgs(args: Varargs, minFixed: Int): Pair<List<LuaValue>, Int> {
            var flagMask = 0
            var firstFlagIdx = args.narg() + 1
            for (i in (minFixed + 1)..args.narg()) {
                val bit = extractFlagBit(args.arg(i))
                if (bit != null) {
                    if (firstFlagIdx > args.narg()) firstFlagIdx = i
                    flagMask = flagMask or bit
                } else if (firstFlagIdx <= args.narg()) {
                    throw LuaError("Flags must follow all non-flag arguments")
                }
            }
            val nonFlag = (1 until firstFlagIdx).map { args.arg(it) }
            return nonFlag to flagMask
        }

        fun staticWrapper(methodName: String): VarArgFunction = object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val (nonFlag, mask) = splitStaticArgs(args, minFixed = 2)
                val strVal = nonFlag.getOrElse(0) { LuaValue.NIL }
                val patStr = nonFlag.getOrElse(1) { LuaValue.NIL }.checkjstring()
                val compiled = buildRegexObject(compileJavaPattern(patStr, mask), mask)
                val callArgs = Array<LuaValue>(nonFlag.size) { idx ->
                    when (idx) {
                        0 -> compiled
                        1 -> strVal
                        else -> nonFlag[idx]
                    }
                }
                return compiled.get(methodName).invoke(LuaValue.varargsOf(callArgs))
            }
        }

        return LuaTable().also { re ->
            re.set("ICASE", makeFlag("ICASE", flagICase))
            re.set("NOSUB", makeFlag("NOSUB", flagNoSub))
            re.set("NEWLINE_ALT", makeFlag("NEWLINE_ALT", flagNewlineAlt))
            re.set("NO_MOD_M", makeFlag("NO_MOD_M", flagNoModM))
            re.set("MOD_S", makeFlag("MOD_S", flagModS))
            re.set("NO_EMPTY_SUBEXPRESSION", makeFlag("NO_EMPTY_SUBEXPRESSION", flagNoEmptySub))

            re.set("compile", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val pat = args.checkjstring(1)
                    var mask = 0
                    for (i in 2..args.narg()) {
                        val bit = extractFlagBit(args.arg(i))
                            ?: throw LuaError("Expected regex flag at argument $i")
                        mask = mask or bit
                    }
                    return buildRegexObject(compileJavaPattern(pat, mask), mask)
                }
            })
            for (fnName in listOf("find", "gfind", "match", "gmatch", "sub", "split", "gsplit")) {
                re.set(fnName, staticWrapper(fnName))
            }
        }
    }

    private fun formatLua(args: Varargs): String {
        if (args.narg() == 0) return ""
        val first = args.arg(1)
        if (!first.isstring()) return first.tojstring()
        val fmt = first.tojstring()
        val rest = (2..args.narg()).map { args.arg(it) }
        return try {
            if (rest.isEmpty()) fmt else String.format(Locale.US, fmt, *rest.map { luaToJava(it) }.toTypedArray())
        } catch (_: Exception) {
            fmt + " " + rest.joinToString(" ") { it.tojstring() }
        }
    }

    private fun luaToJava(v: LuaValue): Any = when {
        v.isnumber() -> if (v.toint().toDouble() == v.todouble()) v.toint() else v.todouble()
        v.isstring() -> v.tojstring()
        v.isboolean() -> v.toboolean()
        else -> v.tojstring()
    }

    private fun toControl(t: LuaTable): LuaDialogControl {
        val rawClass = t.get("class").optjstring("label")
        val kind = when (rawClass) {
            "edit" -> "text"
            "intedit" -> "int"
            "floatedit" -> "float"
            "coloralpha", "alpha" -> "color"
            else -> rawClass
        }
        val textField = t.get("text")
        val valField = t.get("value")
        // 桌面 Auto4 中 edit / textbox 常用 `text` 字段传初始值，同时回退支持 `value`
        val effectiveVal = if ((kind == "text" || kind == "textbox") && !textField.isnil()) textField else valField
        val value: Any? = when (kind) {
            "checkbox" -> valField.toboolean()
            "int", "float" -> if (valField.isnumber()) valField.todouble() else valField.tojstring().trim().toDoubleOrNull()
            else -> if (effectiveVal.isnil()) null else effectiveVal.tojstring()
        }
        val items = t.get("items").let {
            if (it.istable()) (1..it.length()).map { i -> it.get(i).optjstring("") } else emptyList()
        }
        return LuaDialogControl(
            name = t.get("name").optjstring(""),
            kind = kind,
            label = t.get("label").optjstring(if (kind == "label" && !textField.isnil()) textField.tojstring() else ""),
            text = if (textField.isnil()) null else textField.tojstring(),
            value = value,
            min = if (t.get("min").isnumber()) t.get("min").todouble() else null,
            max = if (t.get("max").isnumber()) t.get("max").todouble() else null,
            step = if (t.get("step").isnumber()) t.get("step").todouble() else null,
            items = items,
            isInteger = kind == "int",
            x = t.get("x").optint(0),
            y = t.get("y").optint(0),
            width = t.get("width").optint(1),
            height = t.get("height").optint(1),
            hint = t.get("hint").optjstring(""),
        )
    }

    private fun LuaDialogControl.toLuaValue(): LuaValue = when (kind) {
        "int" -> LuaValue.valueOf((value as? Double ?: value?.toString()?.toDoubleOrNull() ?: 0.0).toInt())
        "float" -> LuaValue.valueOf(value as? Double ?: value?.toString()?.toDoubleOrNull() ?: 0.0)
        "checkbox" -> LuaValue.valueOf(value as? Boolean ?: false)
        else -> LuaValue.valueOf(value?.toString() ?: "")
    }

    // ------------------------------------------------------------------ subs ⇄ AssScript

    private fun styleColorAuto4(c: AssColor): String = c.toAssString() + "&"

    private fun normalizeSubsLine(l: LuaTable): LuaTable {
        val cls = l.get("class").optjstring("dialogue")
        if (l.get("section").isnil()) {
            val sec = when (cls) {
                "info" -> "[Script Info]"
                "style" -> "[V4+ Styles]"
                else -> "[Events]"
            }
            l.setv("section", sec)
        }
        if (cls == "dialogue") {
            if (l.get("comment").isnil()) l.setv("comment", false)
            if (l.get("layer").isnil()) l.setv("layer", 0)
            if (l.get("start_time").isnil()) l.setv("start_time", 0L)
            if (l.get("end_time").isnil()) l.setv("end_time", 0L)
            if (l.get("style").isnil()) l.setv("style", "Default")
            if (l.get("actor").isnil()) l.setv("actor", "")
            if (l.get("margin_l").isnil()) l.setv("margin_l", 0)
            if (l.get("margin_r").isnil()) l.setv("margin_r", 0)
            val mv = l.get("margin_v").optint(l.get("margin_t").optint(0))
            if (l.get("margin_v").isnil()) l.setv("margin_v", mv)
            if (l.get("margin_t").isnil()) l.setv("margin_t", mv)
            if (l.get("margin_b").isnil()) l.setv("margin_b", mv)
            if (l.get("effect").isnil()) l.setv("effect", "")
            if (l.get("text").isnil()) l.setv("text", "")
            if (!l.get("extra").istable()) l.set("extra", LuaTable())
        }
        return l
    }

    private fun insertSectionAware(lines: ArrayList<LuaTable>, line: LuaTable) {
        val normalized = normalizeSubsLine(line)
        when (normalized.get("class").optjstring("dialogue")) {
            "info" -> {
                val lastInfo = lines.indexOfLast { it.get("class").optjstring("") == "info" }
                lines.add(if (lastInfo >= 0) lastInfo + 1 else 0, normalized)
            }
            "style" -> {
                val lastStyle = lines.indexOfLast { it.get("class").optjstring("") == "style" }
                if (lastStyle >= 0) {
                    lines.add(lastStyle + 1, normalized)
                } else {
                    val lastInfo = lines.indexOfLast { it.get("class").optjstring("") == "info" }
                    lines.add(if (lastInfo >= 0) lastInfo + 1 else 0, normalized)
                }
            }
            else -> lines.add(normalized)
        }
    }

    private fun toSubsProxy(script: AssScript): SubsProxy {
        val lines = ArrayList<LuaTable>(script.info.size + script.styles.size + script.events.size)
        for (info in script.info) {
            val l = LuaTable()
            l.setv("class", "info")
            l.setv("section", "[Script Info]")
            l.setv("raw", info.toLine())
            l.setv("key", info.key)
            l.setv("value", info.value)
            lines += l
        }
        for (st in script.styles) {
            val l = LuaTable()
            l.setv("class", "style")
            l.setv("section", "[V4+ Styles]")
            l.setv("raw", st.toStyleLine())
            l.setv("name", st.name)
            l.setv("fontname", st.font)
            l.setv("fontsize", st.fontSize)
            l.setv("color1", styleColorAuto4(st.primary))
            l.setv("color2", styleColorAuto4(st.secondary))
            l.setv("color3", styleColorAuto4(st.outline))
            l.setv("color4", styleColorAuto4(st.shadow))
            l.setv("bold", st.bold)
            l.setv("italic", st.italic)
            l.setv("underline", st.underline)
            l.setv("strikeout", st.strikeout)
            l.setv("scale_x", st.scaleX)
            l.setv("scale_y", st.scaleY)
            l.setv("spacing", st.spacing)
            l.setv("angle", st.angle)
            l.setv("borderstyle", st.borderStyle)
            l.setv("outline", st.outlineWidth)
            l.setv("shadow", st.shadowWidth)
            l.setv("encoding", st.encoding)
            l.setv("relative_to", 2)
            l.setv("justifying", AssStyle.assToSsa(st.alignment))
            l.setv("margin_t", st.margins.vertical)
            l.setv("margin_b", st.margins.vertical)
            l.setv("align", st.alignment)
            l.setv("margin_l", st.margins.left)
            l.setv("margin_r", st.margins.right)
            l.setv("margin_v", st.margins.vertical)
            lines += l
        }
        for (e in script.events) {
            val l = LuaTable()
            l.setv("class", "dialogue")
            l.setv("section", "[Events]")
            l.setv("raw", e.toLine())
            l.setv("text", e.text)
            l.setv("comment", e.comment)
            l.setv("layer", e.layer)
            l.setv("start_time", e.start.millis)
            l.setv("end_time", e.end.millis)
            l.setv("duration", e.end.millis - e.start.millis)
            l.setv("style", e.style)
            l.setv("actor", e.actor)
            l.setv("margin_l", e.margins.left)
            l.setv("margin_r", e.margins.right)
            l.setv("margin_v", e.margins.vertical)
            l.setv("margin_t", e.margins.vertical)
            l.setv("margin_b", e.margins.vertical)
            l.setv("effect", e.effect)
            val extraTbl = LuaTable()
            for ((ek, ev) in e.extradata) extraTbl.setv(ek, ev)
            l.set("extra", extraTbl)
            lines += l
        }
        val subs = createSubsProxyTable(lines)
        return SubsProxy(subs, lines)
    }

    private fun toExactIntKey(key: LuaValue): Int? {
        if (!key.isnumber()) return null
        val d = key.todouble()
        val i = d.toInt()
        return if (i.toDouble() == d) i else null
    }

    private fun createSubsProxyTable(lines: ArrayList<LuaTable>): LuaTable {
        val subs = LuaTable()
        val methods = LuaTable()
        val customProps = HashMap<LuaValue, LuaValue>()

        methods.set("script_resolution", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                var rx = 0
                var ry = 0
                for (l in lines) {
                    if (l.get("class").optjstring("") != "info") continue
                    when (l.get("key").optjstring("").lowercase(Locale.ROOT)) {
                        "playresx" -> rx = l.get("value").optjstring("").trim().toIntOrNull() ?: rx
                        "playresy" -> ry = l.get("value").optjstring("").trim().toIntOrNull() ?: ry
                    }
                }
                if (rx <= 0) rx = 384
                if (ry <= 0) ry = 288
                return LuaValue.varargsOf(LuaValue.valueOf(rx), LuaValue.valueOf(ry))
            }
        })

        // subs.append(line1, line2, ...)：多参数按段归属追加
        methods.set("append", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                for (k in 1..args.narg()) {
                    insertSectionAware(lines, args.checktable(k))
                }
                return LuaValue.NIL
            }
        })

        // subs.insert(pos, line1, line2, ...) / subs.insert(line1, ...)
        methods.set("insert", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                if (args.narg() == 0) return LuaValue.NIL
                val n = lines.size
                val (rawPos, startArg) = if (args.narg() >= 2 && args.isnumber(1)) args.toint(1) to 2 else (n + 1) to 1
                val pos = rawPos.coerceIn(1, n + 1)
                val toInsert = (startArg..args.narg()).map { normalizeSubsLine(args.checktable(it)) }
                if (toInsert.isNotEmpty()) {
                    lines.addAll(pos - 1, toInsert)
                }
                return LuaValue.NIL
            }
        })

        // subs.delete(i1, i2, ...) 或 subs.delete({i1, i2, ...})：按离散下标去重降序删除，绝非区间删除！
        methods.set("delete", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                if (args.narg() == 0) return LuaValue.NIL
                val indices = ArrayList<Int>()
                if (args.narg() == 1 && args.istable(1)) {
                    val tbl = args.checktable(1)
                    val len = tbl.length()
                    if (len > 0) {
                        for (i in 1..len) indices += tbl.get(i).checkint()
                    } else {
                        for (k in tbl.keys()) indices += tbl.get(k).checkint()
                    }
                } else {
                    for (i in 1..args.narg()) indices += args.checkint(i)
                }
                val sortedDesc = indices.distinct().sortedDescending()
                for (idx in sortedDesc) {
                    if (idx in 1..lines.size) {
                        lines.removeAt(idx - 1)
                    }
                }
                return LuaValue.NIL
            }
        })

        // subs.deleterange(a, b)：删除闭区间 [a, b]
        methods.set("deleterange", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val from = args.checkint(1).coerceAtLeast(1)
                val to = args.checkint(2).coerceAtMost(lines.size)
                if (from <= to && from <= lines.size) {
                    lines.subList(from - 1, to).clear()
                }
                return LuaValue.NIL
            }
        })

        val meta = LuaTable()
        meta.rawset("__len", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf(lines.size)
        })
        meta.rawset("__index", object : TwoArgFunction() {
            override fun call(t: LuaValue, key: LuaValue): LuaValue {
                val intKey = toExactIntKey(key)
                if (intKey != null) {
                    return if (intKey in 1..lines.size) lines[intKey - 1] else LuaValue.NIL
                }
                if (key.isstring() && key.tojstring() == "n") {
                    return LuaValue.valueOf(lines.size)
                }
                val method = methods.rawget(key)
                if (!method.isnil()) return method
                return customProps[key] ?: LuaValue.NIL
            }
        })
        meta.rawset("__newindex", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val key = args.arg(2)
                val value = args.arg(3)
                val intKey = toExactIntKey(key)
                if (intKey != null) {
                    when {
                        intKey == 0 -> {
                            if (!value.isnil()) insertSectionAware(lines, value.checktable())
                        }
                        intKey < 0 -> {
                            if (!value.isnil()) {
                                val pos = (-intKey).coerceIn(1, lines.size + 1)
                                lines.add(pos - 1, normalizeSubsLine(value.checktable()))
                            }
                        }
                        value.isnil() -> {
                            if (intKey in 1..lines.size) lines.removeAt(intKey - 1)
                        }
                        intKey in 1..lines.size -> {
                            lines[intKey - 1] = normalizeSubsLine(value.checktable())
                        }
                        intKey == lines.size + 1 -> {
                            lines.add(normalizeSubsLine(value.checktable()))
                        }
                        else -> throw LuaError("subs index $intKey out of range (1..${lines.size})")
                    }
                } else {
                    if (value.isnil()) customProps.remove(key) else customProps[key] = value
                }
                return LuaValue.NIL
            }
        })

        val iterFn = object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val prev = args.arg(2).optint(0)
                val next = prev + 1
                return if (next in 1..lines.size) {
                    LuaValue.varargsOf(LuaValue.valueOf(next), lines[next - 1])
                } else {
                    LuaValue.NIL
                }
            }
        }
        meta.rawset("__ipairs", object : OneArgFunction() {
            override fun call(t: LuaValue): LuaValue = LuaValue.NIL
            override fun invoke(args: Varargs): Varargs =
                LuaValue.varargsOf(iterFn, args.arg(1), LuaValue.valueOf(0))
        })
        meta.rawset("__pairs", object : OneArgFunction() {
            override fun call(t: LuaValue): LuaValue = LuaValue.NIL
            override fun invoke(args: Varargs): Varargs =
                LuaValue.varargsOf(iterFn, args.arg(1), LuaValue.valueOf(0))
        })

        subs.setmetatable(meta)
        return subs
    }

    private fun fromSubsWithIndexMap(
        lines: List<LuaTable>,
        base: AssScript,
    ): Pair<AssScript, Map<Int, Long>> {
        val info = mutableListOf<AssInfo>()
        val styles = mutableListOf<AssStyle>()
        val events = mutableListOf<AssEvent>()
        val subsIdxToEventId = HashMap<Int, Long>()
        var id = 0L
        for (idx0 in lines.indices) {
            val l = lines[idx0]
            when (l.get("class").optjstring("")) {
                "info" -> info += AssInfo(l.get("key").optjstring(""), l.get("value").optjstring(""))
                "style" -> {
                    val name = l.get("name").optjstring("")
                    val existing = base.styles.firstOrNull { it.name == name } ?: AssStyle(name = name)
                    val mv = when {
                        l.get("margin_v").isnumber() -> l.get("margin_v").toint()
                        l.get("margin_t").isnumber() -> l.get("margin_t").toint()
                        else -> existing.margins.vertical
                    }
                    styles += existing.copy(
                        name = name,
                        font = l.get("fontname").optjstring(existing.font),
                        fontSize = l.get("fontsize").optdouble(existing.fontSize),
                        primary = parseStyleColor(l.get("color1"), existing.primary),
                        secondary = parseStyleColor(l.get("color2"), existing.secondary),
                        outline = parseStyleColor(l.get("color3"), existing.outline),
                        shadow = parseStyleColor(l.get("color4"), existing.shadow),
                        bold = l.get("bold").optboolean(existing.bold),
                        italic = l.get("italic").optboolean(existing.italic),
                        underline = l.get("underline").optboolean(existing.underline),
                        strikeout = l.get("strikeout").optboolean(existing.strikeout),
                        scaleX = l.get("scale_x").optdouble(existing.scaleX),
                        scaleY = l.get("scale_y").optdouble(existing.scaleY),
                        spacing = l.get("spacing").optdouble(existing.spacing),
                        angle = l.get("angle").optdouble(existing.angle),
                        borderStyle = l.get("borderstyle").optint(existing.borderStyle),
                        outlineWidth = l.get("outline").optdouble(existing.outlineWidth),
                        shadowWidth = l.get("shadow").optdouble(existing.shadowWidth),
                        alignment = when {
                            l.get("align").isnumber() -> l.get("align").toint()
                            l.get("alignment").isnumber() -> l.get("alignment").toint()
                            l.get("justifying").isnumber() -> AssStyle.ssaToAss(l.get("justifying").toint())
                            else -> existing.alignment
                        },
                        margins = Margins(
                            l.get("margin_l").optint(existing.margins.left),
                            l.get("margin_r").optint(existing.margins.right),
                            mv,
                        ),
                        encoding = l.get("encoding").optint(existing.encoding),
                    )
                }
                "dialogue" -> {
                    val eventId = id++
                    subsIdxToEventId[idx0 + 1] = eventId
                    val mv = when {
                        l.get("margin_v").isnumber() -> l.get("margin_v").toint()
                        l.get("margin_t").isnumber() -> l.get("margin_t").toint()
                        else -> 0
                    }
                    val extraMap = LinkedHashMap<String, String>()
                    val extraVal = l.get("extra")
                    if (extraVal.istable()) {
                        val et = extraVal as LuaTable
                        for (k in et.keys()) {
                            val v = et.get(k)
                            if (k.isstring() && !v.isnil()) {
                                extraMap[k.tojstring()] = v.tojstring()
                            }
                        }
                    }
                    events += AssEvent(
                        id = eventId,
                        row = events.size,
                        comment = l.get("comment").optboolean(false),
                        layer = l.get("layer").optint(0),
                        start = SubTime.ofMillis(l.get("start_time").optlong(0L)),
                        end = SubTime.ofMillis(l.get("end_time").optlong(5_000L)),
                        style = l.get("style").optjstring("Default"),
                        actor = l.get("actor").optjstring(""),
                        margins = Margins(
                            l.get("margin_l").optint(0),
                            l.get("margin_r").optint(0),
                            mv,
                        ),
                        effect = l.get("effect").optjstring(""),
                        text = l.get("text").optjstring(""),
                        extradata = if (extraMap.isEmpty()) emptyMap() else extraMap,
                    )
                }
            }
        }
        val rebuilt = base.copy(
            info = info.toPersistentList(),
            styles = styles.toPersistentList(),
            events = events.toPersistentList(),
        )
        return rebuilt to subsIdxToEventId
    }

    private fun LuaTable.setv(key: String, v: Any?) {
        val lv: LuaValue = when (v) {
            null -> LuaValue.NIL
            is LuaValue -> v
            is Boolean -> LuaValue.valueOf(v)
            is Int -> LuaValue.valueOf(v)
            is Long -> LuaValue.valueOf(v.toDouble())
            is Double -> LuaValue.valueOf(v)
            else -> LuaValue.valueOf(v.toString())
        }
        set(key, lv)
    }

    private fun parseStyleColor(v: LuaValue, fallback: AssColor): AssColor =
        if (v.isstring()) AssColor.parseAssOrNull(v.tojstring()) ?: fallback else fallback
}
