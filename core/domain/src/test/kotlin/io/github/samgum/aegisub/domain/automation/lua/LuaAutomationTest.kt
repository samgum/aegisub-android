package io.github.samgum.aegisub.domain.automation.lua

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.time.SubTime
import kotlinx.collections.immutable.toPersistentList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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

    @Test fun dialog_values_are_written_back() {
        val src = """
            aegisub.register_macro("Ask", "", function(subs)
              local cfg = {
                { class = "label", label = "Amount" },
                { class = "int", name = "n", value = 1, min = 1, max = 10 },
                { class = "text", name = "t", value = "x" },
                { class = "checkbox", name = "c", value = false, label = "Flag" },
              }
              local btn = aegisub.dialog.display(cfg, { "OK", "Cancel" })
              if btn == 0 then
                subs[#subs].effect = cfg[2].value .. ":" .. cfg[3].value .. ":" .. tostring(cfg[4].value)
              end
            end)
        """.trimIndent()
        val seen = ArrayList<List<LuaAutomation.LuaDialogControl>>()
        val r = LuaAutomation.load(src).run(0, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int {
                seen += controls
                assertEquals(listOf("OK", "Cancel"), buttons)
                // 模拟用户输入：宿主在控件对象上直接改值
                setValue("n", 7.0); setValue("t", "hi"); setValue("c", true)
                return 0
            }
            private fun setValue(name: String, v: Any?) {
                seen.last().first { it.name == name }.value = v
            }
        })
        assertNull(r.error) { r.error }
        assertEquals(1, seen.size)
        assertEquals(listOf("n", "t", "c"), seen[0].filter { it.name.isNotEmpty() }.map { it.name })
        assertEquals("7:hi:true", r.script.events.last().effect)
    }

    @Test fun cancel_returns_nil_button() {
        val src = """
            aegisub.register_macro("Ask", "", function(subs)
              local btn = aegisub.dialog.display({ { class = "label", label = "x" } })
              subs[#subs].effect = btn == nil and "cancelled" or "pressed"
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
    }

    @Test fun file_and_process_access_is_unavailable() {
        val loaded = LuaAutomation.load("assert(io == nil and os.execute == nil and loadfile == nil)")
        assertTrue(loaded.ok) { loaded.error }
        LuaAutomation.load("assert(io == nil)").run(-1, sampleScript(), emptySet(), null, object : LuaAutomation.Host {
            override fun displayDialog(controls: List<LuaAutomation.LuaDialogControl>, buttons: List<String>): Int? = null
        })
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



