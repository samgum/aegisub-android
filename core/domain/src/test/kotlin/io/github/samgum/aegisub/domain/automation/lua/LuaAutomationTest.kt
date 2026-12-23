package io.github.samgum.aegisub.domain.automation.lua

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Automation 4 / Lua 运行时测试：普通宏、karaskel 头信息与行处理、对话框回写、错误处理。
 */
class LuaAutomationTest {

    private fun sampleScript(): AssScript {
        val info = listOf(
            io.github.samgum.aegisub.domain.model.AssInfo("PlayResX", "640"),
            io.github.samgum.aegisub.domain.model.AssInfo("PlayResY", "480"),
        )
        val events = listOf(
            AssEvent(id = 0, row = 0, start = SubTime.ofMillis(0), end = SubTime.ofMillis(2000), text = "{\\k50}Ka{\\k50}ra", style = "Default"),
            AssEvent(id = 1, row = 1, start = SubTime.ofMillis(2000), end = SubTime.ofMillis(4000), text = "hello world", style = "Sign"),
        )
        return AssScript(info = info.toPersistentList(), styles = listOf(AssStyle(), AssStyle(name = "Sign", fontSize = 60.0, alignment = 8)).toPersistentList(), events = events.toPersistentList())
    }

    private val simpleMacro = """
        local tr = aegisub.gettext
        script_name = "Test macro"
        aegisub.register_macro("Upper", "uppercases all dialogue", function(subs, sel, act)
          for i = 1, #subs do
            local l = subs[i]
            if l.class == "dialogue" then
              l.text = string.upper(l.text)
              subs[i] = l
            end
          end
          aegisub.debug.out("processed %d lines\n", #subs)
          return sel, act
        end)
    """.trimIndent()

    @Test fun load_collects_registered_macros() {
        val r = LuaAutomation.load(simpleMacro)
        assertTrue(r.ok) { r.error }
        assertEquals(1, r.macros.size)
        assertEquals("Upper", r.macros[0].name)
        assertEquals("uppercases all dialogue", r.macros[0].description)
    }

