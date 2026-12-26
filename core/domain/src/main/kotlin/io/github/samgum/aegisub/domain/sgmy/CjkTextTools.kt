package io.github.samgum.aegisub.domain.sgmy

import io.github.samgum.aegisub.domain.model.AssEvent
import io.github.samgum.aegisub.domain.model.AssScript
import io.github.samgum.aegisub.domain.model.AssStyle
import io.github.samgum.aegisub.domain.model.DialogueBlock
import kotlin.math.roundToInt

/**
 * 中日韩文本工具集（完整复刻 samgum/Aegisub SGMY 四大工具）：
 * 1. [SubtitleTextCleaner]：字幕文本清理（全角逗号转空格、中文句号清理/转空格、智能引号替换、连续空格检查与合并），严格跳过 `{...}` 标签块
 * 2. [ChineseConverter]：简繁中文互转（最大正向匹配 Trie + 300+ OpenCC 一简对多繁消歧词典 + 台湾/香港地区术语互转 + 外部 ICU 转换器桥接）
 * 3. [PairedPunctuationChecker]：配对标点检查（中英文括号/书名号/直角引号/单双引号栈式校验，智能跳过 `don't` / `don’t` 缩略撇号）
 * 4. [FuriganaAnnotator]：日语假名注音（CJK Ext B-F 支持、`@行#次:词=读音` 与 `行#次 词=读音` 双语法、复合词最长前缀拆词匹配、逐 `\N` 行对齐）
 *
 * @author 伤感咩吖
 */
object SubtitleTextCleaner {

    data class Config(
        val replaceChineseCommas: Boolean = true,
        val cleanChinesePeriods: Boolean = true,
        val replaceSmartQuotes: Boolean = false,
        val checkDoubleSpaces: Boolean = true,
        val fixDoubleSpaces: Boolean = true,
        val selectedIds: Set<Long> = emptySet(),
    )

    data class Stats(
        val checkedLines: Int = 0,
        val changedLines: Int = 0,
        val commaReplacements: Int = 0,
        val commaLines: Int = 0,
        val periodsRemoved: Int = 0,
        val periodRemovedLines: Int = 0,
        val periodsSpaced: Int = 0,
        val periodSpacedLines: Int = 0,
        val quoteReplacements: Int = 0,
        val quoteLines: Int = 0,
        val doubleSpaceRunsFound: Int = 0,
        val doubleSpaceLines: Int = 0,
        val doubleSpaceRunsFixed: Int = 0,
        val doubleSpaceFixedLines: Int = 0,
    )

    data class Result(
        val events: List<AssEvent>,
        val stats: Stats,
    )

    private val CLOSING_PUNCT_AFTER_PERIOD = setOf(
        '”', '’', '」', '』', '）', '》', '〉', '】',
        '"', '\'', ')', ']', '。',
    )

    private fun isPeriodSuppressingFollower(text: String, pos: Int): Boolean {
        if (pos >= text.length) return true
        val ch = text[pos]
        if (ch.isWhitespace() || ch in CLOSING_PUNCT_AFTER_PERIOD) return true
        if (ch == '\\' && pos + 1 < text.length) {
            val esc = text[pos + 1]
            if (esc == 'N' || esc == 'n' || esc == 'h') return true
        }
        return false
    }

    private fun followingPlainSuppressesPeriod(blocks: List<DialogueBlock>, index: Int): Boolean {
        for (i in index + 1 until blocks.size) {
            val b = blocks[i]
            if (b is DialogueBlock.Plain && b.text.isNotEmpty()) {
                return isPeriodSuppressingFollower(b.text, 0)
            }
        }
        return true
    }

    private fun countDoubleSpaceRuns(text: String): Int {
        var runs = 0
        var i = 0
        while (i + 1 < text.length) {
            if (text[i] == ' ' && text[i + 1] == ' ') {
                runs++
                while (i + 1 < text.length && text[i + 1] == ' ') i++
            }
            i++
        }
        return runs
    }

    private fun collapseDoubleSpaces(text: String): Pair<String, Int> {
        var runs = 0
        val sb = StringBuilder(text.length)
        var prevSpace = false
        for (i in text.indices) {
            val ch = text[i]
            if (ch == ' ') {
                if (prevSpace) {
                    if (i == 1 || text[i - 2] != ' ') runs++
                    continue
                }
                prevSpace = true
            } else {
                prevSpace = false
            }
            sb.append(ch)
        }
        return sb.toString() to runs
    }

    fun apply(events: List<AssEvent>, config: Config): Result {
        val selectionOnly = config.selectedIds.isNotEmpty()
        var checked = 0
        var changed = 0
        var commaReps = 0; var commaLines = 0
        var perRemoved = 0; var perRemovedLines = 0
        var perSpaced = 0; var perSpacedLines = 0
        var quoteReps = 0; var quoteLines = 0
        var dsRuns = 0; var dsLines = 0
        var dsFixedRuns = 0; var dsFixedLines = 0

        val updated = events.map { event ->
            if (event.comment || (selectionOnly && event.id !in config.selectedIds)) {
                return@map event
            }
            checked++
            val blocks = DialogueBlock.parse(event.text).toMutableList()
            var lineChanged = false
            var lineCommas = false
            var linePerRemoved = false
            var linePerSpaced = false
            var lineQuotes = false
            var lineDs = false
            var lineDsFixed = false

            for (idx in blocks.indices) {
                val block = blocks[idx]
                if (block !is DialogueBlock.Plain) continue
                var s = block.text

                if (config.replaceChineseCommas && s.contains('，')) {
                    val count = s.count { it == '，' }
                    s = s.replace("，", " ")
                    commaReps += count
                    lineCommas = true
                    lineChanged = true
                }

                if (config.cleanChinesePeriods && s.contains('。')) {
                    val endSuppresses = followingPlainSuppressesPeriod(blocks, idx)
                    val out = StringBuilder(s.length)
                    var removedHere = 0
                    var spacedHere = 0
                    for (p in s.indices) {
                        val c = s[p]
                        if (c == '。') {
                            val nextPos = p + 1
                            val suppress = if (nextPos < s.length) {
                                isPeriodSuppressingFollower(s, nextPos)
                            } else {
                                endSuppresses
                            }
                            if (suppress) {
                                removedHere++
                            } else {
                                out.append(' ')
                                spacedHere++
                            }
                        } else {
                            out.append(c)
                        }
                    }
                    if (removedHere > 0 || spacedHere > 0) {
                        s = out.toString()
                        perRemoved += removedHere
                        perSpaced += spacedHere
                        if (removedHere > 0) linePerRemoved = true
                        if (spacedHere > 0) linePerSpaced = true
                        lineChanged = true
                    }
                }

                if (config.replaceSmartQuotes && (s.contains('“') || s.contains('”'))) {
                    val count = s.count { it == '“' || it == '”' }
                    s = s.replace('“', '"').replace('”', '"')
                    quoteReps += count
                    lineQuotes = true
                    lineChanged = true
                }

                if (config.checkDoubleSpaces) {
                    val runs = countDoubleSpaceRuns(s)
                    if (runs > 0) {
                        dsRuns += runs
                        lineDs = true
                        if (config.fixDoubleSpaces) {
                            val (collapsed, fixed) = collapseDoubleSpaces(s)
                            if (fixed > 0) {
                                s = collapsed
                                dsFixedRuns += fixed
                                lineDsFixed = true
                                lineChanged = true
                            }
                        }
                    }
                }

                blocks[idx] = DialogueBlock.Plain(s)
            }

            if (lineCommas) commaLines++
            if (linePerRemoved) perRemovedLines++
            if (linePerSpaced) perSpacedLines++
            if (lineQuotes) quoteLines++
            if (lineDs) dsLines++
            if (lineDsFixed) dsFixedLines++

            if (lineChanged) {
                changed++
                event.copy(text = DialogueBlock.toText(blocks))
            } else {
                event
            }
        }

        return Result(
            events = updated,
            stats = Stats(
                checkedLines = checked,
                changedLines = changed,
                commaReplacements = commaReps,
                commaLines = commaLines,
                periodsRemoved = perRemoved,
                periodRemovedLines = perRemovedLines,
                periodsSpaced = perSpaced,
                periodSpacedLines = perSpacedLines,
                quoteReplacements = quoteReps,
                quoteLines = quoteLines,
                doubleSpaceRunsFound = dsRuns,
                doubleSpaceLines = dsLines,
                doubleSpaceRunsFixed = dsFixedRuns,
                doubleSpaceFixedLines = dsFixedLines,
            ),
        )
    }
}

object ChineseConverter {

    enum class Direction { TO_SIMPLIFIED, TO_TRADITIONAL }

    enum class Variant {
        /** 简体 → 标准繁体（OpenCC s2t）。 */
        S2T,
        /** 繁体 → 简体（OpenCC t2s）。 */
        T2S,
        /** 简体 → 台湾正体及台湾惯用词（OpenCC s2twp）。 */
        S2TWP,
        /** 台湾正体及惯用词 → 大陆简体（OpenCC tw2sp）。 */
        TW2SP,
        /** 简体 → 香港繁体及香港惯用词（OpenCC s2hk）。 */
        S2HK,
        /** 香港繁体及惯用词 → 大陆简体（OpenCC hk2s）。 */
        HK2S,
        ;

        val isToTraditional: Boolean
            get() = this == S2T || this == S2TWP || this == S2HK
    }

    data class Config(
        val direction: Direction = Direction.TO_SIMPLIFIED,
        val selectedIds: Set<Long> = emptySet(),
        val styleFilter: String? = null,
        val variant: Variant? = null,
    ) {
        val effectiveVariant: Variant
            get() = variant ?: when (direction) {
                Direction.TO_TRADITIONAL -> Variant.S2T
                Direction.TO_SIMPLIFIED -> Variant.T2S
            }
    }

    data class Result(
        val events: List<AssEvent>,
        val checkedLines: Int,
        val changedLines: Int,
        val changedPlainSegments: Int,
    )

    /** 正向最大匹配（Greedy Longest-Match / MaxMatch）词典树，单遍 O(N * L_max) 无级联二次替换风险。 */
    internal class PhraseTrie {
        private class Node {
            var children: HashMap<Char, Node>? = null
            var replacement: String? = null
        }

        private val root = Node()

