package io.github.samgum.aegisub.domain.automation.lua

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.AssInfo
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import org.luaj.vm2.Globals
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
import org.luaj.vm2.lib.jse.JsePlatform

/**
 * Automation 4 / Lua 脚本运行时（基于纯 Java 的 LuaJ 3.0，无需 LuaJIT 或 NDK）。
 *
 * 提供 Aegisub Auto4 的 `aegisub.*` API 子集，以及 `subs` 这条按 1 起始索引的行集合：
 * - `aegisub.register_macro(name, description, fn[, validation])`、`aegisub.progress.*`、`aegisub.debug.out`
 * - `aegisub.dialog.display(config)`：把 `label/int/float/text/textbox/dropdown/checkbox/color/coloralpha` 控件
 *   交给宿主 UI 渲染（见 [LuaAutomationHost.displayDialog]），并把用户的输入回写到 config 表
 * - `aegisub.text_extents(style, text)`：没有字体引擎，用字宽估算（CJK 1em，ASCII 约 0.55em）
 * - `aegisub.video_size()`、`aegisub.project_properties()`、`aegisub.gettext`、`aegisub.set_undo_point`
 * - `include("karaskel.lua")` 等：随包携带上游 Aegisub 的 `automation/include` 库（BSD）
 *
 * `subs[i]` 返回一个普通的 Lua 表（字段与 Auto4 相同）；脚本结束后按表里的值重建脚本，
 * 因此脚本必须把修改后的表写回 `subs[i] = line`（与桌面一致）。`subs.insert / delete / deleterange` 直接操作该表。
 *
 * 不支持：`aegisub.ffi`、`re`（需要 lpeg）、`io`/`os` 文件系统操作、MoonScript。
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
    private val log = mutableListOf<String>()
    private var host: Host = object : Host {
        override fun displayDialog(controls: List<LuaDialogControl>, buttons: List<String>): Int? = null
    }

    companion object {
    /** 把 Lua 模式中字符类 `[...]` 之外、未被 `%` 转义的 `}` 改写为 `%}`。 */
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
                c == '[' && !inClass -> { inClass = true; sb.append(c) }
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
            function M.charwidth(ch)
                local b = ch:byte(1)
                if not b then return 0 end
                local l = u8len(b)
                if l == 1 then return (b >= 0x20 and b ~= 0x7F) and 1 or 0 end
                if l == 2 then return 1 end
                return 2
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
                if (stream != null) return stream.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF")
            }
            return null
        }

        /** 编译并执行脚本的顶层代码，收集注册的宏。失败时 [error] 为 Lua 错误信息。 */
        fun load(source: String, scriptName: String = "macro.lua"): Result {
            val engine = LuaAutomation(JsePlatform.standardGlobals(), scriptName)
            return try {
                engine.usePureStringPatterns()
                // 顶层代码就会调用 aegisub.register_macro / include，所以 API 必须在加载前可用
                engine.installAegisubApi(AssScript.default(), LuaTable())
                engine.globals.load(source, scriptName).call()
                Result(engine.macros.map { it.first }, null, engine, engine.log.toList())
            } catch (e: LuaError) {
                Result(emptyList(), e.message ?: e.toString(), null, engine.log.toList())
            }
        }

    }

    /** [load] 的结果：宏列表，或错误。 */
    class Result(val macros: List<Macro>, val error: String?, private val engine: LuaAutomation?, val log: List<String>) {
        internal fun enginePatternRewrites(): Int = engine?.patternRewrites ?: -1
        val ok: Boolean get() = error == null
        fun run(macroIndex: Int, script: AssScript, selectedIds: Set<Long>, activeId: Long?, host: Host): RunResult {
            val e = engine ?: return RunResult(script, log, error ?: "script not loaded", false)
            return e.runMacro(macroIndex, script, selectedIds, activeId, host)
        }
    }

    // ------------------------------------------------------------------ 运行

    private fun runMacro(macroIndex: Int, script: AssScript, selectedIds: Set<Long>, activeId: Long?, host: Host): RunResult {
        this.host = host
        val entry = macros.firstOrNull { it.first.index == macroIndex } ?: macros.firstOrNull()
            ?: return RunResult(script, log.toList(), "no macro registered", false)
        log.clear()
        val subs = toSubs(script)
        val selected = LuaTable().also { t -> selectedIds.forEachIndexed { i, id -> script.events.indexOfFirst { e -> e.id == id }.takeIf { it >= 0 }?.let { t.set(i + 1, LuaValue.valueOf(it + 1)) } } }
        val activeIndex = activeId?.let { id -> script.events.indexOfFirst { e -> e.id == id } }?.takeIf { it >= 0 }?.plus(1)
        val activeLine = activeIndex?.let { subs.get(it) } ?: LuaValue.NIL
        return try {
            installAegisubApi(script, subs)
            entry.second.call(subs, selected, activeLine)
            RunResult(fromSubs(subs, script), log.toList(), null, host.isCancelled())
        } catch (e: LuaError) {
            RunResult(fromSubs(subs, script), log.toList(), e.message ?: e.toString(), false)
        }
    }

    // ------------------------------------------------------------------ 基础库（禁用文件系统 / 进程）

    init {
        // 手机上没有桌面 Aegisub 的文件系统语义；io/os 的写操作一律不可用，避免脚本误删用户文件
        globals.set("io", LuaValue.NIL)
        globals.get("os").let { os -> if (os.istable()) { os.set("execute", LuaValue.NIL); os.set("remove", LuaValue.NIL); os.set("rename", LuaValue.NIL); os.set("exit", LuaValue.NIL); os.set("getenv", LuaValue.NIL); os.set("tmpname", LuaValue.NIL) } }
        globals.set("dofile", LuaValue.NIL)
        globals.set("loadfile", LuaValue.NIL)
        globals.set("loadstring", LuaValue.NIL)
    }

    /**
     * JsePlatform 的 `string.find/gsub/match` 把 Lua 模式翻译成 java.util.regex，
     * 像 `[^}]` 这种在 Lua 里合法、在 Java 正则里非法的写法会直接抛 PatternSyntaxException
     * （上游 karaskel 就用了它）。改用 LuaJ 的纯 Java 模式匹配实现，语义与 Lua 一致。
     */
    private fun usePureStringPatterns() {
        // LuaJ 3.0.1 的 string.find/gmatch/gsub/match 都建立在 java.util.regex 之上，且把 Lua 模式里的 `}`
        // 原样留给 Java 正则。OpenJDK 容忍多余的 `}`，Android 的 ICU 正则却直接报 PatternSyntaxException，
        // 所以上游 karaskel 的 "{[^}]*}" 在手机上会炸。这里给四个函数包一层：把字符类之外未转义的 `}` 改写成 `%}`。
        // 字符串方法的元表也指向同一个 string 表，方法语法 s:gsub(...) 走的是同一批函数
        val stringTable = globals.get("string")
        if (!stringTable.istable()) return
        for (name in listOf("find", "gmatch", "gsub", "match")) {
            val original = stringTable.get(name)
            if (!original.isfunction()) continue
            stringTable.set(name, object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    if (args.narg() >= 2 && args.isstring(1) && args.isstring(2)) {
                        val pattern = args.checkjstring(2)
                        val fixed = escapeStrayClosingBraces(pattern)
                        if (fixed != pattern) {
                            patternRewrites++
                            val copy = arrayOfNulls<LuaValue>(args.narg())
                            for (i in 0 until args.narg()) copy[i] = args.arg(i + 1)
                            copy[1] = LuaValue.valueOf(fixed)
                            return original.invoke(LuaValue.varargsOf(copy.filterNotNull().toTypedArray()))
                        }
                    }
                    return original.invoke(args)
                }
            })
        }
        // 方法语法 s:gsub(...) 通过 LuaString 的元表查函数，而不是全局 string 表：两张表都要替换
        runCatching {
            val metaIndex = org.luaj.vm2.LuaString.s_metatable.get(LuaValue.INDEX)
            if (metaIndex.istable() && !metaIndex.raweq(stringTable)) {
                for (name in listOf("find", "gmatch", "gsub", "match")) stringTable.get(name)?.let { metaIndex.set(name, it) }
            }
            org.luaj.vm2.LuaString.s_metatable.set(LuaValue.INDEX, stringTable)
        }
    }

    /** 被重写过的模式数量（测试用，用来确认方法语法也经过了包装）。 */
    internal var patternRewrites = 0
        private set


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
            override fun call(arg: LuaValue): LuaValue { host.onProgress(arg.toint(), null); return LuaValue.NIL }
        })
        progress.set("task", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue { host.onProgress(-1, arg.optjstring("")); return LuaValue.NIL }
        })
        progress.set("title", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.NIL
        })
        progress.set("is_cancelled", object : ZeroArgFunction() {
            override fun call(): LuaValue = if (host.isCancelled()) LuaValue.TRUE else LuaValue.FALSE
        })
        ag.set("progress", progress)

        val debug = LuaTable()
        debug.set("out", object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                // 与桌面一致：第一个参数为日志级别（可省略）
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
                val w = script.getScriptInfo("PlayResX")?.toIntOrNull() ?: 384
                val h = script.getScriptInfo("PlayResY")?.toIntOrNull() ?: 288
                return LuaValue.varargsOf(arrayOf(LuaValue.valueOf(w), LuaValue.valueOf(h)))
            }
        })
        ag.set("project_properties", object : ZeroArgFunction() {
            override fun call(): LuaValue = LuaTable().also { t ->
                t.setv("res_x", script.getScriptInfo("PlayResX")?.toIntOrNull() ?: 384)
                t.setv("res_y", script.getScriptInfo("PlayResY")?.toIntOrNull() ?: 288)
                t.setv("video_file", ""); t.setv("timecodes_file", ""); t.setv("keyframes_file", ""); t.setv("style_directory", "")
            }
        })
        ag.set("frame_from_ms", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf((arg.todouble() * 23.976 / 1000.0).toInt())
        })
        ag.set("ms_from_frame", object : OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf((arg.todouble() * 1000.0 / 23.976).toInt())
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
                return LuaValue.varargsOf(arrayOf(LuaValue.valueOf(width.toInt()), LuaValue.valueOf(height.toInt()), LuaValue.valueOf((fontSize * 0.2).toInt()), LuaValue.valueOf((fontSize * 0.1).toInt())))
            }
        })
        // aegisub.util：上游 util.moon 的 Lua 移植（copy / deep_copy / 颜色 / 插值 / 字符串工具）
        val utilModule = try { globals.load(UTIL_LUA, "@aegisub/util.lua").call() } catch (e: LuaError) { LuaTable() }
        ag.set("util", utilModule)
        val unicodeModule = loadUnicodeModule()
        ag.set("unicode", unicodeModule)
        globals.get("package").get("loaded").set("aegisub.unicode", unicodeModule)
        // aegisub.parse_karaoke_data(line)：把一行按 \k/\kf/\ko 拆成从 0 起始的音节表（karaskel 依赖）
        ag.set("parse_karaoke_data", object : OneArgFunction() {
            override fun call(line: LuaValue): LuaValue {
                val lt = line.checktable()
                val text = lt.get("text").checkjstring()
                val startTime = lt.get("start_time").optlong(0)
                val kara = LuaTable()
                var cur = newSyllable(startTime)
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
                    cur.setv("text", cur.get("text").optjstring("") + block)
                    val k = kTagRe.find(block)
                    if (k != null) {
                        // 上一个音节在此结束，新音节从该标签开始、时长为 \k 的厘秒数
                        val startMs = cur.get("start_time").optlong(0) + cur.get("duration").optlong(0)
                        cur.setv("end_time", startMs)
                        idx += 1
                        val durMs = ((k.groupValues[2].toDoubleOrNull() ?: 0.0) * 10.0).toLong()
                        cur = newSyllable(startMs)
                        cur.setv("duration", durMs)
                        cur.setv("end_time", startMs + durMs)
                        cur.setv("text", block)
                        kara.set(idx, cur)
                    }
                    pos = m.range.last + 1
                }
                return kara
            }

            private fun newSyllable(startMs: Long): LuaTable = LuaTable().also {
                it.setv("start_time", startMs); it.setv("end_time", startMs); it.setv("duration", 0L)
                it.setv("text", ""); it.setv("text_stripped", "")
            }
        })

        // dialog.display(config, buttons?, button_ids?) → 按下的按钮序号；取消返回 nil
        ag.set("dialog", LuaTable().also { dlg ->
            dlg.set("display", object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val config = args.checktable(1)
                    val buttons = if (args.istable(2)) (1..args.checktable(2).length()).map { args.checktable(2).get(it).checkjstring() } else listOf("OK")
                    val controls = (1..config.length()).map { i -> toControl(config.get(i).checktable()) }
                    val pressed = host.displayDialog(controls, buttons) ?: return LuaValue.NIL
                    // 回写用户输入
                    (1..config.length()).forEach { i -> config.get(i).set("value", controls[i - 1].let { c -> if (c.isInteger) LuaValue.valueOf((c.value as? Double ?: 0.0).toInt()) else when (val v = c.value) { is Double -> LuaValue.valueOf(v); is Boolean -> LuaValue.valueOf(v); else -> LuaValue.valueOf(v?.toString() ?: "") } }) }
                    return LuaValue.valueOf(pressed)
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
                val loaded = globals.get("package").get("loaded").get(key)
                if (loaded != null && loaded.isboolean() && loaded.toboolean()) return loaded
                val src = loadInclude(name) ?: throw LuaError("include: module '$name' is not available")
                val chunk = globals.load(src, "@$name")
                val result = chunk.call()
                globals.get("package").get("loaded").set(key, result)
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

    private fun toControl(t: LuaTable): LuaDialogControl {
        val kind = t.get("class").optjstring("label")
        val value = t.get("value").let { v -> when { v.isnil() -> null; v.isnumber() -> v.todouble(); v.isboolean() -> v.toboolean(); else -> v.tojstring() } }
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
            l.setv("layer", e.layer); l.setv("start_time", e.start.millis); l.setv("end_time", e.end.millis)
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
                val (pos, line) = if (args.narg() >= 2 && args.isnumber(1)) args.toint(1) to args.checktable(2) else subs.length() + 1 to args.checktable(1)
                val n = subs.length()
                for (i in n downTo pos) subs.set(i + 1, subs.get(i))
                subs.set(pos, line)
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
                        alignment = if (l.get("alignment").isnumber()) l.get("alignment").toint() else if (l.get("justifying").isnumber()) AssStyle.ssaToAss(l.get("justizing").toint()) else existing.alignment,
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





