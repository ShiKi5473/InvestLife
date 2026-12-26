package tw.com.investlife.domain.input

import java.math.BigDecimal

/**
 * 解析繁體中文數字、阿拉伯數字與混合金額／數量表達式為精確 [BigDecimal]。
 *
 * 支援格式範例：
 * - 純阿拉伯數字：`1050`、`0.5`、`1.5`、`50,000`
 * - 混合單位：`5萬`、`1.5萬`、`2.5千`、`3百`、`3萬5000`、`1百50萬`、`0點5`
 * - 中文數字：`一千零五十`、`兩張` 裡的 `兩`、`三百`、`十五`、`零點五`、`半`
 * - 逐字念出的數字：`二零五` -> 205
 * - 台灣口語尾數縮寫（前無「零」時）：`一萬五` -> 15000、`兩千五` -> 2500、`三百五` -> 350、`十萬五` -> 105000
 */
object ChineseNumberParser {

    private val digitMap: Map<Char, Int> = mapOf(
        '零' to 0, '〇' to 0,
        '一' to 1, '壹' to 1,
        '二' to 2, '兩' to 2, '貳' to 2,
        '三' to 3, '參' to 3,
        '四' to 4, '肆' to 4,
        '五' to 5, '伍' to 5,
        '六' to 6, '陸' to 6,
        '七' to 7, '柒' to 7,
        '八' to 8, '捌' to 8,
        '九' to 9, '玖' to 9,
    )

    private val smallUnitMap: Map<Char, Long> = mapOf(
        '十' to 10L, '拾' to 10L,
        '百' to 100L, '佰' to 100L,
        '千' to 1000L, '仟' to 1000L,
    )

    private val bigUnitMap: Map<Char, Long> = mapOf(
        '萬' to 10_000L,
        '億' to 100_000_000L,
    )

    fun normalizeNumberText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                in '０'..'９' -> sb.append(('0'.code + (ch.code - '０'.code)).toChar())
                '．' -> sb.append('.')
                '，', ',' -> Unit
                '\u3000', ' ' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    fun parse(raw: String): BigDecimal? {
        val normalized = normalizeNumberText(raw)
        if (normalized.isEmpty()) return null
        if (normalized == "半") return BigDecimal("0.5")

        // 純阿拉伯數字（不允許負數或科學記號等非標準格式）
        if (ARABIC_DECIMAL_REGEX.matches(normalized)) {
            return normalized.toBigDecimalOrNull()?.let(::normalizeScale)
        }

        // 含小數點：「點」或「.」
        val dotIdx = normalized.indexOfFirst { it == '點' || it == '.' }
        if (dotIdx >= 0) {
            val intPartRaw = normalized.substring(0, dotIdx)
            val fracPartRaw = normalized.substring(dotIdx + 1)
            if (fracPartRaw.isEmpty()) return null
            // 若「.」後還有「萬／億／千／百」等單位（例如 1.5萬），交由混合單位處理
            if (normalized[dotIdx] == '.' && fracPartRaw.any { it in smallUnitMap || it in bigUnitMap }) {
                return parseMixedOrChinese(normalized)
            }
            val intVal = if (intPartRaw.isEmpty()) {
                BigDecimal.ZERO
            } else {
                parseMixedOrChinese(intPartRaw) ?: return null
            }
            val fracDigits = parseFractionDigits(fracPartRaw) ?: return null
            if (intVal.stripTrailingZeros().scale() > 0) return null
            val combined = "${intVal.setScale(0).toPlainString()}.$fracDigits"
            return combined.toBigDecimalOrNull()?.let(::normalizeScale)
        }

        return parseMixedOrChinese(normalized)
    }