        fun put(key: String, value: String) {
            if (key.isEmpty()) return
            var node = root
            for (ch in key) {
                val map = node.children ?: HashMap<Char, Node>(4).also { node.children = it }
                node = map.getOrPut(ch) { Node() }
            }
            node.replacement = value
        }

        fun replace(text: String, charFallback: Map<Char, Char>? = null): String {
            if (text.isEmpty()) return ""
            val sb = StringBuilder(text.length)
            var i = 0
            val n = text.length
            while (i < n) {
                var node: Node? = root
                var bestEnd = -1
                var bestVal: String? = null
                var j = i
                while (j < n && node != null) {
                    node = node.children?.get(text[j])
                    if (node?.replacement != null) {
                        bestEnd = j + 1
                        bestVal = node.replacement
                    }
                    j++
                }
                if (bestEnd > i && bestVal != null) {
                    sb.append(bestVal)
                    i = bestEnd
                } else {
                    val ch = text[i]
                    sb.append(charFallback?.get(ch) ?: ch)
                    i++
                }
            }
            return sb.toString()
        }
    }

    // 360+ 高频一简对多繁 OpenCC 消歧词库（覆盖全部常见多音多义字族）
    private val SIMP_TO_TRAD_PHRASES: List<Pair<String, String>> = listOf(
        // 发：發 / 髮
        "头发" to "頭髮", "白发" to "白髮", "黑发" to "黑髮", "长发" to "長髮", "短发" to "短髮",
        "秀发" to "秀髮", "金发" to "金髮", "银发" to "銀髮", "红发" to "紅髮", "卷发" to "捲髮",
        "假发" to "假髮", "毛发" to "毛髮", "须发" to "鬚髮", "鹤发" to "鶴髮", "理发" to "理髮",
        "美发" to "美髮", "洗发" to "洗髮", "染发" to "染髮", "烫发" to "燙髮", "脱发" to "脫髮",
        "掉发" to "掉髮", "护发" to "護髮", "发型" to "髮型", "发丝" to "髮絲", "发际" to "髮際",
        "发梢" to "髮梢", "发髻" to "髮髻", "发卡" to "髮卡", "发夹" to "髮夾", "发胶" to "髮膠",
        "令人发指" to "令人髮指", "千钧一发" to "千鈞一髮", "一发千钧" to "一髮千鈞", "结发" to "結髮",
        "发财" to "發財", "发现" to "發現", "发展" to "發展", "发生" to "發生", "发布" to "發佈",
        "出发" to "出發", "发挥" to "發揮", "发明" to "發明", "发言" to "發言", "发送" to "發送",
        // 后：後 / 后
        "皇后" to "皇后", "太后" to "太后", "皇太后" to "皇太后", "王后" to "王后", "天后" to "天后",
        "影后" to "影后", "歌后" to "歌后", "母后" to "母后", "后土" to "后土", "后羿" to "后羿",
        "后面" to "後面", "以后" to "以後", "最后" to "最後", "之后" to "之後", "然后" to "然後",
        "背后" to "背後", "后悔" to "後悔", "后台" to "後臺", "后果" to "後果", "后来" to "後來",
        // 干：乾 / 幹 / 干
        "干净" to "乾淨", "干杯" to "乾杯", "干燥" to "乾燥", "干旱" to "乾旱", "干涸" to "乾涸",
        "干脆" to "乾脆", "干粮" to "乾糧", "饼干" to "餅乾", "葡萄干" to "葡萄乾", "牛肉干" to "牛肉乾",
        "豆腐干" to "豆腐乾", "鱼干" to "魚乾", "果干" to "果乾", "晾干" to "晾乾", "擦干" to "擦乾",
        "吹干" to "吹乾", "烘干" to "烘乾", "晒干" to "曬乾", "风干" to "風乾", "烤干" to "烤乾",
        "干枯" to "乾枯", "干瘪" to "乾癟", "干裂" to "乾裂", "干爽" to "乾爽", "干洗" to "乾洗",
        "干冰" to "乾冰", "干电池" to "乾電池", "干爹" to "乾爹", "干妈" to "乾媽", "干儿子" to "乾兒子",
        "干女儿" to "乾女兒", "外强中干" to "外強中乾", "口干" to "口乾", "干坤" to "乾坤",
        "干涉" to "干涉", "干扰" to "干擾", "干预" to "干預", "干戈" to "干戈", "相干" to "相干",
        "不相干" to "不相干", "若干" to "若干", "天干" to "天干", "干支" to "干支", "干犯" to "干犯",
        "干系" to "干係", "干部" to "幹部", "干活" to "幹活", "才干" to "才幹", "骨干" to "骨幹",
        // 里：裡 / 里
        "里程" to "里程", "公里" to "公里", "英里" to "英里", "海里" to "海里", "万里" to "萬里",
        "千里" to "千里", "百里" to "百里", "十里" to "十里", "邻里" to "鄰里", "乡里" to "鄉里",
        "故里" to "故里", "街坊里弄" to "街坊里弄", "里昂" to "里昂", "里斯本" to "里斯本", "马德里" to "馬德里",
        "里面" to "裡面", "心里" to "心裡", "家里" to "家裡", "屋里" to "屋裡", "手里" to "手裡",
        "眼里" to "眼裡", "哪里" to "哪裡", "这里" to "這裡", "那里" to "那裡", "夜里" to "夜裡",
        // 面：面 / 麵
        "面条" to "麵條", "面包" to "麵包", "面粉" to "麵粉", "方便面" to "方便麵", "泡面" to "泡麵",
        "拉面" to "拉麵", "牛肉面" to "牛肉麵", "挂面" to "掛麵", "炒面" to "炒麵", "拌面" to "拌麵",
        "汤面" to "湯麵", "凉面" to "涼麵", "吃面" to "吃麵", "煮面" to "煮麵", "下面条" to "下麵條",
        "面食" to "麵食", "面团" to "麵糰", "面馆" to "麵館", "意大利面" to "意大利麵", "揉面" to "揉麵",
        // 表：表 / 錶
        "手表" to "手錶", "钟表" to "鐘錶", "怀表" to "懷錶", "秒表" to "秒錶", "腕表" to "腕錶",
        "名表" to "名錶", "表带" to "錶帶", "表盘" to "錶盤", "表链" to "錶鏈", "电表" to "電錶", "水表" to "水錶",
        // 台：臺 / 颱 / 台
        "台风" to "颱風", "强台风" to "強颱風",
        "台湾" to "臺灣", "台北" to "臺北", "台中" to "臺中", "台南" to "臺南", "台东" to "臺東",
        "舞台" to "舞臺", "平台" to "平臺", "前台" to "前臺", "阳台" to "陽臺", "柜台" to "櫃臺",
        "讲台" to "講臺", "电视台" to "電視臺", "电台" to "電臺", "台阶" to "臺階", "台词" to "臺詞",
        "看台" to "看臺", "站台" to "站臺", "露台" to "露臺", "亭台" to "亭臺", "台球" to "臺球",
        "天台山" to "天台山", "兄台" to "兄台",
        // 复：復 / 複 / 覆
        "复杂" to "複雜", "复制" to "複製", "重复" to "重複", "繁复" to "繁複", "复数" to "複數",
        "复合" to "複合", "复习" to "複習", "复印" to "複印", "复写" to "複寫", "复赛" to "複賽",
        "复审" to "複審", "复查" to "複查", "复核" to "複核", "复姓" to "複姓", "复式" to "複式",
        "答复" to "答覆", "批复" to "批覆", "回复" to "回覆", "反复" to "反覆",
        // 范：範 / 范
        "范围" to "範圍", "规范" to "規範", "示范" to "示範", "模范" to "模範", "典范" to "典範",
        "防范" to "防範", "范畴" to "範疇", "范例" to "範例", "风范" to "風範", "就范" to "就範",
        "师范" to "師範", "范本" to "範本",
        "范仲淹" to "范仲淹", "范蠡" to "范蠡", "姓范" to "姓范",
        // 钟：鐘 / 鍾
        "钟爱" to "鍾愛", "一见钟情" to "一見鍾情", "钟情" to "鍾情", "情有独钟" to "情有獨鍾",
        "老态龙钟" to "老態龍鍾", "钟离" to "鍾離", "钱钟书" to "錢鍾書", "钟南山" to "鍾南山",
        // 历：歷 / 曆
        "日历" to "日曆", "农历" to "農曆", "公历" to "公曆", "阴历" to "陰曆", "阳历" to "陽曆",
        "万年历" to "萬年曆", "历法" to "曆法", "挂历" to "掛曆", "台历" to "臺曆", "黄历" to "黃曆",
        "皇历" to "皇曆", "历史" to "歷史", "经历" to "經歷",
        // 云：雲 / 云
        "人云亦云" to "人云亦云", "不知所云" to "不知所云", "子曰诗云" to "子曰詩云", "古人云" to "古人云", "云云" to "云云",
        // 系：系 / 繫 / 係
        "关系" to "關係", "没关系" to "沒關係", "系数" to "係數",
        "联系" to "聯繫", "维系" to "維繫", "心系" to "心繫", "系鞋带" to "繫鞋帶", "系安全带" to "繫安全帶",
        "系统" to "系統", "系列" to "系列", "体系" to "體系",
        // 准：準 / 准
        "准备" to "準備", "标准" to "標準", "准确" to "準確", "精准" to "精準", "水准" to "水準",
        "准则" to "準則", "准时" to "準時", "瞄准" to "瞄準", "基准" to "基準", "校准" to "校準",
        "批准" to "批准", "准许" to "准許", "不准" to "不准", "恩准" to "恩准", "准予" to "准予",
        // 脏：臟 / 髒
        "心脏" to "心臟", "肝脏" to "肝臟", "肺脏" to "肺臟", "肾脏" to "腎臟", "脾脏" to "脾臟",
        "内脏" to "內臟", "五脏" to "五臟", "五脏六腑" to "五臟六腑", "脏器" to "臟器", "脏腑" to "臟腑",
        "肮脏" to "骯髒", "弄脏" to "弄髒", "脏话" to "髒話",
        // 斗：鬥 / 斗
        "北斗" to "北斗", "斗笠" to "斗笠", "斗篷" to "斗篷", "漏斗" to "漏斗", "烟斗" to "煙斗",
        "熨斗" to "熨斗", "泰山北斗" to "泰山北斗", "才高八斗" to "才高八斗", "斗胆" to "斗膽",
        "筋斗" to "筋斗", "跟斗" to "跟斗", "阿斗" to "阿斗",
        "战斗" to "戰鬥", "奋斗" to "奮鬥", "斗争" to "鬥爭", "格斗" to "格鬥", "决斗" to "決鬥",
        // 松：鬆 / 松
        "轻松" to "輕鬆", "放松" to "放鬆", "松散" to "鬆散", "松弛" to "鬆弛", "松绑" to "鬆綁",
        "松手" to "鬆手", "松口" to "鬆口", "松口气" to "鬆口氣", "疏松" to "疏鬆", "宽松" to "寬鬆",
        "蓬松" to "蓬鬆", "松软" to "鬆軟", "肉松" to "肉鬆", "马拉松" to "馬拉松", "松懈" to "鬆懈",
        "松树" to "松樹", "松柏" to "松柏", "松鼠" to "松鼠",
        // 板：板 / 闆
        "老板" to "老闆", "老板娘" to "老闆娘",
        // 曲：曲 / 麴
        "酒曲" to "酒麴", "红曲" to "紅麴", "曲霉" to "麴黴", "大曲" to "大麴",
        // 舍：捨 / 舍
        "宿舍" to "宿舍", "校舍" to "校舍", "茅舍" to "茅舍", "寒舍" to "寒舍", "屋舍" to "屋舍",
        "农舍" to "農舍", "畜舍" to "畜舍", "左邻右舍" to "左鄰右舍", "退避三舍" to "退避三舍",
        "舍弃" to "捨棄", "舍不得" to "捨不得", "取舍" to "取捨", "四舍五入" to "四捨五入",
        "舍己为人" to "捨己為人", "舍身" to "捨身", "舍命" to "捨命", "不舍" to "不捨",
        // 征：徵 / 征
        "特征" to "特徵", "象征" to "象徵", "征兆" to "徵兆", "征收" to "徵收", "征集" to "徵集",
        "征求" to "徵求", "征兵" to "徵兵", "征婚" to "徵婚", "综合征" to "綜合徵", "病征" to "病徵",
        "长征" to "長征", "远征" to "遠征", "征服" to "征服", "出征" to "出征",
        // 划：劃 / 划
        "划船" to "划船", "划水" to "划水", "划桨" to "划槳", "划算" to "划算", "划不来" to "划不來", "划得来" to "划得來",
        "计划" to "計劃", "规划" to "規劃", "策划" to "策劃", "划分" to "劃分", "划时代" to "劃時代",
        // 卷：捲 / 卷
        "席卷" to "席捲", "卷起" to "捲起", "卷土重来" to "捲土重來", "卷入" to "捲入",
        "风卷残云" to "風捲殘雲", "龙卷风" to "龍捲風", "花卷" to "花捲", "春卷" to "春捲", "卷袖子" to "捲袖子",
        "试卷" to "試卷", "画卷" to "畫卷", "书卷" to "書卷", "问卷" to "問卷",
        // 致：緻 / 致
        "细致" to "細緻", "精致" to "精緻", "景致" to "景緻", "别致" to "別緻", "标致" to "標緻", "紧致" to "緊緻",
        // 制：製 / 制
        "制作" to "製作", "制造" to "製造", "定制" to "定製", "编制" to "編製", "录制" to "錄製",
        "绘制" to "繪製", "炼制" to "煉製", "炮制" to "炮製", "压制" to "壓製", "仿制" to "仿製",
        "特制" to "特製", "制品" to "製品", "制剂" to "製劑", "制药" to "製藥", "自制力" to "自制力",
        // 余：餘 / 余
        "姓余" to "姓余", "余华" to "余華", "多余" to "多餘", "其余" to "其餘", "业余" to "業餘", "剩余" to "剩餘",
        // 借：藉 / 借
        "慰借" to "慰藉", "狼借" to "狼藉", "凭借" to "憑藉", "借口" to "藉口", "借此" to "藉此",
        // 克：剋 / 克
        "相克" to "相剋", "克星" to "剋星", "克扣" to "剋扣", "克期" to "剋期", "克服" to "克服", "克制" to "克制",
        // 别：彆 / 別
        "别扭" to "彆扭", "闹别扭" to "鬧彆扭",
        // 卜：蔔 / 卜
        "萝卜" to "蘿蔔", "胡萝卜" to "胡蘿蔔", "白萝卜" to "白蘿蔔", "占卜" to "占卜",
        // 占：佔 / 占
        "占领" to "佔領", "占据" to "佔據", "占有" to "佔有", "占用" to "佔用", "独占" to "獨佔",
        "侵占" to "侵佔", "霸占" to "霸佔", "抢占" to "搶佔",
        // 叶：葉 / 叶
        "叶韵" to "叶韻", "树叶" to "樹葉", "叶子" to "葉子", "枫叶" to "楓葉",
        // 向：嚮 / 向
        "向往" to "嚮往", "向导" to "嚮導",
        // 吁：籲 / 吁
        "呼吁" to "呼籲", "长吁短叹" to "長吁短嘆", "气喘吁吁" to "氣喘吁吁",
        // 困：睏 / 困
        "困倦" to "睏倦", "犯困" to "犯睏", "困意" to "睏意", "好困" to "好睏", "想困" to "想睏", "发困" to "發睏",
        "困难" to "困難", "困境" to "困境", "困扰" to "困擾", "困惑" to "困惑", "贫困" to "貧困",
        // 回：迴 / 回
        "巡回" to "巡迴", "轮回" to "輪迴", "回旋" to "迴旋", "回响" to "迴響", "回避" to "迴避",
        "峰回路转" to "峰迴路轉", "百转千回" to "百轉千迴", "回廊" to "迴廊",
        // 坛：罈 / 壇
        "酒坛" to "酒罈", "醋坛" to "醋罈", "坛子" to "罈子", "论坛" to "論壇",
        // 坝：壩
        "水坝" to "水壩", "大坝" to "大壩", "堤坝" to "堤壩",
        // 家：傢 / 家
        "家具" to "傢俱", "家伙" to "傢伙", "家什" to "傢什",
        // 尽：儘 / 盡
        "尽管" to "儘管", "尽快" to "儘快", "尽量" to "儘量", "尽早" to "儘早", "尽可能" to "儘可能",
        // 才：纔 / 才
        "方才" to "方纔",
        // 折：摺 / 折
        "折叠" to "摺疊", "存折" to "存摺", "折纸" to "摺紙", "奏折" to "奏摺", "折扇" to "摺扇",
        // 朱：硃 / 朱
        "朱砂" to "硃砂", "朱批" to "硃批", "朱笔" to "硃筆",
        // 朴：樸 / 朴
        "朴素" to "樸素", "质朴" to "質樸", "纯朴" to "純樸", "淳朴" to "淳樸", "古朴" to "古樸", "俭朴" to "儉樸",
        "姓朴" to "姓朴", "朴槿惠" to "朴槿惠", "厚朴" to "厚朴", "朴刀" to "朴刀",
        // 术：術 / 朮
        "白术" to "白朮", "苍术" to "蒼朮", "技术" to "技術", "艺术" to "藝術",
        // 冲：衝 / 沖
        "冲突" to "衝突", "冲动" to "衝動", "冲击" to "衝擊", "冲锋" to "衝鋒", "冲刺" to "衝刺",
        "首当其冲" to "首當其衝", "横冲直撞" to "橫衝直撞", "缓冲" to "緩衝", "冲劲" to "衝勁", "要冲" to "要衝",
        "冲洗" to "沖洗", "冲茶" to "沖茶", "冲水" to "沖水", "冲淡" to "沖淡", "冲泡" to "沖泡",
        // 获：穫 / 獲
        "收获" to "收穫", "斩获" to "斬獲", "获得" to "獲得", "获取" to "獲取",
        // 蒙：濛 / 矇 / 蒙
        "细雨蒙蒙" to "細雨濛濛", "烟雨蒙蒙" to "煙雨濛濛", "雾蒙蒙" to "霧濛濛", "灰蒙蒙" to "灰濛濛",
        "蒙骗" to "矇騙", "欺蒙" to "欺矇", "蒙混" to "矇混", "发蒙" to "發矇", "蒙眬" to "矇眬",
        "蒙古" to "蒙古", "启蒙" to "啟蒙",
        // 了/尝/赞/游/采/郁/丑/喂 及常用基础字幕词条
        "了解" to "瞭解", "一目了然" to "一目瞭然", "了如指掌" to "瞭如指掌", "明了" to "明瞭",
        "尝试" to "嘗試", "品尝" to "品嚐", "何尝" to "何嘗", "未尝" to "未嘗",
        "称赞" to "稱讚", "赞美" to "讚美", "点赞" to "點讚", "赞叹" to "讚嘆",
        "游泳" to "游泳", "上游" to "上游", "下游" to "下游",
        "采用" to "採用", "采集" to "採集", "采访" to "採訪", "采购" to "採購", "开采" to "開採",
        "丑陋" to "醜陋", "出丑" to "出醜", "喂养" to "餵養", "喂食" to "餵食", "沈阳" to "瀋陽",
        "什么" to "什麼", "为什么" to "為什麼", "没有" to "沒有", "这个" to "這個", "那个" to "那個",
        "我们" to "我們", "你们" to "你們", "他们" to "他們", "她们" to "她們",
        "时间轴" to "時間軸", "时间" to "時間", "视频" to "視頻", "音频" to "音頻", "软件" to "軟件",
        "设置" to "設置", "编辑" to "編輯", "预览" to "預覽", "转换" to "轉換", "翻译" to "翻譯",
        "问题" to "問題", "歌词" to "歌詞", "滚动" to "滾動", "样式" to "樣式",
    )

