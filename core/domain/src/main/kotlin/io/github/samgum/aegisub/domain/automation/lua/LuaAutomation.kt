package io.github.samgum.aegisub.domain.automation.lua

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import org.luaj.vm2.Globals
import org.luaj.vm2.lib.jse.JsePlatform
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.LibFunction
import org.luaj.vm2.lib.OneArgFunction
import org.luaj.vm2.lib.ThreeArgFunction
import org.luaj.vm2.lib.TwoArgFunction
import org.luaj.vm2.lib.VarArgFunction
import org.luaj.vm2.lib.ZeroArgFunction

/**
 * Automation 4 / Lua 脚本运行时（基于纯 Java 的 LuaJ 3.0，无需 LuaJIT 或 NDK）。
 *
 * 提供 Aegisub Auto4 的 `aegisub.*` API 子集，以及 `subs` 这条按 1 起始索引的行集合：
 * - `aegisub.register_macro(name, description, fn[, validation])`、`aegisub.progress.*`、`aegisub.debug.out`
 * - `aegisub.dialog.display(config, buttons, button_ids)`：`label/edit/intedit/floatedit/textbox/dropdown/checkbox/color/coloralpha/alpha`
 *   控件交给宿主 UI 渲染（见 [LuaAutomationHost.displayDialog]）；返回 `按钮标签或 id, 结果表`（取消返回 `false`），并把输入回写到 config 表
 * - `aegisub.text_extents(style, text)`：没有字体引擎，用字宽估算（CJK 1em，ASCII 约 0.55em）
 * - `aegisub.video_size()`、`aegisub.project_properties()`、`aegisub.gettext`、`aegisub.set_undo_point`
 * - `include("karaskel.lua")` 等：随包携带上游 Aegisub 的 `automation/include` 库（BSD）
 *
 * `subs[i]` 返回一个普通的 Lua 表（字段与 Auto4 相同）；脚本结束后按表里的值重建脚本，
 * 因此脚本必须把修改后的表写回 `subs[i] = line`（与桌面一致）。`subs.insert / delete / deleterange` 直接操作该表。
 *
 * 沙箱：`io`、`luajava`、`debug`、`os` 的文件与进程函数、`dofile`、`loadfile`、`package.searchers/loadlib/path` 均不可用，
 * `require` 只能取到随包的模块（aegisub.util / lpeg / re / moonscript.*）。不支持 `aegisub.ffi`。
 * 宏在 [Result.cancel] 或超时后被强制停止（协作式中断 + Thread.stop），死循环不会卡住应用。
 *
 * @author 伤感咩吖
 */