    private fun parseFractionDigits(raw: String): String? {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch in '0'..'9' -> sb.append(ch)
                ch != '兩' && digitMap.containsKey(ch) -> sb.append(digitMap.getValue(ch))
                else -> return null
            }
        }
        return sb.toString().takeIf { it.isNotEmpty() }
    }

    private fun parseMixedOrChinese(text: String): BigDecimal? {
        // 小數只搭配單一單位，例如 "1.5萬"、"2.5千"
        DECIMAL_WITH_UNIT_REGEX.matchEntire(text)?.let { match ->
            val unit = unitFactor(match.groupValues[2].first()) ?: return null
            return normalizeScale(BigDecimal(match.groupValues[1]).multiply(BigDecimal.valueOf(unit)))
        }
        return parseInteger(text)?.let { BigDecimal.valueOf(it) }
    }

    private fun unitFactor(ch: Char): Long? = smallUnitMap[ch] ?: bigUnitMap[ch]

    /**
     * 解析中文或夾雜阿拉伯數字的整數，例如「三百五十」「1百50萬」「3萬5000」；單位順序不合理時回傳 null。
     */
    private fun parseInteger(text: String): Long? {
        if (text.isEmpty()) return null
        if (text.all { it in '0'..'9' }) {
            return text.toLongOrNull()
        }
        if (text.none { unitFactor(it) != null }) {
            return parseDigitSequence(text)
        }

        var total = 0L
        var section = 0L
        var currentNumber: Long? = null
        var lastUnit = Long.MAX_VALUE
        var lastBigUnit = Long.MAX_VALUE
        var sawZero = false

        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch in '0'..'9' -> {
                    if (currentNumber != null) return null
                    val start = i
                    while (i < text.length && text[i] in '0'..'9') i++
                    val num = text.substring(start, i).toLongOrNull() ?: return null
                    if (num >= lastUnit) return null
                    // 「1千05」的 05 等同「零五」，不套用尾數縮寫
                    if (ch == '0') sawZero = true
                    currentNumber = num
                    continue
                }
                digitMap.containsKey(ch) -> {
                    if (currentNumber != null) return null
                    val d = digitMap.getValue(ch).toLong()
                    if (d == 0L) sawZero = true else currentNumber = d
                }
                smallUnitMap.containsKey(ch) -> {
                    val unit = smallUnitMap.getValue(ch)
                    if (section > 0L && unit >= lastUnit) return null
                    val factor = currentNumber ?: if (unit == 10L && !sawZero && section == 0L) 1L else return null
                    section += factor * unit
                    currentNumber = null
                    lastUnit = unit
                    sawZero = false
                }
                bigUnitMap.containsKey(ch) -> {
                    val unit = bigUnitMap.getValue(ch)
                    val inner = section + (currentNumber ?: 0L)
                    if (inner == 0L || unit >= lastBigUnit) return null
                    total += inner * unit
                    section = 0L
                    currentNumber = null
                    lastUnit = unit
                    lastBigUnit = unit
                    sawZero = false
                }
                else -> return null
            }
            i++
        }

        // 處理結尾的台灣口語縮寫（前無「零」且緊接在十倍以上的單位之後）：
        // 一萬五 -> 15000；兩千五 -> 2500；三百五 -> 350；一千零五 -> 1005
        if (currentNumber != null) {
            val trailingAddition = if (!sawZero && lastUnit >= 100L && currentNumber in 1L..9L) {
                currentNumber * (lastUnit / 10L)
            } else {
                currentNumber
            }
            section += trailingAddition
        }

        return (total + section).takeIf { it > 0L }
    }

    /**
     * 逐字念出的數字，例如「二零五」-> 205。「二三」可能是二或三，不當成 23。
     */
    private fun parseDigitSequence(text: String): Long? {
        val digits = text.map { digitMap[it] ?: return null }
        val isSpokenSequence = '兩' !in text && (digits.size >= 3 || 0 in digits)
        if (digits.size > 1 && !isSpokenSequence) return null
        return digits.joinToString("").toLongOrNull()
    }

    internal fun normalizeScale(value: BigDecimal): BigDecimal {
        val stripped = value.stripTrailingZeros()
        return if (stripped.scale() <= 0) stripped.setScale(0) else stripped
    }

    private val ARABIC_DECIMAL_REGEX = Regex("""\d+(?:\.\d+)?""")
    private val DECIMAL_WITH_UNIT_REGEX = Regex("""(\d+\.\d+)([十拾百佰千仟萬億])""")
}