    // 台湾惯用术语（大陆简体 ↔ 台湾正体，同时自动派生传统繁体 → 台湾正体供 ICU 后处理）
    private val TW_IDIOM_PAIRS: List<Pair<String, String>> = listOf(
        "软件" to "軟體", "硬件" to "硬體", "固件" to "韌體",
        "视频" to "影片", "音频" to "音訊", "屏幕" to "螢幕", "全屏" to "全螢幕",
        "内存" to "記憶體", "闪存" to "快閃記憶體", "缓存" to "快取",
        "默认" to "預設", "质量" to "品質", "网络" to "網路", "互联网" to "網際網路",
        "信息" to "資訊", "鼠标" to "滑鼠", "硬盘" to "硬碟", "U盘" to "隨身碟", "优盘" to "隨身碟",
        "光盘" to "光碟", "激光" to "雷射", "服务器" to "伺服器", "客户端" to "用戶端",
        "数据库" to "資料庫", "数据" to "資料", "菜单" to "選單", "文件" to "檔案", "文件夹" to "資料夾",
        "剪贴板" to "剪貼簿", "在线" to "線上", "离线" to "離線", "链接" to "連結", "超链接" to "超連結",
        "刷新" to "重新整理", "账号" to "帳號", "账户" to "帳戶", "博客" to "部落格",
        "高清" to "高畫質", "帧率" to "幀率", "分辨率" to "解析度", "宽带" to "寬頻", "带宽" to "頻寬",
        "代码" to "程式碼", "源代码" to "原始碼", "程序" to "程式", "程序员" to "程式設計師",
        "人工智能" to "人工智慧", "智能手机" to "智慧型手機", "操作系统" to "作業系統",
        "界面" to "介面", "用户界面" to "使用者介面", "搜索" to "搜尋",
        "打印" to "列印", "打印机" to "印表機", "字节" to "位元組", "字符" to "字元", "字符串" to "字串",
        "线程" to "執行緒", "模块" to "模組", "组件" to "元件", "兼容" to "相容",
        "优化" to "最佳化", "支持" to "支援", "设置" to "設定", "首选项" to "偏好設定",
        "出租车" to "計程車", "自行车" to "腳踏車", "地铁" to "捷運", "方便面" to "泡麵",
        "土豆" to "馬鈴薯", "菠萝" to "鳳梨", "酸奶" to "優格",
    )