class LuaAutomation private constructor(
    private val globals: Globals,
    private val scriptName: String,
) {

    /** `register_macro` 注册的宏。 */
    data class Macro(val index: Int, val name: String, val description: String)

    /** 一次宏运行的结果。 */
    data class RunResult(
        val script: AssScript,
        val log: List<String>,
        val error: String?,
        val cancelled: Boolean,
    )

    /** 宿主需要提供的 UI / 环境能力。 */
    interface Host {
        /** 显示对话框；返回用户按下的按钮序号（0 起），取消返回 null。用户输入通过 [applyValues] 回写。 */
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
    )

    private val macros = mutableListOf<Pair<Macro, LuaValue>>()
    private val log = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var host: Host = object : Host {
        override fun displayDialog(controls: List<LuaDialogControl>, buttons: List<String>): Int? = null
    }

    private val patternRewritesBase = globalPatternRewrites.get()

    companion object {
        /** 单个宏的最长运行时间；超过后强制停止脚本线程。 */
        const val MACRO_TIMEOUT_MS = 5 * 60 * 1000L
        /** 脚本顶层代码（注册宏）的最长执行时间。 */
        const val LOAD_TIMEOUT_MS = 15 * 1000L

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
            for (name in listOf("find", "gmatch", "gsub", "match")) {
                val original = table.get(name)
                if (original.isfunction() && original !is PurePatternWrapper) {
                    table.set(name, PurePatternWrapper(original, isFind = name == "find"))
                }
            }
        }

        /**
         * LuaJ 的 `string.find/gmatch/gsub/match` 都建立在 java.util.regex 之上，且把 Lua 模式里裸露的 `}`
         * 原样留给 Java 正则。OpenJDK 容忍多余的 `}`，Android 的 ICU 正则却直接报 PatternSyntaxException。
         * 这里用无状态包装器改写字符类之外未转义的 `}` 为 `[}]`，且不让 `LuaString.s_metatable` 持有任何引擎实例。
         */
        private fun usePureStringPatterns(globals: Globals) {
            val stringTable = globals.get("string")
            wrapStringTable(stringTable)
            runCatching {
                val meta = org.luaj.vm2.LuaString.s_metatable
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
                // %bxy 平衡匹配的两个字符必须原样保留
                c == '%' && i + 3 < pattern.length && pattern[i + 1] == 'b' -> { sb.append(pattern, i, i + 4); i += 4; continue }
                c == '%' && i + 1 < pattern.length -> { sb.append(c).append(pattern[i + 1]); i += 2; continue }
                // `[]...]` / `[^]...]`：紧跟在 `[`（或 `[^`）之后的 `]` 是普通字符，不结束字符类
                c == '[' && !inClass -> { inClass = true; sb.append(c); if (i + 1 < pattern.length && pattern[i + 1] == '^') { sb.append('^'); i++ }; if (i + 1 < pattern.length && pattern[i + 1] == ']') { sb.append(']'); i++ } }
                c == ']' && inClass -> { inClass = false; sb.append(c) }
                // 用单元素字符类 [}] 代替裸 }：LuaJ 把 %} 还原成裸 }，只有放进字符类才是合法的 Java/ICU 正则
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

        private val UNICODE_LUA = """
            local M = {}
            local function u8len(b)
                if b < 0x80 then return 1 elseif b < 0xE0 then return 2 elseif b < 0xF0 then return 3 else return 4 end
            end
            function M.len(s)
                local n, i = 0, 1
                while i <= #s do local l = u8len(s:byte(i)); i = i + l; n = n + 1 end
                return n
            end
            function M.charwidth(s, i)
                local b = s:byte(i or 1)
                return b and u8len(b) or 0
            end
            function M.codepoint(s, i, j)
                i = i or 1
                local pos, n, cp = 1, 0, nil
                while pos <= #s do
                    local l = u8len(s:byte(pos))
                    n = n + 1
                    if n == i then cp = s:sub(pos, pos + l - 1) end
                    if j and n == j then break end
                    if not j and cp then break end
                    pos = pos + l
                end
                if not cp then return nil end
                local b1 = cp:byte(1)
                local v = 0
                if l == 1 or #cp == 1 then v = b1
                elseif #cp == 2 then v = (b1 - 0xC0) * 0x40 + (cp:byte(2) - 0x80)
                elseif #cp == 3 then v = (b1 - 0xE0) * 0x1000 + (cp:byte(2) - 0x80) * 0x40 + (cp:byte(3) - 0x80)
                else v = (b1 - 0xF0) * 0x40000 + (cp:byte(2) - 0x80) * 0x1000 + (cp:byte(3) - 0x80) * 0x40 + (cp:byte(4) - 0x80) end
                return v
            end
            function M.char(...)
                local out = {}
                for k = 1, select('#', ...) do
                    local c = select(k, ...)
                    if c < 0x80 then out[#out + 1] = string.char(c)
                    elseif c < 0x800 then out[#out + 1] = string.char(0xC0 + math.floor(c / 0x40), 0x80 + c % 0x40)
                    elseif c < 0x10000 then out[#out + 1] = string.char(0xE0 + math.floor(c / 0x1000), 0x80 + math.floor(c / 0x40) % 0x40, 0x80 + c % 0x40)
                    else out[#out + 1] = string.char(0xF0 + math.floor(c / 0x40000), 0x80 + math.floor(c / 0x1000) % 0x40, 0x80 + math.floor(c / 0x40) % 0x40, 0x80 + c % 0x40) end
                end
                return table.concat(out)
            end
            function M.chars(s)
                local i = 1
                return function()
                    if i > #s then return nil end
                    local l = u8len(s:byte(i))
                    local ch = s:sub(i, i + l - 1)
                    i = i + l
                    return ch
                end
            end
            function M.iters(s) return M.chars(s) end
            M.to_lower = string.lower
            M.to_upper = string.upper
            return M
        """.trimIndent()

        private val INCLUDE_RESOURCES = listOf(
            "karaskel-auto4.lua", "karaskel.lua", "utils-auto4.lua", "utils.lua", "cleantags.lua", "clipboard.lua",
            "unicode.lua", "unicode-monkeypatch.lua", "aegisub/clipboard.lua",
        )

    private fun loadInclude(name: String): String? {
            val base = name.removePrefix("aegisub/").removeSuffix(".lua").removeSuffix(".moon")
            val candidates = listOf("$base.lua", "${base}.moon")
            for (c in candidates) {
                val stream = LuaAutomation::class.java.classLoader?.getResourceAsStream("automation/include/$c")
                if (stream != null) return stream.use { it.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF") }
            }
        return null
    }

    private fun loadResource(path: String): String? =
        LuaAutomation::class.java.classLoader?.getResourceAsStream(path)?.use { it.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF") }

    /** 用随包的 MoonScript 编译器把 `.moon` 源码翻译成 Lua；返回 (代码, 块名)。 */
    private fun compileMoon(g: Globals, source: String, scriptName: String): Pair<String, String> {
        val moon = g.load("local ok, ms = pcall(require, 'moonscript'); if not ok then error(ms) end return ms", "=moonscript-loader").call()
        // moonscript.base 的 insert_loader 会往 package 搜索器列表里塞一个读文件的加载器：编译完立刻移除，并再次清空搜索器
        runCatching { moon.get("remove_loader").call() }
        g.get("package").let { pkg -> if (pkg.istable()) for (k in listOf("searchers")) pkg.set(k, LuaValue.NIL)
        g.get("package").let { pkg -> if (pkg.istable()) pkg.set("loaders", LuaTable()) } }
        val result = moon.get("to_lua").invoke(LuaValue.varargsOf(arrayOf(LuaValue.valueOf(source))))
        val code = result.arg(1)
        if (!code.isstring()) throw LuaError("moonscript: $scriptName: " + result.arg(2).luaErrorText())
        return code.checkjstring() to "@${scriptName.removeSuffix(".moon")}.lua"
    }

    private fun LuaValue.luaErrorText(): String = when {
        istable() -> (1..length()).joinToString(": ") { get(it).luaErrorText() }
        else -> tojstring()
    }

        /** 编译并执行脚本的顶层代码，收集注册的宏。失败时 [error] 为错误信息（不会抛出）。 */
        fun load(source: String, scriptName: String = "macro.lua"): Result {
            val engine = LuaAutomation(sandboxedGlobals(), scriptName)
            return try {
                usePureStringPatterns(engine.globals)
                // 顶层代码就会调用 aegisub.register_macro / include，所以 API 必须在加载前可用
                engine.installAegisubApi(AssScript.default(), LuaTable())
                // 与桌面 Auto4 相同的全局：script_name / script_description（karaskel 等库用它们命名注册的宏）
                val stem = scriptName.substringAfterLast('/').substringBeforeLast('.')
                engine.globals.set("script_name", stem)
                engine.globals.set("script_description", "")
                val (code, chunkName) = if (scriptName.endsWith(".moon", true)) compileMoon(engine.globals, source, scriptName) else source to scriptName
                val finished = engine.runWithWatchdog(LOAD_TIMEOUT_MS) { engine.globals.load(code, chunkName).call() }
                if (engine.cancelled) throw LuaError(if (finished) "script did not finish loading within ${LOAD_TIMEOUT_MS / 1000} s (infinite loop at top level?)" else "cancelled: the script thread could not be stopped")
                Result(engine.macros.map { it.first }, null, engine, engine.log.toList())
            } catch (e: Throwable) {
                // 死循环递归会抛 StackOverflowError、超大字符串会 OOM：都要变成错误信息而不是让应用崩溃
                Result(emptyList(), e.luaMessage(), null, engine.log.toList())
            }
        }

        /**
         * 沙箱化的全局环境：与 JsePlatform.standardGlobals() 相同的标准库，但**不装载** IoLib 与 LuajavaLib
         * （后者可绑定任意 Java 类、执行进程），并把 `package.loaded.io / luajava`、`package.loaders` 之外的搜索路径、
         * `os` 的文件与进程函数、`dofile / loadfile / loadstring` 全部置空。
         */
        private fun sandboxedGlobals(): Globals = JsePlatform.standardGlobals().also { g ->
            // standardGlobals 装载了 IoLib 与 LuajavaLib：这里把它们的入口全部置空（全局表 + package.loaded），
            // 并把 `require` 的搜索器限制为 preload + 随包资源，使其无法再被取回。
            g.set("io", LuaValue.NIL)
            g.set("dofile", LuaValue.NIL)
            g.set("loadfile", LuaValue.NIL)
            // loadstring 只保留"从字符串编译"的形式（纯 Lua 库如 LuLPeg / MoonScript 依赖它），不能从文件加载
            g.set("loadstring", object : TwoArgFunction() {
                override fun call(chunk: LuaValue, name: LuaValue): LuaValue = g.load(chunk.checkjstring(), name.optjstring("=(loadstring)"))
            })
            g.get("os").let { os -> if (os.istable()) {
                for (k in listOf("execute", "remove", "rename", "exit", "getenv", "tmpname")) os.set(k, LuaValue.NIL)
            } }
            g.get("package").let { pkg -> if (pkg.istable()) {
                pkg.get("loaded").let { loaded -> if (loaded.istable()) { loaded.set("io", LuaValue.NIL); loaded.set("luajava", LuaValue.NIL) } }
                // LuaJ 的 package.searchers[2] 会从磁盘读取任意文件，[3] 是 java_searcher（Class.forName + newInstance，
                // 可重新装载 LuajavaLib / JseIoLib）——全部置空；require 由下面的 Kotlin 实现提供，只查随包资源。
                // loaders 留一张空表：MoonScript 的 insert_loader 会往里插入并需要 #loaders；LuaJ 自己只用 searchers
                pkg.set("loaders", LuaTable())
                for (k in listOf("searchers", "loadlib", "searchpath")) pkg.set(k, LuaValue.NIL)
                // path/cpath 置为空串而不是 nil：MoonScript 的 create_moonpath 会拼接 package.path
                pkg.set("path", ""); pkg.set("cpath", "")
            } }
            g.set("luajava", LuaValue.NIL)
            installResourceLoader(g)
        }

        /**
         * 安装自定义 `require`：只查 package.loaded / package.preload 与随包的 `automation/` 资源
         * （aegisub.util / lpeg / re / moonscript.*），完全不访问文件系统。`lpeg` 与 `re` 由纯 Lua 的 LuLPeg 提供。
         */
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
                    if (name == "io" || name == "luajava" || name == "ffi" || name == "lfs" || name == "debug") throw LuaError("module '$name' is not available in the sandbox")
                    val sentinel = loaded.get(name)
                    if (sentinel.isboolean() && !sentinel.toboolean()) throw LuaError("loop or previous error loading module '$name'")
                    // 与 Lua 语义一致：加载前置 false 哨兵（自引用模块报错而不是无限递归），返回 nil 时存 true
                    loaded.set(name, LuaValue.FALSE)
                    preload.get(name).takeIf { it.isfunction() }?.let { return finishModule(loaded, name, it.call(name)) }
                    // 搜索顺序：automation/、automation/moonscript/（moonscript 与 moon 标准库）、automation/include/
                    val path = name.replace('.', '/') + ".lua"
                    var found: Pair<String, String>? = null
                    for (root in listOf("automation/", "automation/moonscript/", "automation/include/")) {
                        found = loadResource("$root$path")?.let { it to "$root$path" }
                            ?: loadResource("${root}${name.replace('.', '/')}/init.lua")?.let { it to "${root}${name.replace('.', '/')}/init.lua" }
                        if (found != null) break
                    }
                    val (src, loadedName) = found ?: throw LuaError("module '$name' is not available in the sandbox")
                    val value = runCatching { g.load(src, "@$loadedName").call() }
                        .getOrElse { loaded.set(name, LuaValue.NIL); throw LuaError("${it.luaMessage()}") }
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

    /** [load] 的结果：宏列表，或错误。 */
    class Result(val macros: List<Macro>, val error: String?, private val engine: LuaAutomation?, val log: List<String>) {
        internal fun enginePatternRewrites(): Int = engine?.let { globalPatternRewrites.get() - it.patternRewritesBase } ?: -1
        val ok: Boolean get() = error == null

        fun run(macroIndex: Int, script: AssScript, selectedIds: Set<Long>, activeId: Long?, host: Host): RunResult {
            val e = engine ?: return RunResult(script, log, error ?: "script not loaded", false)
            if (e.poisoned) return RunResult(script, log, "cancelled: the previous run could not be stopped; reload the script", true)
            return e.runMacro(macroIndex, script, selectedIds, activeId, host)
        }

        /** 请求停止正在运行的宏：progress / debug / text_extents / dialog 等回调处会中断。纯计算死循环无法被打断。 */
        fun cancel() { engine?.cancelled = true }
    }

    // ------------------------------------------------------------------ 运行

    @Volatile
    private var cancelled = false
    private var currentScript: AssScript = AssScript.default()

    private var currentSubs: LuaTable = LuaTable()
    private var currentSelected: LuaTable = LuaTable()
    private var currentActive: LuaValue = LuaValue.NIL
    private fun logSnapshot(): List<String> = synchronized(log) { log.toList() }

    private fun checkCancelled() {
        if (cancelled || host.isCancelled()) { cancelled = false; throw LuaError("cancelled") }
    }

    private fun runMacro(macroIndex: Int, script: AssScript, selectedIds: Set<Long>, activeId: Long?, host: Host): RunResult {
        this.host = host
        cancelled = false
        currentScript = script
        val entry = macros.firstOrNull { it.first.index == macroIndex }
            ?: return RunResult(script, log.toList(), "no macro #${macroIndex + 1} registered", false)
        log.clear()
        val subs = toSubs(script)
        // subs 的前几项是 [Script Info] 与样式：对话行从 1 + info.size + styles.size 开始
        val dialogueOffset = script.info.size + script.styles.size
        fun subsIndexOf(id: Long): Int? = script.events.indexOfFirst { e -> e.id == id }.takeIf { it >= 0 }?.let { it + dialogueOffset + 1 }
        val selected = LuaTable().also { t ->
            var n = 0
            for (id in selectedIds) subsIndexOf(id)?.let { idx -> t.set(++n, LuaValue.valueOf(idx)) }
        }
        val activeIndex = activeId?.let { subsIndexOf(it) }
        val activeLine = activeIndex?.let { subs.get(it) } ?: LuaValue.NIL

        // 宏在独立线程里执行：纯计算死循环无法用协作式中断，只能靠 [Result.cancel] / 超时后强制停止该线程
        val outcome = arrayOfNulls<RunResult>(1)
        val stopped = runWithWatchdog(MACRO_TIMEOUT_MS) {
            try {
                installAegisubApi(script, subs)
                currentSubs = subs
                currentSelected = selected
                currentActive = activeLine
                entry.second.call(subs, selected, activeLine)
                outcome[0] = RunResult(fromSubs(subs, script), logSnapshot(), null, false)
            } catch (e: Throwable) {
                // 被强制停止（ThreadDeath）或栈溢出 / OOM：不写回可能处于中间状态的脚本
                val reason = if (cancelled || host.isCancelled()) "cancelled" else e.luaMessage()
                outcome[0] = RunResult(script, logSnapshot(), reason, reason == "cancelled")
            }
        }
        return outcome[0] ?: RunResult(
            script, logSnapshot(),
            if (stopped) "script did not stop within ${MACRO_TIMEOUT_MS / 1000} s and could not be interrupted" else "cancelled: the script thread could not be stopped; the engine was discarded",
            cancelled,
        )
    }

    /** 强制停止失败过一次的引擎不再复用（线程可能仍在它的 Globals 上运行）。 */
    @Volatile private var poisoned = false

    /**
     * 在独立线程里执行 [body]，等待至多 [timeoutMs]；取消或超时后尝试 Thread.stop()。
     * 返回 true 表示线程确实结束了。停止失败时把引擎标记为 [poisoned]，后续 run() 直接报错而不是再开一个线程。
     */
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
                val stopSupported = runCatching { worker.stop(); true }.getOrDefault(false)
                worker.join(3_000)
                if (worker.isAlive) poisoned = true
                return !worker.isAlive
            }
        }
        // 线程正常结束：把异常交还给调用方（被 Thread.stop 杀掉时的 ThreadDeath 不属于此类）
        failure[0]?.takeUnless { it is ThreadDeath }?.let { throw it }
        return true
    }

    // ------------------------------------------------------------------ aegisub API

    private fun installAegisubApi(script: AssScript, subs: LuaTable) {
        val ag = LuaTable()
        ag.set("register_macro", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val name = args.checkjstring(1)
                val desc = args.optjstring(2, "")
                val fn = args.arg(3)
                macros += Macro(macros.size, name, desc) to fn
                return LuaValue.TRUE
            }
        })
        ag.set("register_filter", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs = LuaValue.NIL
        })
        ag.set("set_undo_point", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.TRUE
        })
        ag.set("cancel", object : ZeroArgFunction() {
            override fun call(): LuaValue = throw LuaError("cancelled")
        })
        ag.set("gettext", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = arg
        })
        ag.set("decode_path", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = arg
        })
        ag.set("getversion", object : ZeroArgFunction() {
            override fun call(): LuaValue = LuaTable.tableOf().also {
                it.setv("major", 3); it.setv("minor", 2); it.setv("micro", 0)
            }
        })

        val progress = LuaTable()
        progress.set("set", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue { checkCancelled(); host.onProgress(arg.toint(), null); return LuaValue.NIL }
        })
        progress.set("task", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue { checkCancelled(); host.onProgress(-1, arg.optjstring("")); return LuaValue.NIL }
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
                // 与桌面一致：第一个参数为日志级别（可省略）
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
                val w = currentScript.getScriptInfo("PlayResX")?.toIntOrNull() ?: 384
                val h = currentScript.getScriptInfo("PlayResY")?.toIntOrNull() ?: 288
                return LuaValue.varargsOf(arrayOf(LuaValue.valueOf(w), LuaValue.valueOf(h)))
            }
        })
        ag.set("project_properties", object : ZeroArgFunction() {
            override fun call(): LuaValue = LuaTable().also { t ->
                t.setv("res_x", currentScript.getScriptInfo("PlayResX")?.toIntOrNull() ?: 384)
                t.setv("res_y", currentScript.getScriptInfo("PlayResY")?.toIntOrNull() ?: 288)
                t.setv("video_file", ""); t.setv("timecodes_file", ""); t.setv("keyframes_file", ""); t.setv("style_directory", "")
            }
        })
        ag.set("frame_from_ms", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf((arg.todouble() * host.fps() / 1000.0).toInt())
        })
        ag.set("ms_from_frame", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf((arg.todouble() * 1000.0 / host.fps()).toInt())
        })
        // 与桌面 Auto4 相同的行级辅助：作用于当前选中的行（无多选时为活动行）
        val eachSelected = { action: (LuaTable) -> Unit ->
            val indices = currentSelected
            if (indices.length() == 0) currentActive?.takeIf { it.istable() }?.let { action(it as LuaTable) }
            else for (i in 1..indices.length()) currentSubs.get(indices.get(i).toint()).takeIf { it.istable() }?.let { action(it as LuaTable) }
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
                    // s2c / c2e：以当前视频帧为起点 / 终点；s / e（或 s2s / e2e）：分别平移起点 / 终点；shift：整体平移
                    val ns: Long = when (mode) {
                        "s2c" -> current ?: throw LuaError("retime: no video position available")
                        "s", "s2s", "shift" -> start + adjustStart
                        else -> start
                    }
                    val ne: Long = when (mode) {
                        "c2e" -> current ?: throw LuaError("retime: no video position available")
                        "e", "e2e", "shift" -> end + (if (args.narg() >= 3) adjustEnd else adjustStart)
                        else -> end
                    }
                    if (mode !in setOf("s2c", "c2e", "s", "e", "s2s", "e2e", "shift")) throw LuaError("retime: unknown mode '$mode'")
                    val newStartMs: Long = ns.coerceAtLeast(0L)
                    val newEndMs: Long = ne.coerceAtLeast(newStartMs)
                    l.setv("start_time", newStartMs)
                    l.setv("end_time", newEndMs)
                    l.setv("duration", newEndMs - newStartMs)
                }
                return LuaValue.NIL
            }
        })
        ag.set("clipboard", LuaTable().also { t ->
            t.set("get", object : ZeroArgFunction() {
                override fun call(): LuaValue = LuaValue.valueOf(host.getClipboard())
            })
            t.set("set", object : OneArgFunction() {
                override fun call(arg: LuaValue): LuaValue { host.setClipboard(arg.optjstring("")); return LuaValue.TRUE }
            })
        })

        ag.set("text_extents", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                checkCancelled()
                val style = args.checktable(1); val text = args.checkstring(2)
                val fontSize = style.get("fontsize").optdouble(40.0)
                val plain = text.optjstring("").replace(Regex("""\{[^}]*\}"""), "")
                    .replace("\\N", " ").replace("\\n", " ").replace("\\h", " ")
                var width = 0.0
                for (ch in plain) {
                    width += when {
                        ch.isWhitespace() -> 0.3
                        ch.code < 0x2000 -> if (ch.isUpperCase()) 0.62 else 0.52
                        ch.code < 0x2E80 -> 0.6
                        else -> 1.0
                    } * fontSize
                }
                val height = fontSize
                host.measureText(
                    style.get("fontname").optjstring(""), fontSize, style.get("bold").toboolean(), style.get("italic").toboolean(),
                    style.get("spacing").optdouble(0.0), plain,
                )?.let { m -> return LuaValue.varargsOf(arrayOf(LuaValue.valueOf(m[0].toInt()), LuaValue.valueOf(m[1].toInt()), LuaValue.valueOf(m[2].toInt()), LuaValue.valueOf(m[3].toInt()))) }
                return LuaValue.varargsOf(arrayOf(LuaValue.valueOf(width.toInt()), LuaValue.valueOf(height.toInt()), LuaValue.valueOf((fontSize * 0.2).toInt()), LuaValue.valueOf((fontSize * 0.1).toInt())))
            }
        })
        // aegisub.util：上游 util.moon 的 Lua 移植（copy / deep_copy / 颜色 / 插值 / 字符串工具）
        val utilModule = try { globals.load(UTIL_LUA, "@aegisub/util.lua").call() } catch (e: LuaError) { LuaTable() }
        ag.set("util", utilModule)
        val unicodeModule = loadUnicodeModule()
        ag.set("unicode", unicodeModule)
        globals.get("package").get("loaded").set("aegisub.unicode", unicodeModule)
        // aegisub.parse_karaoke_data(line)：把一行按 \k/\kf/\ko 拆成从 0 起始的音节表（时间相对于行起点，karaskel 依赖）
        ag.set("parse_karaoke_data", object : OneArgFunction() {
            override fun call(line: LuaValue): LuaValue {
                checkCancelled()
                val lt = line.checktable()
                val text = lt.get("text").checkjstring()
                val kara = LuaTable()
                var cur = newSyllable(0L, "")
                kara.set(0, cur)
                var idx = 0
                var pos = 0
                val blockRe = Regex("""\{[^}]*\}""")
                val kTagRe = Regex("""\\([kK][fo]?)\s*(\d+(?:\.\d+)?)""")
                while (pos < text.length) {
                    val m = blockRe.find(text, pos)
                    val blockStart = m?.range?.first ?: text.length
                    val plain = text.substring(pos, blockStart)
                    if (plain.isNotEmpty()) {
                        cur.setv("text", cur.get("text").optjstring("") + plain)
                        cur.setv("text_stripped", cur.get("text_stripped").optjstring("") + plain)
                    }
                    if (m == null) break
                    val block = m.value
                    val k = kTagRe.find(block)
                    if (k != null) {
                        // 上一个音节在此结束，新音节从该标签开始、时长为 \k 的厘秒数（相对于行起点 0ms）
                        val startMs = cur.get("start_time").optlong(0) + cur.get("duration").optlong(0)
                        cur.setv("end_time", startMs)
                        idx += 1
                        val durMs = ((k.groupValues[2].toDoubleOrNull() ?: 0.0) * 10.0).toLong()
                        cur = newSyllable(startMs, k.groupValues[1])
                        cur.setv("duration", durMs)
                        cur.setv("end_time", startMs + durMs)
                        cur.setv("text", block)
                        kara.set(idx, cur)
                    } else {
                        cur.setv("text", cur.get("text").optjstring("") + block)
                    }
                    pos = m.range.last + 1
                }
                return kara
            }

            private fun newSyllable(startMs: Long, tag: String): LuaTable = LuaTable().also {
                it.setv("start_time", startMs); it.setv("end_time", startMs); it.setv("duration", 0L)
                it.setv("tag", tag); it.setv("text", ""); it.setv("text_stripped", "")
            }
        })

        // dialog.display(config, buttons?, button_ids?) → 按下的按钮（label 或 id 字符串），取消返回 false；
        // 第二个返回值是按控件名索引的结果表（与桌面 Auto4 相同）。同时把值回写到 config 表，方便只读 config 的脚本。
        ag.set("dialog", LuaTable().also { dlg ->
            dlg.set("display", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    checkCancelled()
                    val config = args.checktable(1)
                    val buttonTable = args.arg(2).let { if (it.istable()) it as LuaTable else LuaTable() }
                    val buttons = if (buttonTable.istable() && buttonTable.length() > 0) (1..buttonTable.length()).map { buttonTable.get(it).checkjstring() } else listOf("OK")
                    val idsTable = args.arg(3).let { if (it.istable()) it as LuaTable else null }
                    val ids = if (idsTable != null) (1..idsTable.length()).map { idsTable.get(it).optjstring(null) } else emptyList()
                    val controls = (1..config.length()).map { i -> toControl(config.get(i).checktable()) }
                    val pressed = host.displayDialog(controls, buttons) ?: return LuaValue.FALSE
                    // 回写用户输入：config 表原地更新 + 结果表
                    val results = LuaTable()
                    (1..config.length()).forEach { i ->
                        val c = controls[i - 1]
                        val lv = c.toLuaValue()
                        config.get(i).set("value", lv)
                        if (c.name.isNotEmpty()) results.set(c.name, lv)
                    }
                    val answer = ids.getOrNull(pressed) ?: buttons[pressed.coerceIn(buttons.indices)]
                    return LuaValue.varargsOf(arrayOf(LuaValue.valueOf(answer), results))
                }
            })
        })

        globals.set("aegisub", ag)
        // Auto4 环境里的全局扩展：table.copy / table.copy_deep，以及 require 可用的 aegisub.util
        val tbl = globals.get("table")
        if (tbl.istable()) {
            tbl.set("copy", utilModule.get("copy"))
            tbl.set("copy_deep", utilModule.get("deep_copy"))
        }
        globals.get("package").get("loaded").set("aegisub.util", utilModule)

        // include：只从随包携带的 automation/include 读取，不访问文件系统
        globals.set("include", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                val name = arg.checkjstring()
                val key = "automation_include:$name"
                val loaded = globals.get("package").get("loaded")
                if (loaded.get("$key:loaded").toboolean()) return loaded.get(key)
                val src = loadInclude(name) ?: throw LuaError("include: module '$name' is not available")
                val chunk = globals.load(src, "@$name")
                val result = chunk.call()
                loaded.set(key, result)
                loaded.set("$key:loaded", LuaValue.TRUE)
                return result
            }
        })
    }

    private fun formatLua(args: Varargs): String {
        if (args.narg() == 0) return ""
        val first = args.arg(1)
        if (!first.isstring()) return first.tojstring()
        val fmt = first.tojstring()
        val rest = (2..args.narg()).map { args.arg(it) }
        return try {
            if (rest.isEmpty()) fmt else String.format(fmt.replace("%%", "%%"), *rest.map { luaToJava(it) }.toTypedArray())
        } catch (e: Exception) {
            fmt + " " + rest.joinToString(" ") { it.tojstring() }
        }
    }

    private fun luaToJava(v: LuaValue): Any = when {
        v.isnumber() -> if (v.toint().toDouble() == v.todouble()) v.toint() else v.todouble()
        v.isstring() -> v.tojstring()
        v.isboolean() -> v.toboolean()
        else -> v.tojstring()
    }

    /**
     * Auto4 控件类名 → 内部类型：`label`、`edit`→text、`intedit`→int、`floatedit`→float、`textbox`、`dropdown`、`checkbox`，
     * 以及 `color` / `coloralpha` / `alpha`（值为 `&HBBGGRR&` / `&HAABBGGRR` / `&HAA&` 字符串）。
     */
    private fun toControl(t: LuaTable): LuaDialogControl {
        val kind = when (val raw = t.get("class").optjstring("label")) {
            "edit" -> "text"; "intedit" -> "int"; "floatedit" -> "float"; "coloralpha", "alpha" -> "color"
            else -> raw
        }
        val v = t.get("value")
        val value: Any? = when (kind) {
            "checkbox" -> v.toboolean()
            "int", "float" -> if (v.isnumber()) v.todouble() else v.tojstring().trim().toDoubleOrNull()
            else -> if (v.isnil()) null else v.tojstring()
        }
        val items = t.get("items").let { if (it.istable()) (1..it.length()).map { i -> it.get(i).optjstring("") } else emptyList() }
        return LuaDialogControl(
            name = t.get("name").optjstring(""), kind = kind, label = t.get("label").optjstring(""),
            text = if (t.get("text").isnil()) null else t.get("text").tojstring(),
            value = value,
            min = if (t.get("min").isnumber()) t.get("min").todouble() else null,
            max = if (t.get("max").isnumber()) t.get("max").todouble() else null,
            step = if (t.get("step").isnumber()) t.get("step").todouble() else null,
            items = items, isInteger = kind == "int",
        )
    }

    private fun LuaDialogControl.toLuaValue(): LuaValue = when (kind) {
        "int" -> LuaValue.valueOf((value as? Double ?: value?.toString()?.toDoubleOrNull() ?: 0.0).toInt())
        "float" -> LuaValue.valueOf(value as? Double ?: value?.toString()?.toDoubleOrNull() ?: 0.0)
        "checkbox" -> LuaValue.valueOf(value as? Boolean ?: false)
        else -> LuaValue.valueOf(value?.toString() ?: "")
    }

    /**
     * 纯 Lua 的 UTF-8 实现，替代桌面的 C 模块 `aegisub.unicode`：
     * `len` / `codepoint` / `char` / `chars` / `charwidth` / `to_lower` / `to_upper`。
     */
    private fun loadUnicodeModule(): LuaValue = try {
        globals.load(UNICODE_LUA, "@aegisub/unicode.lua").call()
    } catch (e: LuaError) {
        LuaTable()
    }


    // ------------------------------------------------------------------ subs ⇄ AssScript

    private fun toSubs(script: AssScript): LuaTable {
        val subs = LuaTable()
        var i = 1
        for (info in script.info) {
            val l = LuaTable()
            l.setv("class", "info"); l.setv("key", info.key); l.setv("value", info.value)
            subs.set(i++, l)
        }
        for (st in script.styles) {
            val l = LuaTable()
            l.setv("class", "style"); l.setv("name", st.name); l.setv("fontname", st.font); l.setv("fontsize", st.fontSize)
            l.setv("color1", st.primary.toAssString()); l.setv("color2", st.secondary.toAssString())
            l.setv("color3", st.outline.toAssString()); l.setv("color4", st.shadow.toAssString())
            l.setv("bold", st.bold); l.setv("italic", st.italic); l.setv("underline", st.underline); l.setv("strikeout", st.strikeout)
            l.setv("scale_x", st.scaleX); l.setv("scale_y", st.scaleY); l.setv("spacing", st.spacing); l.setv("angle", st.angle)
            l.setv("borderstyle", st.borderStyle); l.setv("outline", st.outlineWidth); l.setv("shadow", st.shadowWidth)
            l.setv("encoding", st.encoding); l.setv("relative_to", 2)
            l.setv("justifying", AssStyle.assToSsa(st.alignment))
            l.setv("margin_t", st.margins.vertical)
            l.setv("margin_b", st.margins.vertical)
            l.setv("align", st.alignment)
            l.setv("margin_l", st.margins.left); l.setv("margin_r", st.margins.right); l.setv("margin_v", st.margins.vertical)
            subs.set(i++, l)
        }
        for (e in script.events) {
            val l = LuaTable()
            l.setv("class", "dialogue"); l.setv("text", e.text); l.setv("comment", e.comment)
            l.setv("layer", e.layer); l.setv("start_time", e.start.millis); l.setv("end_time", e.end.millis); l.setv("duration", e.end.millis - e.start.millis)
            l.setv("style", e.style); l.setv("actor", e.actor)
            l.setv("margin_l", e.margins.left); l.setv("margin_r", e.margins.right); l.setv("margin_v", e.margins.vertical)
            l.setv("margin_t", e.margins.vertical); l.setv("margin_b", e.margins.vertical)
            l.setv("effect", e.effect)
            subs.set(i++, l)
        }
        installSubsMethods(subs)
        return subs
    }

    /** `subs.insert(pos, line)` / `subs.insert(line)`、`subs.delete(i)`、`subs.delete(i, j)`、`subs.deleterange(i, j)`。 */
    private fun installSubsMethods(subs: LuaTable) {
        // 负数下标赋值 = 在第 |i| 行之前插入（Auto4 约定，karaskel 用它插入 furigana 样式）
        val meta = LuaTable()
        meta.set("__newindex", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val t = args.checktable(1)
                val key = args.arg(2)
                val value = args.arg(3)
                if (key.isnumber() && key.toint() < 0) {
                    val pos = (-key.toint()).coerceIn(1, t.length() + 1)
                    val n = t.length()
                    for (i in n downTo pos) t.rawset(i + 1, t.rawget(i))
                    t.rawset(pos, value)
                } else {
                    t.rawset(key, value)
                }
                return LuaValue.NIL
            }
        })
        subs.setmetatable(meta)
        subs.set("script_resolution", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                var rx = 0; var ry = 0
                for (i in 1..subs.length()) {
                    val l = subs.get(i)
                    if (!l.istable() || l.get("class").optjstring("") != "info") continue
                    when (l.get("key").optjstring("").lowercase()) {
                        "playresx" -> rx = l.get("value").optjstring("").trim().toIntOrNull() ?: rx
                        "playresy" -> ry = l.get("value").optjstring("").trim().toIntOrNull() ?: ry
                    }
                }
                if (rx <= 0) rx = 384
                if (ry <= 0) ry = 288
                return LuaValue.varargsOf(arrayOf(LuaValue.valueOf(rx), LuaValue.valueOf(ry)))
            }
        })
        subs.set("append", object : OneArgFunction() {
            override fun call(line: LuaValue): LuaValue {
                subs.set(subs.length() + 1, line)
                return LuaValue.NIL
            }
        })
        subs.set("insert", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                if (args.narg() == 0) return LuaValue.NIL
                val n = subs.length()
                val (rawPos, startArg) = if (args.narg() >= 2 && args.isnumber(1)) args.toint(1) to 2 else (n + 1) to 1
                val pos = rawPos.coerceIn(1, n + 1)
                val lines = (startArg..args.narg()).map { args.checktable(it) }
                val count = lines.size
                if (count == 0) return LuaValue.NIL
                for (i in n downTo pos) subs.set(i + count, subs.get(i))
                for (j in lines.indices) subs.set(pos + j, lines[j])
                return LuaValue.NIL
            }
        })
        subs.set("delete", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val from = args.checkint(1)
                val to = if (args.isnumber(2)) args.checkint(2) else from
                removeRange(subs, from, to); return LuaValue.NIL
            }
        })
        subs.set("deleterange", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                removeRange(subs, args.checkint(1), args.checkint(2)); return LuaValue.NIL
            }
        })
    }

    private fun removeRange(subs: LuaTable, from: Int, to: Int) {
        val n = subs.length()
        val f = from.coerceIn(1, n + 1); val t = to.coerceIn(f - 1, n)
        val count = (t - f + 1).coerceAtLeast(0)
        if (count == 0) return
        for (i in f..(n - count)) subs.set(i, subs.get(i + count))
        for (i in (n - count + 1)..n) subs.set(i, LuaValue.NIL)
    }

    private fun fromSubs(subs: LuaTable, base: AssScript): AssScript {
        val info = mutableListOf<AssInfo>()
        val styles = mutableListOf<AssStyle>()
        val events = mutableListOf<AssEvent>()
        var id = 0L
        for (i in 1..subs.length()) {
            val v = subs.get(i)
            if (!v.istable()) continue
            val l = v as LuaTable
            when (l.get("class").optjstring("")) {
                "info" -> info += AssInfo(l.get("key").optjstring(""), l.get("value").optjstring(""))
                "style" -> {
                    val name = l.get("name").optjstring("")
                    val existing = base.styles.firstOrNull { it.name == name } ?: AssStyle(name = name)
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
                        // Auto4 的样式字段是 `align`（\an 编号）；旧脚本的 `justifying` 为 SSA 编号
                        alignment = when {
                            l.get("align").isnumber() -> l.get("align").toint()
                            l.get("alignment").isnumber() -> l.get("alignment").toint()
                            l.get("justifying").isnumber() -> AssStyle.ssaToAss(l.get("justifying").toint())
                            else -> existing.alignment
                        },
                        margins = io.github.samgum.aegisub.domain.model.Margins(
                            l.get("margin_l").optint(existing.margins.left),
                            l.get("margin_r").optint(existing.margins.right),
                            l.get("margin_v").optint(existing.margins.vertical),
                        ),
                        encoding = l.get("encoding").optint(existing.encoding),
                    )
                }
                "dialogue" -> events += AssEvent(
                    id = id++, row = events.size,
                    comment = l.get("comment").optboolean(false),
                    layer = l.get("layer").optint(0),
                    start = SubTime.ofMillis(l.get("start_time").optint(0).toLong()),
                    end = SubTime.ofMillis(l.get("end_time").optint(5000).toLong()),
                    style = l.get("style").optjstring("Default"),
                    actor = l.get("actor").optjstring(""),
                    margins = io.github.samgum.aegisub.domain.model.Margins(
                        l.get("margin_l").optint(0), l.get("margin_r").optint(0), l.get("margin_v").optint(0),
                    ),
                    effect = l.get("effect").optjstring(""),
                    text = l.get("text").optjstring(""),
                )
            }
        }
        return base.copy(info = info.toPersistentList(), styles = styles.toPersistentList(), events = events.toPersistentList())
    }

    /** 把 Kotlin 值写进 Lua 表（Boolean / Int / Long / Double / String / null）。 */
    private fun LuaTable.setv(key: String, v: Any?) {
        val lv: LuaValue = when (v) {
            null -> LuaValue.NIL
            is Boolean -> LuaValue.valueOf(v)
            is Int -> LuaValue.valueOf(v)
            is Long -> LuaValue.valueOf(v.toDouble())
            is Double -> LuaValue.valueOf(v)
            else -> LuaValue.valueOf(v.toString())
        }
        set(key, lv)
    }

    private fun parseStyleColor(v: LuaValue, fallback: io.github.samgum.aegisub.domain.model.AssColor) =
        if (v.isstring()) io.github.samgum.aegisub.domain.model.AssColor.parseAssOrNull(v.tojstring()) ?: fallback else fallback
}



