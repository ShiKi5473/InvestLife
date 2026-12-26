package tw.com.investlife.util

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.math.BigDecimal

private val VALID_THOUSANDS_NUMBER_REGEX = Regex("""^[+-]?\d{1,3}(?:[,，]\d{3})*(?:\.\d+)?$""")

/**
 * 統一將使用者輸入的數值字串轉為 [BigDecimal]（僅接受合法千分位位置之半／全形逗號，避免「52,3」被誤認為 523）。
 */
fun String.toDecimalInputOrNull(): BigDecimal? {
    val trimmed = trim()
    if (trimmed.isEmpty()) return null
    val hasComma = ',' in trimmed || '，' in trimmed
    if (hasComma && !VALID_THOUSANDS_NUMBER_REGEX.matches(trimmed)) return null
    return trimmed.replace(",", "").replace("，", "").toBigDecimalOrNull()
}

/**
 * 金額欄位即時千分位顯示轉換（僅影響視覺顯示，不改寫底層輸入字串，避免干擾表單 dirty 比對）。
 */
class ThousandsSeparatorVisualTransformation : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.isEmpty()) {
            return TransformedText(text, OffsetMapping.Identity)
        }

        val dotIndex = raw.indexOf('.')
        val hasMinus = raw.startsWith('-')
        val intStart = if (hasMinus) 1 else 0
        val intEnd = if (dotIndex >= 0) dotIndex else raw.length
        val intPart = raw.substring(intStart, intEnd)

        if (intPart.isEmpty() || !intPart.all { it.isDigit() } || intPart.length <= 3) {
            return TransformedText(text, OffsetMapping.Identity)
        }

        val formatted = StringBuilder(raw.length + intPart.length / 3)
        val origToTrans = IntArray(raw.length + 1)
        val transToOrigList = mutableListOf<Int>()

        if (hasMinus) {
            origToTrans[0] = 0
            formatted.append('-')
            transToOrigList.add(0)
        }

        val intLen = intPart.length
        for (i in 0 until intLen) {
            val origIdx = intStart + i
            if (i > 0 && (intLen - i) % 3 == 0) {
                formatted.append(',')
                transToOrigList.add(origIdx)
            }
            origToTrans[origIdx] = formatted.length
            formatted.append(intPart[i])
            transToOrigList.add(origIdx)
        }

        for (origIdx in intEnd until raw.length) {
            origToTrans[origIdx] = formatted.length
            formatted.append(raw[origIdx])
            transToOrigList.add(origIdx)
        }
        origToTrans[raw.length] = formatted.length
        transToOrigList.add(raw.length)

        val transToOrig = transToOrigList.toIntArray()
        val maxOrig = raw.length
        val maxTrans = formatted.length

        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int =
                origToTrans[offset.coerceIn(0, maxOrig)]

            override fun transformedToOriginal(offset: Int): Int =
                transToOrig[offset.coerceIn(0, maxTrans)]
        }

        return TransformedText(AnnotatedString(formatted.toString()), mapping)
    }
}