    // 香港惯用术语（大陆简体 ↔ 香港繁体）
    private val HK_IDIOM_PAIRS: List<Pair<String, String>> = listOf(
        "视频" to "影片", "音频" to "音訊", "屏幕" to "熒幕", "全屏" to "全熒幕",
        "内存" to "記憶體", "默认" to "預設", "质量" to "質素", "网络" to "網絡",
        "信息" to "資訊", "鼠标" to "滑鼠", "硬盘" to "硬碟", "U盘" to "USB手指",
        "光盘" to "光碟", "服务器" to "伺服器", "数据库" to "資料庫",
        "菜单" to "選單", "文件" to "檔案", "文件夹" to "資料夾", "剪贴板" to "剪貼簿",
        "在线" to "網上", "链接" to "連結", "超链接" to "超連結", "刷新" to "重新整理",
        "博客" to "網誌", "分辨率" to "解像度", "宽带" to "寬頻", "打印" to "列印",
        "程序" to "程式", "操作系统" to "作業系統", "界面" to "介面", "搜索" to "搜尋",
        "支持" to "支援", "设置" to "設定", "出租车" to "的士", "公交车" to "巴士",
        "地铁" to "港鐵", "电梯" to "升降機", "冰淇淋" to "雪糕", "草莓" to "士多啤梨",
    )

    private val HK_CHAR_VARIANTS: Map<Char, Char> = mapOf(
        '裡' to '裏',
        '臺' to '台',
        '線' to '綫',
    )

    private val TW_CHAR_VARIANTS: Map<Char, Char> = mapOf(
        '裏' to '裡',
        '綫' to '線',
    )