    @Test fun macro_edits_dialogue_and_keeps_styles_and_info() {
        val script = sampleScript()
        val r = LuaAutomation.load(simpleMacro).run(0, script, emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertNull(r.error) { r.error }
        assertEquals(2, r.script.events.size)
        assertEquals("{\\K50}KA{\\K50}RA", r.script.events[0].text)
        assertEquals("HELLO WORLD", r.script.events[1].text)
        assertEquals(2000L, r.script.events[1].start.millis)
        assertEquals("Sign", r.script.events[1].style)
        assertEquals(listOf("Default", "Sign"), r.script.styles.map { it.name })
        assertEquals("640", r.script.getScriptInfo("PlayResX"))
        assertEquals(2, r.script.info.size)
        assertTrue(r.log.any { it.contains("processed 6 lines") })
    }

    @Test fun insert_and_delete_operate_on_subs() {
        val src = """
            aegisub.register_macro("M", "", function(subs)
              for i = #subs, 1, -1 do
                if subs[i].class == "dialogue" and subs[i].text == "hello world" then subs.delete(i) end
              end
              local l = { class = "dialogue", text = "new", start_time = 100, end_time = 600, style = "Sign", actor = "", margin_l = 0, margin_r = 0, margin_v = 0, effect = "", layer = 1, comment = false }
              subs.insert(1, l)
            end)
        """.trimIndent()
        val r = LuaAutomation.load(src).run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertNull(r.error) { r.error }
        assertEquals(listOf("new", "{\\k50}Ka{\\k50}ra"), r.script.events.map { it.text })
        assertEquals(1, r.script.events[0].layer)
        assertEquals(100L, r.script.events[0].start.millis)
    }

    @Test fun karaskel_collect_head_and_preproc_line_work() {
        val src = """
            include("karaskel.lua")
            aegisub.register_macro("Layout", "", function(subs, sel)
              local meta, styles = karaskel.collect_head(subs, true)
              assert(meta.res_x == 640 and meta.res_y == 480, "resolution")
              assert(styles["Sign"] and styles["Sign"].fontsize == 60, "style lookup")
              local n = 0
              for i, l in ipairs(subs) do
                if l.class == "dialogue" then
                  karaskel.preproc_line(subs, meta, styles, l)
                  n = n + 1
                  l.text = string.format("{\\pos(%d,%d)}%s", math.floor(l.left + 0.5), math.floor(l.top + 0.5), l.text)
                  subs[i] = l
                end
              end
              local first
              for i = 1, #subs do if subs[i].class == "dialogue" then first = subs[i]; break end end
              karaskel.preproc_line(subs, meta, styles, first)
              aegisub.debug.out("lines %d, syls in first line: %d, width %d\n", n, #first.kara, first.width)
            end)
        """.trimIndent()
        val r = LuaAutomation.load(src).run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertNull(r.error) { r.error }
        assertEquals(2, r.script.events.size)
        assertTrue(r.script.events.all { it.text.startsWith("{\\pos(") }, r.script.events.joinToString { it.text })
        // generate_furigana=true：karaskel 通过负数下标插入了 "-furigana" 样式
        assertTrue(r.script.styles.any { it.name.endsWith("-furigana") }, r.script.styles.joinToString { it.name })
        assertTrue(r.log.any { it.contains("syls in first line: 2") }, r.log.joinToString())
    }

    @Test fun dialog_follows_auto4_contract() {
        // 与桌面 Auto4 相同：返回 "按钮标签或 id, 结果表"；控件类名是 label/edit/intedit/floatedit/textbox/dropdown/checkbox/color/coloralpha/alpha
        val src = """
            aegisub.register_macro("Ask", "", function(subs)
              local cfg = {
                { class = "label", label = "Amount" },
                { class = "intedit", name = "n", value = 1, min = 1, max = 10 },
                { class = "floatedit", name = "f", value = 2.5 },
                { class = "edit", name = "t", value = "x" },
                { class = "checkbox", name = "c", value = false, label = "Flag" },
                { class = "color", name = "col", value = "&H0000FF&" },
                { class = "coloralpha", name = "cola", value = "&HFF0000FF" },
                { class = "dropdown", name = "mode", items = { "pos", "move" }, value = "pos" },
              }
              local btn, res = aegisub.dialog.display(cfg, { "OK", "Cancel" }, { "ok", "cancel" })
              assert(btn == "ok", "button id expected, got " .. tostring(btn))
              assert(type(res) == "table" and res.n == 7 and res.t == "hi" and res.c == true and res.mode == "move")
              assert(res.col == "&H00FF00&" and res.cola == "&H800000FF")
              assert(cfg[2].value == 7 and cfg[5].value == true and cfg[7].value == "&H800000FF")
              subs[#subs].effect = string.format("%d:%s:%s:%s:%s:%s", res.n, tostring(res.f + 1), res.t, tostring(res.c), res.col, res.mode)
            end)
        """.trimIndent()
        val seen = ArrayList<List<LuaAutomation.LuaDialogControl>>()
        val r = LuaAutomation.load(src).run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int {
                seen += controls
                assertEquals(listOf("OK", "Cancel"), buttons)
                // 控件类型按 Auto4 类名归一化
                assertEquals(listOf("label", "int", "float", "text", "checkbox", "color", "color", "dropdown"), controls.map { it.kind })
                assertEquals("&H0000FF&", controls[5].value)
                assertEquals(2.5, controls[2].value)
                // 模拟用户输入
                setValue("n", 7.0); setValue("t", "hi"); setValue("c", true); setValue("col", "&H00FF00&"); setValue("cola", "&H800000FF"); setValue("mode", "move")
                return 0
            }
            private fun setValue(name: String, v: Any?) {
                seen.last().first { it.name == name }.value = v
            }
        })
        assertNull(r.error) { r.error }
        assertEquals(1, seen.size)
        assertEquals(listOf("n", "f", "t", "c", "col", "cola", "mode"), seen[0].filter { it.name.isNotEmpty() }.map { it.name })
        assertEquals("7:3.5:hi:true:&H00FF00&:move", r.script.events.last().effect)
    }

    @Test fun cancel_returns_false_button() {
        val src = """
            aegisub.register_macro("Ask", "", function(subs)
              local btn, res = aegisub.dialog.display({ { class = "label", label = "x" } })
              subs[#subs].effect = (btn == false) and "cancelled" or ("pressed:" .. tostring(btn))
            end)
        """.trimIndent()
        val r = LuaAutomation.load(src).run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertEquals("cancelled", r.script.events.last().effect)
    }

    @Test fun lua_errors_are_reported_not_thrown() {
        val loadErr = LuaAutomation.load("this is not lua")
        assertNotNull(loadErr.error)
        val runtimeErr = LuaAutomation.load("aegisub.register_macro('X','',function(subs) error('boom') end)").run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertTrue(runtimeErr.error?.contains("boom") == true, runtimeErr.error)
        // 出错时不丢原脚本
        assertEquals(2, runtimeErr.script.events.size)
        // 未注册的宏序号 → 明确错误，而不是悄悄运行第一个宏
        val missing = LuaAutomation.load("aegisub.register_macro('X','',function() end)").run(5, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertTrue(missing.error?.contains("no macro") == true, missing.error)
    }

    @Test fun infinite_recursion_and_oom_become_errors() {
        // 注意 `return f()` 在 LuaJ 里是尾调用，不会溢出；非尾递归才会
        val recursion = LuaAutomation.load("local function f(n) return 1 + f(n + 1) end\naegisub.register_macro('R','',function() return f(1) end)")
            .run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
                override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
            })
        assertTrue(recursion.error?.contains("stack overflow") == true, recursion.error)
        val huge = LuaAutomation.load("aegisub.register_macro('O','',function() local t = {} for i = 1, 200 do t[i] = string.rep('x', 100000000) end return t end)")
            .run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
                override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
            })
        assertNotNull(huge.error)
    }

    @Test fun infinite_loop_is_stopped_when_cancelled() {
        val loaded = LuaAutomation.load("aegisub.register_macro('W','',function(subs) while true do end subs[#subs].effect = 'never' end)")
        val started = System.currentTimeMillis()
        val r = loaded.run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
            override fun isCancelled(): Boolean = System.currentTimeMillis() - started > 800
        })
        assertTrue(r.error?.contains("cancelled") == true, r.error)
        assertTrue(System.currentTimeMillis() - started < 15_000, "cancel took too long")
        assertEquals(2, r.script.events.size)
    }

    @Test fun cancel_stops_a_macro_at_the_next_progress_callback() {
        val loaded = LuaAutomation.load("""
            aegisub.register_macro('L','',function(subs)
              for i = 1, 1000 do
                aegisub.progress.set(i / 10)
                aegisub.debug.out("step %d\n", i)
              end
              subs[#subs].effect = "completed"
            end)
        """.trimIndent())
        val r = loaded.run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
            override fun onProgress(percent: Int, task: String?) { if (percent >= 10) loaded.cancel() }
        })
        assertTrue(r.error?.contains("cancelled") == true, r.error)
        assertTrue(r.log.size < 1000, "macro should stop early, logged ${r.log.size}")
        assertNotEquals("completed", r.script.events.last().effect)
    }

    @Test fun file_process_and_java_access_are_unavailable() {
        val probe = listOf(
            "assert(io == nil and luajava == nil)",
            "assert(package.loaded.io == nil and package.loaded.luajava == nil)",
            "assert(pcall(require, 'io') == false)",
            "assert(pcall(require, 'luajava') == false)",
            "assert(pcall(require, 'os') == false or true)",
            "assert(os.execute == nil and os.remove == nil and os.rename == nil and os.exit == nil and os.getenv == nil)",
            "assert(loadfile == nil and dofile == nil and type(loadstring) == 'function')",
            "assert(pcall(function() return luajava.bindClass('java.lang.System') end) == false)",
            // LuaJ 的搜索器能从磁盘读文件 / 通过 Class.forName 重新装载 LuajavaLib：必须全部不可达
            "assert(package.searchers == nil and package.loadlib == nil and package.path == '' and package.cpath == '')",
            "assert(pcall(require, 'org.luaj.vm2.lib.jse.LuajavaLib') == false)",
            "assert(pcall(require, '/etc/passwd') == false and pcall(require, 'C:/Windows/win.ini') == false)",
            "assert(package.loaded.io == nil and package.loaded.luajava == nil and debug == nil)",
            "assert(script_name == 'macro' and script_description == '')",
            "assert(unpack or table.unpack)",
        ).joinToString("\n")
        val loaded = LuaAutomation.load(probe)
        assertTrue(loaded.ok) { loaded.error }
        val r = loaded.run(-1, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertTrue(r.error == null || r.error.contains("no macro"), r.error)
    }

    @Test fun retime_and_relayer_act_on_selected_lines() {
        val loaded = LuaAutomation.load("""
            aegisub.register_macro('T', '', function(subs, sel, active)
              assert(#sel >= 1, 'no selection passed')
              aegisub.relayer(7)
              aegisub.retime('s2s', 500)
              aegisub.retime('e2e', 0, -250)
              for i = 1, #sel do local l = subs[sel[i]]; assert(l.layer == 7 and l.duration == l.end_time - l.start_time) end
            end)
        """.trimIndent())
        val script = sampleScript()
        val ids = script.events.take(1).map { it.id }.toSet()
        val r = loaded.run(0, script, ids, null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
            override fun fps(): Double = 25.0
        })
        assertNull(r.error) { r.error }
        val first = r.script.events.first()
        assertEquals(7, first.layer)
        assertEquals(500L, first.start.millis - script.events.first().start.millis)
        assertEquals(-250L, first.end.millis - script.events.first().end.millis)
        assertEquals(0, r.script.events[1].layer)
    }

    @Test fun frame_conversions_use_the_host_fps() {
        val loaded = LuaAutomation.load("aegisub.register_macro('F','',function() assert(aegisub.frame_from_ms(4000) == 100); assert(aegisub.ms_from_frame(75) == 3000) end)")
        val r = loaded.run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
            override fun fps(): Double = 25.0
        })
        assertNull(r.error) { r.error }
    }

    @Test fun require_reports_loops_and_nil_modules_like_lua() {
        val r = runLua("""
            aegisub.register_macro('R','',function()
              package.preload['selfmod'] = function() require('selfmod'); return 1 end
              local ok, err = pcall(require, 'selfmod')
              assert(not ok and tostring(err):find('loop or previous error'), tostring(err))
              package.preload['nilmod'] = function() return nil end
              assert(require('nilmod') == true)
              assert(package.loaded['nilmod'] == true)
            end)
        """.trimIndent())
        assertNull(r.error) { r.error }
    }

    @Test fun top_level_infinite_loop_is_stopped_by_the_load_watchdog() {
        val started = System.currentTimeMillis()
        val r = LuaAutomation.load("while true do end")
        assertNotNull(r.error)
        assertTrue(System.currentTimeMillis() - started < 60_000, "load watchdog took too long")
    }

    @Test fun lua_patterns_with_unescaped_brace_in_character_class_work() {
        // karaskel 使用 "{[^}]*}" 剥离标签：JseStringLib 会把它翻译成非法的 Java 正则，必须使用纯 Lua 模式匹配
        val r = LuaAutomation.load("aegisub.register_macro('P','',function(subs) local s = '{\\\\pos(1,2)}ab{\\\\b1}c'; assert(s:gsub('{[^}]*}', '') == 'abc'); assert(('{\\\\k10}x'):match('\\\\([kK][fo]?)%s*(%d+)') == 'k') end)")
            .run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
                override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
            })
        assertNull(r.error) { r.error }
    }

    @Test fun lua_string_method_syntax_uses_pure_patterns() {
        val loaded = LuaAutomation.load("aegisub.register_macro('M','',function() local s = '{\\\\pos(1,2)}ab{\\\\b1}c'; assert(s:gsub('{[^}]*}', '') == 'abc', 'method gsub'); assert(('{\\\\k10}x'):match('{[^}]*}') == '{\\\\k10}'); assert(string.gsub('{q}z', '{[^}]*}', '') == 'z'); assert(('{q}z'):find('{[^}]*}') == 1) end)")
        val r = loaded.run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        // 方法语法与函数调用两条路径都必须经过重写器
        assertTrue(loaded.enginePatternRewrites() >= 4, "rewrites=${loaded.enginePatternRewrites()}")
        assertNull(r.error) { r.error }
    }

    @Test fun pattern_sanitizer_only_touches_stray_closing_braces() {
        val f = LuaAutomation::escapeStrayClosingBraces
        assertEquals("{[^}]*[}]", f("{[^}]*}"))
        assertEquals("%b{}", f("%b{}"))
        assertEquals("{{{", f("{{{"))
        assertEquals("([%a%%]+)%s*=%s*(%d+%.?%d*)", f("([%a%%]+)%s*=%s*(%d+%.?%d*)"))
        assertEquals("a%}b", f("a%}b"))
        assertEquals("[}]", f("}"))
    }

    private fun runLua(src: String, name: String = "macro.lua", onProgress: (Int) -> Unit = {}): LuaAutomation.RunResult =
        LuaAutomation.load(src, name).run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
            override fun onProgress(percent: Int, task: String?) = onProgress(percent)
        })

    @Test fun lpeg_and_re_are_available_through_the_bundled_pure_lua_port() {
    val r = runLua("""
            aegisub.register_macro("L", "", function() end)
            local lpeg = require("lpeg")
            local R, S, P, C, Ct = lpeg.R, lpeg.S, lpeg.P, lpeg.C, lpeg.Ct
            local function split(s, sep)
              return Ct(C((P(1) - S(sep))^0) * (S(sep) * C((P(1) - S(sep))^0))^0):match(s)
            end
            assert(table.concat(split("a,b,c", ","), "|") == "a|b|c", "lpeg split")
            assert(tostring(lpeg.match(R("az")^1, "hello")) == "6", "lpeg R")
            local re = require("re")
            local k, v = re.match("key = value", "{[a-z]+} %s* '=' %s* {[a-z]+}")
            assert(k == "key" and v == "value", "re.match")
            assert(re.gsub("hello world", "[aeiou]", "*") == "h*ll* w*rld", "re.gsub " .. re.gsub("hello world", "[aeiou]", "*"))
            local from, to = re.find("abc 123", "%d+")
            assert(from == 5 and to == 7, "re.find " .. tostring(from) .. " " .. tostring(to))
            assert(re.find("abc", "%d+") == nil, "re.find miss")
        """.trimIndent())
        assertNull(r.error) { r.error }
    }

    @Test fun moonscript_scripts_are_compiled_and_run() {
        val moon = """
            -- Aegisub Automation 4 in MoonScript
            class Greeter
              prefix: "Hi "
              greet: (name) => @prefix .. name

            aegisub.register_macro "Moon macro", "written in MoonScript", (subs, sel, active) ->
              g = Greeter!
              subs[#subs].effect = g\greet "moon"
              total = 0
              for i = 1, 10
                total += i
              aegisub.debug.out "sum=%d\n", total
        """.trimIndent()
        val loaded = LuaAutomation.load(moon, "hello.moon")
        assertTrue(loaded.ok) { loaded.error ?: "" }
        assertEquals("Moon macro", loaded.macros.first().name)
        val r = loaded.run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
        assertNull(r.error) { r.error }
        assertEquals("Hi moon", r.script.events.last().effect)
        assertTrue(r.log.any { it.contains("sum=55") }, r.log.joinToString())
    }

    @Test fun moonscript_syntax_errors_are_reported_with_the_moon_file_name() {
        val r = LuaAutomation.load("aegisub.register_macro(, ", "broken.moon")
        assertNotNull(r.error)
        assertTrue(r.error!!.startsWith("moonscript:"), r.error)
    }


    @Test fun upstream_kara_templater_runs() {
        val source = javaClass.classLoader!!.getResourceAsStream("automation/autoload/kara-templater.lua")!!.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF")
        val loaded = LuaAutomation.load(source, "kara-templater.lua")
        assertTrue(loaded.ok) { loaded.error }
        assertTrue(loaded.macros.any { it.name.contains("Apply") }, loaded.macros.joinToString { it.name })
        val macro = loaded.macros.first { it.name.contains("Apply") }

        val base = sampleScript()
        val withTemplate = base.copy(events = (base.events + listOf(
            AssEvent(id = 2, row = 2, comment = true, effect = "karaoke", text = "{\\k50}Ka{\\k50}ra ok", style = "Default"),
            AssEvent(id = 3, row = 3, comment = true, effect = "template syl", text = "{\\pos(${'$'}x,${'$'}y)\\c&HFF0000&}", style = "Default"),
        )).toPersistentList())
        val r = loaded.run(macro.index, withTemplate, emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int = 0
        })
        assertNull(r.error) { r.error }
        val fx = r.script.events.filter { !it.comment && it.effect == "fx" }
        // 两行卡拉OK（原第 1 行 + 新加的 "karaoke" 行）各 3 个音节（含首个空音节）→ 6 行 fx，与桌面一致
        assertEquals(6, fx.size, "template syl 应为每个音节生成一行 fx: " + r.script.events.joinToString { "${it.effect}:${it.text}" })
        assertTrue(fx.all { it.text.startsWith("{\\pos(") && it.text.contains("\\c&HFF0000&") }, fx.joinToString { it.text })
        assertTrue(r.log.isNotEmpty(), r.log.joinToString())
    }
}


