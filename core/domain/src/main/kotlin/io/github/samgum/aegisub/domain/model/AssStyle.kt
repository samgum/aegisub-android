package io.github.samgum.aegisub.domain.model

/** ASS/SSA 样式（V4+ 字段）。alignment 以 \an 1-9 记。
 *  — 伤感咩吖
 */
data class AssStyle(
    val name: String = "Default",
    val font: String = "Arial",
    val fontSize: Double = 48.0,
    val primary: AssColor = AssColor.WHITE,
    val secondary: AssColor = AssColor.RED,
    val outline: AssColor = AssColor.BLACK,
    val shadow: AssColor = AssColor.BLACK,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikeout: Boolean = false,
    val scaleX: Double = 100.0,
    val scaleY: Double = 100.0,
    val spacing: Double = 0.0,
    val angle: Double = 0.0,
    val borderStyle: Int = 1,
    val outlineWidth: Double = 2.0,
    val shadowWidth: Double = 2.0,
    val alignment: Int = 2,
    val margins: Margins = Margins.ZERO,
    val encoding: Int = 1,
) {
    fun toStyleLine(): String = "Style: " + listOf(
        AssEvent.sanitizeField(name), AssEvent.sanitizeField(font), fontSize.formatNum(),
        primary.toAssString(), secondary.toAssString(), outline.toAssString(), shadow.toAssString(),
        bold.toInt(), italic.toInt(), underline.toInt(), strikeout.toInt(),
        scaleX.formatNum(), scaleY.formatNum(), spacing.formatNum(), angle.formatNum(),
        borderStyle, outlineWidth.formatNum(), shadowWidth.formatNum(), alignment,
        margins.left, margins.right, margins.vertical, encoding,
    ).joinToString(",")

    /** 序列化为 SSA v4 `[V4 Styles]` 样式行（18 列，TertiaryColour 与 AlphaLevel 按惯例写 0/阴影色，Alignment 使用 SSA 编号）。 */
    fun toSsaStyleLine(): String = "Style: " + listOf(
        AssEvent.sanitizeField(name), AssEvent.sanitizeField(font), fontSize.formatNum(),
        primary.toAssString(), secondary.toAssString(), shadow.toAssString(), outline.toAssString(),
        bold.toInt(), italic.toInt(),
        borderStyle, outlineWidth.formatNum(), shadowWidth.formatNum(), AssStyle.assToSsa(alignment),
        margins.left, margins.right, margins.vertical, 0, encoding,
    ).joinToString(",")

    companion object {
        private fun Boolean.toInt() = if (this) -1 else 0
        private fun Double.formatNum() =
            if (this % 1.0 == 0.0) this.toLong().toString() else this.toString()

        /** 解析 `Style: ...` 行（参数可含或不带 "Style:" 前缀）。 */
        fun parse(line: String): AssStyle = parse(line, ssa = false, formatFields = null)

        /**
         * 解析 `Style: ...` 行。
         * @param ssa 该行是否来自 `[V4 Styles]`（SSA v4）：Alignment 使用 SSA 编号并转换为 \an，颜色允许十进制。
         * @param formatFields 该段 `Format:` 行给出的字段名（可为空）。提供时按字段名取值，而不是按位置。
         */
        fun parse(line: String, ssa: Boolean, formatFields: List<String>?): AssStyle {
            val body = line.trim().let {
                if (it.startsWith("Style:", ignoreCase = true)) it.substringAfter(":").trim() else it
            }
            val f = body.split(",").map { it.trim() }
            fun b(i: Int) = i < f.size && (f[i] == "-1" || f[i].equals("true", true) || ((f[i].toIntOrNull() ?: 0) >= 600))
            fun d(i: Int) = f.getOrNull(i)?.toDoubleOrNull() ?: 0.0
            fun n(i: Int) = f.getOrNull(i)?.toIntOrNull() ?: 0
            fun c(i: Int) = AssColor.parseAss(f.getOrElse(i) { "" })

            val fields = formatFields?.map { it.trim().lowercase().replace(" ", "") }
            fun idx(name: String, fallback: Int) = fields?.indexOf(name)?.takeIf { it >= 0 } ?: fallback

            // SSA v4（无 Format 行时）固定 18 列：
            // Name,Fontname,Fontsize,PrimaryColour,SecondaryColour,TertiaryColour,OutlineColour,Bold,Italic,
            // BorderStyle,Outline,Shadow,Alignment,MarginL,MarginR,MarginV,AlphaLevel,Encoding
            val isSsaLayout = if (fields != null) {
                fields.contains("tertiarycolour") || fields.contains("alphalevel")
            } else {
                ssa && f.size < 23
            }
            if (!isSsaLayout && f.size < 23) {
                require(f.size >= 23) { "Invalid Style line, expected >=23 fields, got ${f.size}" }
            }

            if (isSsaLayout) {
                val iPrimary = idx("primarycolour", 3)
                val iSecondary = idx("secondarycolour", 4)
                val iOutline = idx("outlinecolour", 6)
                val iBold = idx("bold", 7)
                val iItalic = idx("italic", 8)
                val iBorderStyle = idx("borderstyle", 9)
                val iOutlineW = idx("outline", 10)
                val iShadowW = idx("shadow", 11)
                val iAlign = idx("alignment", 12)
                val iML = idx("marginl", 13)
                val iMR = idx("marginr", 14)
                val iMV = idx("marginv", 15)
                val iEnc = idx("encoding", 17)
                val outlineColor = c(iOutline)
                return AssStyle(
                    name = f.getOrElse(0) { "Default" }, font = f.getOrElse(1) { "Arial" }, fontSize = d(2),
                    primary = c(iPrimary), secondary = c(iSecondary),
                    outline = outlineColor, shadow = outlineColor,
                    bold = b(iBold), italic = iItalic < f.size && (f[iItalic] == "-1" || f[iItalic].equals("true", true)),
                    underline = false, strikeout = false,
                    borderStyle = n(iBorderStyle), outlineWidth = d(iOutlineW), shadowWidth = d(iShadowW),
                    alignment = ssaToAss(n(iAlign)),
                    margins = Margins(n(iML), n(iMR), n(iMV)), encoding = n(iEnc),
                )
            }

            val iPrimary = idx("primarycolour", 3)
            val iSecondary = idx("secondarycolour", 4)
            val iOutline = idx("outlinecolour", 5)
            val iBack = idx("backcolour", 6)
            val iBold = idx("bold", 7)
            val iItalic = idx("italic", 8)
            val iUnder = idx("underline", 9)
            val iStrike = idx("strikeout", 10)
            val iSx = idx("scalex", 11)
            val iSy = idx("scaley", 12)
            val iSpacing = idx("spacing", 13)
            val iAngle = idx("angle", 14)
            val iBorderStyle = idx("borderstyle", 15)
            val iOutlineW = idx("outline", 16)
            val iShadowW = idx("shadow", 17)
            val iAlign = idx("alignment", 18)
            val iML = idx("marginl", 19)
            val iMR = idx("marginr", 20)
            val iMV = idx("marginv", 21)
            val iEnc = idx("encoding", 22)
            return AssStyle(
                name = f[0], font = f[1], fontSize = d(2),
                primary = c(iPrimary), secondary = c(iSecondary),
                outline = c(iOutline), shadow = c(iBack),
                bold = b(iBold), italic = iItalic < f.size && (f[iItalic] == "-1" || f[iItalic].equals("true", true)),
                underline = iUnder < f.size && (f[iUnder] == "-1" || f[iUnder].equals("true", true)),
                strikeout = iStrike < f.size && (f[iStrike] == "-1" || f[iStrike].equals("true", true)),
                scaleX = d(iSx), scaleY = d(iSy), spacing = d(iSpacing), angle = d(iAngle),
                borderStyle = n(iBorderStyle), outlineWidth = d(iOutlineW), shadowWidth = d(iShadowW),
                alignment = if (ssa) ssaToAss(n(iAlign)) else n(iAlign),
                margins = Margins(n(iML), n(iMR), n(iMV)), encoding = n(iEnc),
            )
        }

        /** \an(1-9) → SSA。对齐 Aegisub 源码 AssStyle::AssToSsa（含 default→2）。 */
        fun assToSsa(assAlign: Int): Int = when (assAlign) {
            1 -> 1; 2 -> 2; 3 -> 3; 4 -> 9; 5 -> 10; 6 -> 11; 7 -> 5; 8 -> 6; 9 -> 7
            else -> 2
        }
        /** SSA → \an(1-9)。对齐 Aegisub 源码 AssStyle::SsaToAss。SSA 合法值为 1,2,3,5,6,7,9,10,11。 */
        fun ssaToAss(ssaAlign: Int): Int = when (ssaAlign) {
            1 -> 1; 2 -> 2; 3 -> 3; 5 -> 7; 6 -> 8; 7 -> 9; 9 -> 4; 10 -> 5; 11 -> 6
            else -> 2
        }
    }
}