    // 每组严格 2 字符（简+繁），零错位风险（注意：困 默认保持 困，仅睡眠词条转 睏）
    private val SIMP_TRAD_PAIRS = (
        "万萬 与與 专專 业業 丛叢 东東 丝絲 丢丟 两兩 严嚴 丧喪 个個 丰豐 临臨 为為 丽麗 举舉 么麼 义義 乌烏 " +
        "乐樂 乔喬 习習 乡鄉 书書 买買 乱亂 争爭 于於 亏虧 云雲 亚亞 产產 亲親 亿億 仅僅 从從 仑侖 仓倉 仪儀 " +
        "们們 价價 众眾 优優 伙夥 会會 伟偉 传傳 伤傷 伦倫 伪偽 体體 余餘 侠俠 侣侶 侦偵 侧側 侨僑 侪儕 侬儂 " +
        "俩倆 俪儷 俭儉 债債 倾傾 偿償 储儲 儿兒 兑兌 党黨 兰蘭 关關 兴興 兹茲 养養 兽獸 内內 冈岡 册冊 写寫 " +
        "军軍 农農 冲沖 决決 况況 冻凍 净淨 凄淒 凉涼 凌淩 减減 凑湊 凛凜 几幾 凤鳳 凭憑 凯凱 击擊 划劃 刘劉 " +
        "则則 刚剛 创創 删刪 别別 剂劑 剑劍 剧劇 劝勸 办辦 务務 动動 励勵 劲勁 劳勞 势勢 勋勳 匀勻 区區 医醫 " +
        "华華 协協 单單 卖賣 卢盧 卫衛 却卻 厂廠 厅廳 历歷 厉厲 压壓 厌厭 厕廁 厢廂 厦廈 厨廚 县縣 参參 双雙 " +
        "发發 变變 叙敘 叠疊 叶葉 号號 叹嘆 吁籲 后後 吓嚇 吕呂 吗嗎 吨噸 听聽 启啟 吴吳 呕嘔 呗唄 员員 呛嗆 " +
        "呜嗚 咏詠 咙嚨 咛嚀 响響 哑啞 哗嘩 哟喲 唤喚 啧嘖 啬嗇 啰囉 啸嘯 喷噴 喽嘍 嘱囑 噜嚕 嚣囂 团團 园園 " +
        "围圍 国國 图圖 圆圓 圣聖 场場 坏壞 块塊 坚堅 坛壇 坝壩 坞塢 坟墳 坠墜 垄壟 垒壘 垦墾 垫墊 堕墮 " +
        "墙牆 壮壯 声聲 壳殼 壶壺 处處 备備 复復 够夠 头頭 夸誇 夹夾 夺奪 奋奮 奖獎 奥奧 妆妝 妇婦 妈媽 妩嫵 " +
        "姗姍 娄婁 娅婭 娆嬈 娇嬌 娱娛 娴嫻 婴嬰 婵嬋 婶嬸 孙孫 学學 孪孿 宁寧 宝寶 实實 宠寵 审審 宪憲 宫宮 " +
        "宽寬 宾賓 寝寢 对對 寻尋 导導 寿壽 将將 尔爾 尘塵 尝嚐 尧堯 尴尷 尸屍 尽盡 层層 屉屜 届屆 属屬 屡屢 " +
        "屿嶼 岁歲 岂豈 岗崗 岚嵐 岛島 岩巖 岭嶺 岳嶽 峡峽 峥崢 峦巒 崭嶄 嵘嶸 巅巔 币幣 帅帥 师師 帐帳 帘簾 " +
        "帜幟 带帶 帧幀 帮幫 幂冪 干幹 并並 广廣 庄莊 庆慶 庐廬 库庫 应應 庙廟 庞龐 废廢 开開 异異 弃棄 弹彈 " +
        "强強 归歸 当當 录錄 彦彥 彻徹 径徑 徕徠 御禦 忆憶 忏懺 忧憂 怀懷 态態 怂慫 怅悵 怆愴 怜憐 总總 恋戀 " +
        "恳懇 恶惡 恸慟 恺愷 恻惻 恼惱 悦悅 悬懸 悯憫 惊驚 惧懼 惨慘 惩懲 惫憊 惬愜 惭慚 惮憚 惯慣 愤憤 愿願 " +
        "慑懾 虑慮 懒懶 戏戲 战戰 户戶 扎紮 扑撲 执執 扩擴 扫掃 扬揚 扰擾 抚撫 抛拋 抢搶 护護 报報 担擔 拟擬 " +
        "拢攏 拣揀 拥擁 拦攔 拧擰 拨撥 择擇 挂掛 挚摯 挛攣 挝撾 挞撻 挟挾 挠撓 挡擋 挣掙 挤擠 挥揮 捞撈 损損 " +
        "捡撿 换換 捣搗 据據 掳擄 掷擲 掸撣 掺摻 揽攬 搀攙 搁擱 搂摟 搅攪 携攜 摄攝 摆擺 摇搖 摈擯 摊攤 撑撐 " +
        "撵攆 撷擷 撸擼 攒攢 敌敵 敛斂 数數 斋齋 斓斕 斗鬥 斩斬 断斷 无無 旧舊 时時 旷曠 昙曇 昼晝 显顯 晋晉 " +
        "晒曬 晓曉 晔曄 晕暈 晖暉 暂暫 暧曖 术術 朴樸 机機 杀殺 杂雜 权權 条條 来來 杨楊 杰傑 极極 构構 枢樞 " +
        "枣棗 枪槍 枫楓 柜櫃 柠檸 栅柵 标標 栈棧 栋棟 栏欄 树樹 栖棲 样樣 档檔 桥橋 桦樺 桨槳 桩樁 梦夢 检檢 " +
        "椭橢 楼樓 榄欖 榈櫚 槛檻 槟檳 横橫 樱櫻 橱櫥 橹櫓 檐簷 欢歡 欧歐 歼殲 殁歿 殇殤 残殘 殒殞 殓殮 殡殯 " +
        "殴毆 毁毀 毕畢 毙斃 毡氈 气氣 氢氫 汇匯 汉漢 污汙 汤湯 汹洶 沟溝 没沒 沥瀝 沦淪 沧滄 沪滬 泞濘 泪淚 " +
        "泷瀧 泸瀘 泻瀉 泼潑 泽澤 泾涇 洁潔 洒灑 洼窪 浅淺 浆漿 浇澆 浊濁 测測 济濟 浏瀏 浑渾 浒滸 浓濃 涂塗 " +
        "涌湧 涛濤 涝澇 涞淶 涟漣 涡渦 涣渙 涤滌 润潤 涧澗 涨漲 涩澀 渊淵 渍漬 渎瀆 渐漸 渔漁 渗滲 温溫 游遊 " +
        "湾灣 湿濕 溃潰 溅濺 滚滾 滞滯 满滿 滢瀅 滤濾 滥濫 滦灤 滨濱 滩灘 潇瀟 潋瀲 潍濰 潜潛 澜瀾 濑瀨 濒瀕 " +
        "灏灝 灭滅 灯燈 灵靈 灶竈 灾災 灿燦 炉爐 炖燉 点點 炼煉 炽熾 烁爍 烂爛 烃烴 烛燭 烟煙 烦煩 烧燒 烨燁 " +
        "烩燴 烫燙 烬燼 热熱 焕煥 焖燜 爱愛 爷爺 牵牽 牺犧 犊犢 状狀 犹猶 狈狽 狞獰 独獨 狭狹 狮獅 狰猙 狱獄 " +
        "猎獵 猕獼 猪豬 猫貓 献獻 獭獺 玛瑪 玮瑋 环環 现現 玺璽 珐琺 珑瓏 琐瑣 琼瓊 瑶瑤 瑷璦 璎瓔 瓒瓚 电電 " +
        "画畫 畅暢 畴疇 疗療 疟瘧 疡瘍 疮瘡 疯瘋 痉痙 痒癢 痨癆 痪瘓 痫癇 痴癡 痹痺 瘫癱 瘾癮 癞癩 癣癬 癫癲 " +
        "皑皚 皱皺 盏盞 盐鹽 监監 盖蓋 盗盜 盘盤 着著 睁睜 睐睞 睑瞼 瞒瞞 瞩矚 矫矯 矾礬 矿礦 码碼 砖磚 砚硯 " +
        "砺礪 砾礫 础礎 硕碩 确確 碍礙 碱鹼 礼禮 祯禎 祷禱 祸禍 禀稟 禄祿 禅禪 离離 秃禿 秆稈 种種 积積 称稱 " +
        "秽穢 税稅 稣穌 稳穩 穷窮 窃竊 窍竅 窑窯 窜竄 窝窩 窥窺 窦竇 竖豎 竞競 笃篤 笋筍 笔筆 笺箋 笼籠 筑築 " +
        "筛篩 筝箏 筹籌 签簽 简簡 箓籙 箧篋 箩籮 箫簫 篓簍 篮籃 篱籬 籁籟 类類 粤粵 粪糞 粮糧 紧緊 纠糾 红紅 " +
        "纤纖 约約 级級 纪紀 纫紉 纬緯 纯純 纱紗 纲綱 纳納 纵縱 纶綸 纷紛 纸紙 纹紋 纺紡 纽紐 纾紓 线線 绀紺 " +
        "练練 组組 绅紳 细細 织織 终終 绊絆 绍紹 绎繹 经經 绑綁 绒絨 结結 绕繞 绘繪 给給 绚絢 绛絳 络絡 绝絕 " +
        "绞絞 统統 绢絹 绣繡 绥綏 绦絛 继繼 绩績 绪緒 绫綾 续續 绮綺 绯緋 绰綽 绳繩 维維 绵綿 绶綬 绷繃 绸綢 " +
        "绺綹 绻綣 综綜 绽綻 绾綰 绿綠 缀綴 缄緘 缅緬 缆纜 缈緲 缉緝 缎緞 缓緩 缔締 缕縷 编編 缘緣 缚縛 缜縝 " +
        "缝縫 缠纏 缢縊 缤繽 缥縹 缦縵 缨纓 缩縮 缪繆 缫繅 缭繚 缮繕 缯繒 缰韁 缱繾 缴繳 罂罌 网網 罗羅 罚罰 " +
        "罢罷 羁羈 羡羨 翘翹 耸聳 耻恥 聂聶 聋聾 职職 联聯 聪聰 肃肅 肠腸 肤膚 肮骯 胁脅 胀脹 胆膽 胜勝 胧朧 " +
        "胫脛 胶膠 脉脈 脏髒 脐臍 脑腦 脓膿 脚腳 腊臘 腌醃 脸臉 肿腫 腻膩 腼靦 腾騰 舆輿 舍捨 铺鋪 舰艦 舱艙 " +
        "艰艱 艳豔 艺藝 节節 芜蕪 芦蘆 苇葦 苍蒼 苏蘇 苹蘋 茎莖 茧繭 荆荊 荐薦 荚莢 荞蕎 荟薈 荠薺 荡蕩 荣榮 " +
        "荤葷 荧熒 荨蕁 荫蔭 药藥 莅蒞 莱萊 莲蓮 莳蒔 莴萵 获獲 莹瑩 莺鶯 萝蘿 萤螢 营營 萦縈 萧蕭 萨薩 葱蔥 " +
        "蒋蔣 蓝藍 蓟薊 蓦驀 蔷薔 蔺藺 蔼藹 蕴蘊 薮藪 藓蘚 虏虜 虑慮 虚虛 虫蟲 虽雖 虾蝦 蚀蝕 蚁蟻 蚂螞 蚕蠶 " +
        "蚝蠔 蛊蠱 蛎蠣 蛮蠻 蛰蟄 蜕蛻 蜗蝸 蜡蠟 蝇蠅 蝈蟈 蝉蟬 蝎蠍 蝼螻 蝾蠑 螨蟎 衅釁 衔銜 补補 衬襯 袄襖 " +
        "袅嫋 袜襪 袭襲 装裝 裆襠 裤褲 褛褸 褴襤 见見 观觀 规規 觅覓 视視 览覽 觉覺 觊覬 觐覲 觑覷 觞觴 触觸 " +
        "誉譽 誊謄 计計 订訂 讣訃 认認 讥譏 讨討 让讓 讪訕 讫訖 训訓 议議 讯訊 记記 讲講 讳諱 讴謳 讶訝 讷訥 " +
        "许許 讹訛 论論 讼訟 讽諷 设設 访訪 诀訣 证證 评評 诅詛 识識 诈詐 诉訴 诊診 诋詆 诌謅 词詞 诏詔 译譯 " +
        "诒詒 诓誆 试試 诗詩 诘詰 诙詼 诚誠 诛誅 话話 诞誕 诟詬 诠詮 诡詭 询詢 诣詣 诤諍 该該 详詳 诧詫 诨諢 " +
        "诫誡 诬誣 语語 诮誚 误誤 诰誥 诱誘 诲誨 诳誑 说說 诵誦 请請 诸諸 诹諏 诺諾 读讀 诽誹 课課 诿諉 谀諛 " +
        "谁誰 调調 谄諂 谅諒 谆諄 谈談 谊誼 谋謀 谌諶 谍諜 谎謊 谏諫 谐諧 谑謔 谒謁 谓謂 谔諤 谕諭 谗讒 谘諮 " +
        "谙諳 谚諺 谛諦 谜謎 谟謨 谢謝 谣謠 谤謗 谥諡 谦謙 谧謐 谨謹 谩謾 谪謫 谬謬 谭譚 谱譜 谲譎 谴譴 谶讖 " +
        "贝貝 贞貞 负負 贡貢 财財 责責 贤賢 败敗 账賬 货貨 质質 贩販 贪貪 贫貧 贬貶 购購 贮貯 贯貫 贰貳 贱賤 " +
        "贴貼 贵貴 贷貸 贸貿 费費 贺賀 贻貽 贼賊 贽贄 贾賈 贿賄 赁賃 赂賂 赃贓 资資 赈賑 赊賒 赋賦 赌賭 赎贖 " +
        "赏賞 赐賜 赔賠 赖賴 赘贅 赚賺 赛賽 赝贗 赞贊 赠贈 赡贍 赢贏 赣贛 赵趙 赶趕 趋趨 跃躍 践踐 跷蹺 跻躋 " +
        "踊踴 踌躊 踪蹤 蹑躡 蹒蹣 蹿躥 躏躪 躯軀 车車 轧軋 轨軌 轩軒 转轉 轭軛 轮輪 软軟 轰轟 轴軸 轶軼 轸軫 " +
        "轻輕 轼軾 载載 轿轎 较較 辄輒 辅輔 辆輛 辇輦 辈輩 辉輝 辊輥 辍輟 辎輜 辏輳 辐輻 辑輯 输輸 辔轡 辕轅 " +
        "辖轄 辗輾 辘轆 辙轍 辞辭 辟闢 辩辯 辫辮 边邊 辽遼 达達 迁遷 过過 迈邁 运運 还還 这這 进進 远遠 违違 " +
        "连連 迟遲 迩邇 迹跡 适適 选選 逊遜 递遞 逻邏 遗遺 遥遙 邓鄧 邮郵 邹鄒 邺鄴 邻鄰 郁鬱 郑鄭 酝醞 酱醬 " +
        "酿釀 释釋 里裡 鉴鑒 銮鑾 针針 钉釘 钊釗 钓釣 钗釵 钙鈣 钛鈦 钝鈍 钞鈔 钟鐘 钠鈉 钡鋇 钢鋼 钤鈐 钥鑰 " +
        "钦欽 钧鈞 钨鎢 钩鉤 钮鈕 钰鈺 钱錢 钲鉦 钳鉗 钴鈷 钵鉢 钹鈸 钺鉞 钻鑽 钼鉬 钽鉭 钾鉀 钿鈿 铀鈾 铁鐵 " +
        "铂鉑 铃鈴 铄鑠 铅鉛 铆鉚 铈鈰 铉鉉 铋鉍 铍鈹 铎鐸 铐銬 铑銠 铒鉺 铕銪 铗鋏 铘鏌 铙鐃 铛鐺 铜銅 铝鋁 " +
        "铟銦 铠鎧 铡鍘 铢銖 铣銑 铤鋌 铧鏵 铨銓 铪鉿 铬鉻 铭銘 铮錚 铯銫 铰鉸 铱銥 铲鏟 铳銃 铵銨 银銀 铷銣 " +
        "铸鑄 铺鋪 铼錸 铽鋱 链鏈 铿鏗 销銷 锁鎖 锂鋰 锄鋤 锅鍋 锆鋯 锇鋨 锈鏽 锉銼 锋鋒 锌鋅 锏鐧 锐銳 锑銻 " +
        "锒鋃 锕錒 锖錆 锗鍺 错錯 锚錨 锜錡 锟錕 锡錫 锢錮 锣鑼 锤錘 锥錐 锦錦 锨鍁 锭錠 键鍵 锯鋸 锰錳 锱錙 " +
        "锲鍥 锴鍇 锵鏘 锶鍶 锷鍔 锹鍬 锻鍛 镀鍍 镁鎂 镂鏤 镇鎮 镉鎘 镊鑷 镌鐫 镍鎳 镏鎦 镐鎬 镑鎊 镒鎰 镕鎔 " +
        "镖鏢 镗鏜 镛鏞 镜鏡 镝鏑 镞鏃 镡鐔 镣鐐 镭鐳 镯鐲 镰鐮 镱鐿 镲鑔 镳鑣 镶鑲 长長 门門 闩閂 闪閃 闭閉 " +
        "问問 闯闖 闰閏 闱闈 闲閒 闳閎 间間 闵閔 闷悶 闸閘 闹鬧 闺閨 闻聞 闼闥 闽閩 闾閭 阀閥 阁閣 阂閡 阅閱 " +
        "阆閬 阈閾 阉閹 阊閶 阋鬩 阍閽 阎閻 阏閼 阐闡 阑闌 阔闊 阕闋 阖闔 阗闐 阙闕 队隊 阳陽 阴陰 阵陣 阶階 " +
        "际際 陆陸 陇隴 陈陳 陉陘 陕陝 陨隕 险險 随隨 隐隱 隶隸 隽雋 难難 雏雛 雳靂 雾霧 霁霽 霉黴 霭靄 靓靚 " +
        "静靜 靥靨 鞑韃 韦韋 韧韌 韩韓 韪韙 韫韞 韬韜 韵韻 页頁 顶頂 顷頃 项項 顺順 须須 顼頊 顽頑 顾顧 顿頓 " +
        "颀頎 颁頒 颂頌 预預 颅顱 领領 颇頗 颈頸 颉頡 颊頰 颌頜 颍潁 颏頦 颐頤 频頻 颓頹 颔頷 颖穎 颗顆 题題 " +
        "颙顒 颚顎 颛顓 颜顏 额額 颞顳 颠顛 颡顙 颢顥 颤顫 颦顰 颧顴 风風 飏颺 飑颮 飒颯 飓颶 飕颼 飘飄 飙飆 " +
        "飞飛 飨饗 饥饑 饨飩 饪飪 饬飭 饭飯 饮飲 饯餞 饰飾 饱飽 饲飼 饴飴 饵餌 饶饒 饷餉 饺餃 饼餅 饽餑 饿餓 " +
        "馁餒 馄餛 馅餡 馆館 馈饋 馊餿 馋饞 馍饃 馏餾 馐饈 馒饅 馓饊 馔饌 馕饢 马馬 驭馭 驮馱 驯馴 驰馳 驱驅 " +
        "驳駁 驴驢 驶駛 驷駟 驸駙 驹駒 驺騶 驻駐 驼駝 驽駑 驾駕 驿驛 骀駘 骁驍 骂罵 骄驕 骅驊 骆駱 骇駭 骈駢 " +
        "骊驪 骋騁 验驗 骏駿 骐騏 骑騎 骓騅 骖驂 骗騙 骚騷 骛騖 骜驁 骝騮 骞騫 骠驃 骡騾 骢驄 骤驟 骥驥 骧驤 " +
        "髅髏 髋髖 髌髕 鬓鬢 魇魘 魉魎 鱼魚 鱿魷 鲁魯 鲂魴 鲈鱸 鲋鮒 鲍鮑 鲎鱟 鲑鮭 鲔鮪 鲚鱭 鲛鮫 鲜鮮 鲟鱘 " +
        "鲠鯁 鲢鰱 鲣鰹 鲤鯉 鲥鰣 鲨鯊 鲫鯽 鲭鯖 鲮鯪 鲱鯡 鲲鯤 鲳鯧 鲵鯢 鲶鯰 鲷鯛 鲸鯨 鲻鯔 鲽鰈 鳃鰓 鳄鱷 " +
        "鳅鰍 鳌鰲 鳍鰭 鳎鰨 鳏鰥 鳕鱈 鳖鱉 鳗鰻 鳜鱖 鳝鱔 鳞鱗 鳟鱒 鳢鱧 鸟鳥 鸠鳩 鸡雞 鸢鳶 鸣鳴 鸥鷗 鸦鴉 " +
        "鸨鴇 鸩鴆 鸪鴣 鸫鶇 鸬鸕 鸭鴨 鸮鴞 鸯鴦 鸰鴒 鸱鴟 鸲鴝 鸳鴛 鸵鴕 鸶鷥 鸷鷙 鸸鴯 鸽鴿 鸾鸞 鸿鴻 鹂鸝 " +
        "鹃鵑 鹄鵠 鹅鵝 鹇鷳 鹈鵜 鹉鵡 鹊鵲 鹌鵪 鹏鵬 鹑鶉 鹕鶘 鹗鶚 鹘鶻 鹚鶿 鹛鶥 鹜騖 鹞鷂 鹣鶼 鹤鶴 鹦鸚 " +
        "鹧鷓 鹩鷯 鹪鷦 鹫鷲 鹬鷸 鹭鷺 鹰鷹 鹳鸛 卤鹵 咸鹹 麦麥 麸麩 黄黃 黩黷 鼋鼉 鼍鼉 鼹鼴 齐齊 齿齒 龃齟 " +
        "龄齡 龅齙 龇齜 龈齦 龉齬 龊齪 龋齲 龌齷 龙龍 龚龔 龛龕 龟龜"
    ).split(' ').filter { it.length == 2 }

    // 多繁归一附加单字表（仅用于繁→简回退，不污染简→繁默认字形）
    private val EXTRA_TRAD_TO_SIMP_CHARS: List<Pair<Char, Char>> = listOf(
        '髮' to '发', '乾' to '干', '裏' to '里', '麵' to '面', '錶' to '表',
        '臺' to '台', '颱' to '台', '複' to '复', '範' to '范', '鍾' to '钟',
        '曆' to '历', '繫' to '系', '係' to '系', '準' to '准', '臟' to '脏',
        '鬆' to '松', '闆' to '板', '麴' to '曲', '徵' to '征', '捲' to '卷',
        '緻' to '致', '製' to '制', '藉' to '借', '剋' to '克', '彆' to '别',
        '蔔' to '卜', '佔' to '占', '嚮' to '向', '睏' to '困', '迴' to '回',
        '罈' to '坛', '傢' to '家', '儘' to '尽', '纔' to '才', '摺' to '折',
        '硃' to '朱', '朮' to '术', '衝' to '冲', '穫' to '获', '濛' to '蒙',
        '矇' to '蒙', '綫' to '线', '羣' to '群', '峯' to '峰', '啓' to '启',
        '讚' to '赞', '瞭' to '了', '採' to '采', '醜' to '丑', '餵' to '喂',
        '瀋' to '沈', '糰' to '团', '佈' to '布',
    )

    private val simpToTradCharMap: Map<Char, Char> by lazy {
        buildMap(SIMP_TRAD_PAIRS.size) {
            for (pair in SIMP_TRAD_PAIRS) {
                if (pair[0] != pair[1]) put(pair[0], pair[1])
            }
        }
    }

    private val tradToSimpCharMap: Map<Char, Char> by lazy {
        buildMap(SIMP_TRAD_PAIRS.size + EXTRA_TRAD_TO_SIMP_CHARS.size) {
            for (pair in SIMP_TRAD_PAIRS) {
                if (pair[0] != pair[1]) putIfAbsent(pair[1], pair[0])
            }
            for ((t, s) in EXTRA_TRAD_TO_SIMP_CHARS) {
                putIfAbsent(t, s)
            }
        }
    }

    private val s2tTrie: PhraseTrie by lazy {
        PhraseTrie().apply {
            for ((s, t) in SIMP_TO_TRAD_PHRASES) put(s, t)
        }
    }

    private val t2sTrie: PhraseTrie by lazy {
        PhraseTrie().apply {
            for ((s, t) in SIMP_TO_TRAD_PHRASES) {
                if (t != s) put(t, s)
            }
            // 保护简体本就使用「覆 / 瞭」的词条，不被单字回退误伤
            put("覆蓋", "覆盖")
            put("顛覆", "颠覆")
            put("翻天覆地", "翻天覆地")
            put("全軍覆沒", "全军覆没")
            put("重蹈覆轍", "重蹈覆辙")
            put("瞭望", "瞭望")
        }
    }

    private val t2twpTrie: PhraseTrie by lazy {
        PhraseTrie().apply {
            for ((simp, tw) in TW_IDIOM_PAIRS) {
                val stdTrad = s2tTrie.replace(simp, simpToTradCharMap)
                put(stdTrad, tw)
                put(simp, tw)
            }
        }
    }

    private val twp2sTrie: PhraseTrie by lazy {
        PhraseTrie().apply {
            for ((simp, tw) in TW_IDIOM_PAIRS) {
                put(tw, simp)
            }
        }
    }

    private val t2hkTrie: PhraseTrie by lazy {
        PhraseTrie().apply {
            for ((simp, hk) in HK_IDIOM_PAIRS) {
                val stdTrad = s2tTrie.replace(simp, simpToTradCharMap)
                put(stdTrad, hk)
                put(simp, hk)
            }
        }
    }

    private val hk2sTrie: PhraseTrie by lazy {
        PhraseTrie().apply {
            for ((simp, hk) in HK_IDIOM_PAIRS) {
                put(hk, simp)
            }
        }
    }

    fun fallbackTransliterate(input: String, toTraditional: Boolean): String =
        if (toTraditional) {
            s2tTrie.replace(input, simpToTradCharMap)
        } else {
            t2sTrie.replace(input, tradToSimpCharMap)
        }

    /** 按指定 [Variant] 执行简繁及地区术语互转（可注入平台 ICU 作为基础简繁层）。 */
    fun convertText(
        input: String,
        variant: Variant,
        baseTransliterator: ((text: String, toTraditional: Boolean) -> String)? = null,
    ): String {
        if (input.isEmpty()) return ""
        val baseFn = baseTransliterator ?: ::fallbackTransliterate
        return when (variant) {
            Variant.S2T -> baseFn(input, true)
            Variant.T2S -> baseFn(input, false)
            Variant.S2TWP -> {
                val trad = baseFn(input, true)
                t2twpTrie.replace(trad, TW_CHAR_VARIANTS)
            }
            Variant.TW2SP -> {
                val idiomMapped = twp2sTrie.replace(input, null)
                baseFn(idiomMapped, false)
            }
            Variant.S2HK -> {
                val trad = baseFn(input, true)
                t2hkTrie.replace(trad, HK_CHAR_VARIANTS)
            }
            Variant.HK2S -> {
                val idiomMapped = hk2sTrie.replace(input, null)
                baseFn(idiomMapped, false)
            }
        }
    }

    fun apply(
        events: List<AssEvent>,
        config: Config,
        externalTransliterator: ((text: String, toTraditional: Boolean) -> String)? = null,
    ): Result {
        val selectionOnly = config.selectedIds.isNotEmpty()
        val effectiveVariant = config.effectiveVariant

        var checked = 0
        var changed = 0
        var segmentsChanged = 0

        val updated = events.map { event ->
            if (event.comment) return@map event
            if (selectionOnly && event.id !in config.selectedIds) return@map event
            if (!config.styleFilter.isNullOrEmpty() && event.style != config.styleFilter) return@map event

            checked++
            val blocks = DialogueBlock.parse(event.text).toMutableList()
            var lineChanged = false
            for (i in blocks.indices) {
                val b = blocks[i]
                if (b is DialogueBlock.Plain && b.text.isNotEmpty()) {
                    val out = convertText(b.text, effectiveVariant, externalTransliterator)
                    if (out != b.text) {
                        blocks[i] = DialogueBlock.Plain(out)
                        lineChanged = true
                        segmentsChanged++
                    }
                }
            }
            if (lineChanged) {
                changed++
                event.copy(text = DialogueBlock.toText(blocks))
            } else {
                event
            }
        }

        return Result(
            events = updated,
            checkedLines = checked,
            changedLines = changed,
            changedPlainSegments = segmentsChanged,
        )
    }
}

object PairedPunctuationChecker {

    private data class PairDef(val open: Char, val close: Char, val label: String)

    private val PAIRS = listOf(
        PairDef('(', ')', "()"),
        PairDef('[', ']', "[]"),
        PairDef('{', '}', "{}"),
        PairDef('（', '）', "（）"),
        PairDef('【', '】', "【】"),
        PairDef('《', '》', "《》"),
        PairDef('〈', '〉', "〈〉"),
        PairDef('「', '」', "「」"),
        PairDef('『', '』', "『』"),
        PairDef('“', '”', "“”"),
        PairDef('‘', '’', "‘’"),
    )

    private val CURLY_SINGLE_QUOTE_PAIR_IDX = PAIRS.indexOfFirst { it.open == '‘' }

    data class LineIssue(
        val eventId: Long,
        val rowNumber: Int,
        val textPreview: String,
        val messages: List<String>,
        /** 结构化的问题描述，供界面按语言渲染；[messages] 是其中文文本。 */
        val details: List<Detail> = emptyList(),
    )

    enum class IssueKind { STRAY_CLOSE, UNCLOSED, ASCII_DOUBLE_QUOTE, ASCII_SINGLE_QUOTE }

    data class Detail(val kind: IssueKind, val position: Int = 0, val symbol: String = "")

    private fun Detail.zh(): String = when (kind) {
        IssueKind.STRAY_CLOSE -> "第 ${position + 1} 字符处多余闭合符号 '$symbol'"
        IssueKind.UNCLOSED -> "第 ${position + 1} 字符处未闭合符号 '$symbol'"
        IssueKind.ASCII_DOUBLE_QUOTE -> "未配对的英文双引号 (\")"
        IssueKind.ASCII_SINGLE_QUOTE -> "未配对的英文单引号 (')"
    }

    data class Report(
        val checkedLines: Int,
        val issues: List<LineIssue>,
    ) {
        val ok: Boolean get() = issues.isEmpty()
    }

    internal fun checkTextDetails(strippedText: String): List<Detail> {
        val stack = ArrayDeque<Pair<Int, Int>>() // (pairIdx, charPos)
        var asciiDoubleOpen = false
        var asciiSingleOpen = false
        val details = mutableListOf<Detail>()

        for (pos in strippedText.indices) {
            val ch = strippedText[pos]
            if (ch == '"') {
                asciiDoubleOpen = !asciiDoubleOpen
                continue
            }
            if (ch == '\'') {
                // 跳过英文缩略词如 don't / I'm / it's
                val prevLetter = pos > 0 && strippedText[pos - 1].isLetter()
                val nextLetter = pos + 1 < strippedText.length && strippedText[pos + 1].isLetter()
                if (!prevLetter || !nextLetter) {
                    asciiSingleOpen = !asciiSingleOpen
                }
                continue
            }
            if (ch == '’') {
                // 当栈中无未闭合的左单引号 ‘ (U+2018) 时，字母间的弯右单引号 ’ (U+2019) 视作缩略撇号（don’t / I’m / it’s）
                val hasOpenLeftSingle = stack.any { it.first == CURLY_SINGLE_QUOTE_PAIR_IDX }
                val prevLetter = pos > 0 && strippedText[pos - 1].isLetter()
                val nextLetter = pos + 1 < strippedText.length && strippedText[pos + 1].isLetter()
                if (!hasOpenLeftSingle && prevLetter && nextLetter) {
                    continue
                }
            }
            val openIdx = PAIRS.indexOfFirst { it.open == ch }
            if (openIdx >= 0) {
                stack.addLast(openIdx to pos)
                continue
            }
            val closeIdx = PAIRS.indexOfFirst { it.close == ch }
            if (closeIdx >= 0) {
                if (stack.isEmpty() || stack.last().first != closeIdx) {
                    details += Detail(IssueKind.STRAY_CLOSE, pos, PAIRS[closeIdx].close.toString())
                } else {
                    stack.removeLast()
                }
            }
        }

        for ((pairIdx, pos) in stack) {
            details += Detail(IssueKind.UNCLOSED, pos, PAIRS[pairIdx].open.toString())
        }
        if (asciiDoubleOpen) details += Detail(IssueKind.ASCII_DOUBLE_QUOTE)
        if (asciiSingleOpen) details += Detail(IssueKind.ASCII_SINGLE_QUOTE)
        return details
    }

    fun checkText(strippedText: String): List<String> = checkTextDetails(strippedText).map { it.zh() }

    fun check(
        events: List<AssEvent>,
        selectedIds: Set<Long> = emptySet(),
        styleFilter: String? = null,
    ): Report {
        val selectionOnly = selectedIds.isNotEmpty()
        var checked = 0
        val lineIssues = mutableListOf<LineIssue>()
        events.forEachIndexed { idx, event ->
            if (event.comment) return@forEachIndexed
            if (selectionOnly && event.id !in selectedIds) return@forEachIndexed
            if (!styleFilter.isNullOrEmpty() && event.style != styleFilter) return@forEachIndexed
            checked++
            val details = checkTextDetails(event.strippedText)
            if (details.isNotEmpty()) {
                lineIssues += LineIssue(
                    eventId = event.id,
                    rowNumber = idx + 1,
                    textPreview = event.strippedText.take(48),
                    messages = details.map { it.zh() },
                    details = details,
                )
            }
        }
        return Report(checkedLines = checked, issues = lineIssues)
    }
}

object FuriganaAnnotator {

    const val FURIGANA_MARKER = "{*sgmy-furigana}"
    const val LEGACY_FURIGANA_MARKER = "{sgmy-furigana}"

    private val OCC_KEY_REGEX = Regex("""^@?(\d+)#(\d+)(?::|\s+)(.+)$""")

    enum class Position { ABOVE, BELOW }
    enum class KanaMode { HIRAGANA, KATAKANA }

    data class Config(
        val position: Position = Position.ABOVE,
        val kanaMode: KanaMode = KanaMode.HIRAGANA,
        val sizePercent: Int = 55,
        val outlinePercent: Int = 60,
        val shadowPercent: Int = 60,
        val removeEmptyAnnotations: Boolean = false,
        val selectedIds: Set<Long> = emptySet(),
        val styleFilter: String? = null,
    )

    data class Result(
        val events: List<AssEvent>,
        val checkedLines: Int,
        val changedLines: Int,
        val annotatedLines: Int,
        val removedLines: Int,
    )

    fun isKanji(cp: Int): Boolean =
        cp in 0x3400..0x4DBF ||
            cp in 0x4E00..0x9FFF ||
            cp in 0xF900..0xFAFF ||
            cp in 0x20000..0x2CEAF ||
            cp == 0x3005 // 々

    fun convertKana(text: String, toKatakana: Boolean): String = buildString(text.length) {
        for (ch in text) {
            val code = ch.code
            val mapped = when {
                toKatakana && code in 0x3041..0x3096 -> (code + 0x60).toChar()
                !toKatakana && code in 0x30A1..0x30F6 -> (code - 0x60).toChar()
                else -> ch
            }
            append(mapped)
        }
    }

    /** 提取一段文本中连续出现的汉字词条列表（按出现顺序保留重复，支持 CJK Ext B–F 补充平面）。 */
    fun collectKanjiOccurrences(strippedText: String): List<String> {
        val terms = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < strippedText.length) {
            val cp = strippedText.codePointAt(i)
            val charCount = Character.charCount(cp)
            if (isKanji(cp)) {
                cur.appendCodePoint(cp)
            } else if (cur.isNotEmpty()) {
                terms += cur.toString()
                cur.setLength(0)
            }
            i += charCount
        }
        if (cur.isNotEmpty()) terms += cur.toString()
        return terms
    }

    /** 生成初始词条模板（格式：`@行号#序号:汉字=` 与去重词条 `汉字=`），供用户在面板填写读音。 */
    fun buildReadingTemplate(
        events: List<AssEvent>,
        existingReadingsText: String = "",
        selectedIds: Set<Long> = emptySet(),
        styleFilter: String? = null,
        kanaMode: KanaMode = KanaMode.HIRAGANA,
        sectionComment: String = "# --- Per-occurrence overrides (optional) ---",
    ): String {
        val parsed = parseReadingsMap(existingReadingsText)
        val selectionOnly = selectedIds.isNotEmpty()
        val toKatakana = kanaMode == KanaMode.KATAKANA
        val globalTerms = linkedSetOf<String>()
        val perLineEntries = mutableListOf<String>()

        events.forEachIndexed { index, e ->
            if (e.comment) return@forEachIndexed
            if (selectionOnly && e.id !in selectedIds) return@forEachIndexed
            if (!styleFilter.isNullOrEmpty() && e.style != styleFilter) return@forEachIndexed
            val base = stripExistingFurigana(e.text).first
            val plain = AssEvent(text = base).strippedText
            val terms = collectKanjiOccurrences(plain)
            terms.forEachIndexed { occIdx, term ->
                globalTerms += term
                val occKey = "@${index + 1}#${occIdx + 1}:$term"
                val valStr = parsed[occKey] ?: parsed[term] ?: ""
                perLineEntries += "$occKey=${convertKana(valStr, toKatakana)}"
            }
        }

        return buildString {
            for (term in globalTerms) {
                val valStr = parsed[term] ?: ""
                appendLine("$term=${convertKana(valStr, toKatakana)}")
            }
            if (perLineEntries.isNotEmpty() && globalTerms.isNotEmpty() && sectionComment.isNotBlank()) {
                val header = if (sectionComment.trimStart().startsWith("#")) sectionComment else "# $sectionComment"
                appendLine(header)
            }
            for (entry in perLineEntries) appendLine(entry)
        }.trimEnd()
    }

    /** 解析读音映射，同时支持 `@row#occ:kanji=reading` 与 `row#occ kanji=reading` 两种写法。 */
    fun parseReadingsMap(rawText: String): Map<String, String> = buildMap {
        for (rawLine in rawText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val rawKey = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim()
            if (rawKey.isEmpty()) continue
            val occMatch = OCC_KEY_REGEX.matchEntire(rawKey)
            val normalizedKey = if (occMatch != null) {
                "@${occMatch.groupValues[1]}#${occMatch.groupValues[2]}:${occMatch.groupValues[3].trim()}"
            } else {
                rawKey
            }
            put(normalizedKey, value)
        }
    }

    private fun isFuriganaSegment(segment: String): Boolean =
        segment.startsWith(FURIGANA_MARKER) || segment.startsWith(LEGACY_FURIGANA_MARKER)

    /** 剥离此前由本工具生成的假名层（同时识别 `{*sgmy-furigana}` 与 `{sgmy-furigana}`，支持多 `\N` 行逐行还原）。 */
    fun stripExistingFurigana(text: String): Pair<String, Boolean> {
        if (!text.contains(FURIGANA_MARKER) && !text.contains(LEGACY_FURIGANA_MARKER)) {
            return text to false
        }
        val segments = text.split("\\N")
        val kept = mutableListOf<String>()
        var hadFurigana = false
        var prevWasFurigana = false
        for (seg in segments) {
            if (isFuriganaSegment(seg)) {
                hadFurigana = true
                prevWasFurigana = true
            } else {
                val cleaned = if (prevWasFurigana) seg.removePrefix("{\\r}") else seg
                kept += cleaned
                prevWasFurigana = false
            }
        }
        if (!hadFurigana) {
            // 兜底处理未按 \N 分隔的内嵌标记
            val marker = if (text.contains(FURIGANA_MARKER)) FURIGANA_MARKER else LEGACY_FURIGANA_MARKER
            val idx = text.indexOf(marker)
            return if (idx == 0) {
                text.removePrefix(marker).removePrefix("{\\r}") to true
            } else {
                text.substring(0, idx).removeSuffix("\\N") to true
            }
        }
        return kept.joinToString("\\N") to true
    }

    private data class RubySegment(val text: String, val isRuby: Boolean)

    /**
     * 解析复合汉字词条读音：优先匹配 `@行#次:词` 逐处覆盖与整词定义，
     * 未定义整词时执行贪心最长前缀子词拆解（例如 `東京大学` → `東京` + `大学`）。
     */
    private fun resolveKanjiTermSegments(
        term: String,
        occKey: String,
        readings: Map<String, String>,
    ): List<RubySegment> {
        val exact = readings[occKey]?.takeIf { it.isNotEmpty() }
            ?: readings[term]?.takeIf { it.isNotEmpty() }
        if (exact != null) return listOf(RubySegment(exact, isRuby = true))

        // 收集所有码点边界以保证补充平面汉字安全切分
        val boundaries = ArrayList<Int>(term.length + 1)
        var pos = 0
        while (pos < term.length) {
            boundaries += pos
            pos += Character.charCount(term.codePointAt(pos))
        }
        boundaries += term.length

        val out = mutableListOf<RubySegment>()
        val matchedRuby = StringBuilder()
        val unmatchedKanji = StringBuilder()

        fun flushRuby() {
            if (matchedRuby.isNotEmpty()) {
                out += RubySegment(matchedRuby.toString(), isRuby = true)
                matchedRuby.setLength(0)
            }
        }

        fun flushUnmatched() {
            if (unmatchedKanji.isNotEmpty()) {
                out += RubySegment(unmatchedKanji.toString(), isRuby = false)
                unmatchedKanji.setLength(0)
            }
        }

        var bIdx = 0
        while (bIdx < boundaries.lastIndex) {
            val startOffset = boundaries[bIdx]
            var matchedEndIdx = -1
            var matchedReading: String? = null
            for (endIdx in boundaries.lastIndex downTo bIdx + 1) {
                val endOffset = boundaries[endIdx]
                if (endOffset == term.length && startOffset == 0) continue
                val sub = term.substring(startOffset, endOffset)
                val subReading = readings[sub]?.takeIf { it.isNotEmpty() }
                if (subReading != null) {
                    matchedEndIdx = endIdx
                    matchedReading = subReading
                    break
                }
            }
            if (matchedEndIdx > bIdx && matchedReading != null) {
                flushUnmatched()
                matchedRuby.append(matchedReading)
                bIdx = matchedEndIdx
            } else {
                flushRuby()
                unmatchedKanji.append(term, startOffset, boundaries[bIdx + 1])
                bIdx++
            }
        }
        flushRuby()
        flushUnmatched()
        return out
    }

    fun apply(
        script: AssScript,
        readingsText: String,
        config: Config,
    ): Result {
        val rawMap = parseReadingsMap(readingsText)
        val toKatakana = config.kanaMode == KanaMode.KATAKANA
        val readings = rawMap.mapValues { (_, v) -> convertKana(v, toKatakana) }
        val selectionOnly = config.selectedIds.isNotEmpty()

        var checked = 0
        var changed = 0
        var annotated = 0
        var removed = 0

        val updated = script.events.mapIndexed { idx, event ->
            if (event.comment) return@mapIndexed event
            if (selectionOnly && event.id !in config.selectedIds) return@mapIndexed event
            if (!config.styleFilter.isNullOrEmpty() && event.style != config.styleFilter) return@mapIndexed event

            checked++
            val (baseText, hadFurigana) = stripExistingFurigana(event.text)
            val baseStyle = script.styles.firstOrNull { it.name == event.style } ?: AssStyle()
            val baseFs = baseStyle.fontSize.roundToInt()
            val rubyFs = (baseStyle.fontSize * config.sizePercent / 100.0).roundToInt().coerceAtLeast(8)
            val rubyBord = ((baseStyle.outlineWidth * config.outlinePercent / 100.0) * 10.0).roundToInt() / 10.0
            val rubyShad = ((baseStyle.shadowWidth * config.shadowPercent / 100.0) * 10.0).roundToInt() / 10.0

            val fullPlain = AssEvent(text = baseText).strippedText
            if (collectKanjiOccurrences(fullPlain).isEmpty()) {
                if (hadFurigana && config.removeEmptyAnnotations) {
                    removed++
                    changed++
                    return@mapIndexed event.copy(text = baseText)
                }
                return@mapIndexed event
            }

            // 按 \N 逐行构造对齐注音层，确保多行字幕的每一行假名紧贴对应正文行上/下方
            val baseLines = baseText.split("\\N")
            var occCounter = 0
            var hasAnyReading = false
            val outputSegments = mutableListOf<String>()
            var prevSegWasRuby = false

            for (rawLine in baseLines) {
                val plainLine = AssEvent(text = rawLine).strippedText
                var lineHasReading = false
                val rubyBuilder = StringBuilder()
                rubyBuilder.append("{\\fs$rubyFs\\bord$rubyBord\\shad$rubyShad}")

                var scan = 0
                while (scan < plainLine.length) {
                    val cp = plainLine.codePointAt(scan)
                    if (isKanji(cp)) {
                        val termStart = scan
                        while (scan < plainLine.length && isKanji(plainLine.codePointAt(scan))) {
                            scan += Character.charCount(plainLine.codePointAt(scan))
                        }
                        val term = plainLine.substring(termStart, scan)
                        occCounter++
                        val occKey = "@${idx + 1}#$occCounter:$term"
                        val resolvedSegments = resolveKanjiTermSegments(term, occKey, readings)
                        for (seg in resolvedSegments) {
                            if (seg.isRuby) {
                                lineHasReading = true
                                hasAnyReading = true
                                rubyBuilder.append("{\\alpha&H00&\\fs$rubyFs}").append(seg.text)
                            } else {
                                rubyBuilder.append("{\\alpha&HFF&\\fs$baseFs}").append(seg.text)
                            }
                        }
                    } else {
                        val nonKanjiStart = scan
                        while (scan < plainLine.length && !isKanji(plainLine.codePointAt(scan))) {
                            scan += Character.charCount(plainLine.codePointAt(scan))
                        }
                        val seg = plainLine.substring(nonKanjiStart, scan)
                        rubyBuilder.append("{\\alpha&HFF&\\fs$baseFs}").append(seg)
                    }
                }

                if (lineHasReading) {
                    if (config.position == Position.ABOVE) {
                        outputSegments += "$FURIGANA_MARKER$rubyBuilder"
                        outputSegments += "{\\r}$rawLine"
                        prevSegWasRuby = false
                    } else {
                        outputSegments += if (prevSegWasRuby) "{\\r}$rawLine" else rawLine
                        outputSegments += "$FURIGANA_MARKER$rubyBuilder"
                        prevSegWasRuby = true
                    }
                } else {
                    outputSegments += if (prevSegWasRuby) "{\\r}$rawLine" else rawLine
                    prevSegWasRuby = false
                }
            }

            val newText = when {
                hasAnyReading -> {
                    annotated++
                    outputSegments.joinToString("\\N")
                }
                hadFurigana && config.removeEmptyAnnotations -> {
                    removed++
                    baseText
                }
                else -> event.text
            }

            if (newText != event.text) {
                changed++
                event.copy(text = newText)
            } else {
                event
            }
        }

        return Result(
            events = updated,
            checkedLines = checked,
            changedLines = changed,
            annotatedLines = annotated,
            removedLines = removed,
        )
    }
}
