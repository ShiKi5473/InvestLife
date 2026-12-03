package tw.com.investlife.domain.ai

import tw.com.investlife.domain.input.ChineseNumberParser
import tw.com.investlife.domain.model.LedgerDraft
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 數字可追溯原因分類。
 */
enum class NumericTraceReason {
    EXACT_MATCH,
    LOT_TO_SHARES_X1000,
    DERIVED_PRICE_TOTAL_DIV_SHARES,
    OCR_ZERO_NORMALIZED,
    ROUNDING_TOLERANCE,
}

/**
 * 單一欄位的數字溯源記錄。
 */
data class NumericTraceEntry(
    val fieldName: String,
    val value: BigDecimal,
    val reason: NumericTraceReason,
    val requiresUserReview: Boolean = false,
)

/**
 * 無法追溯回原始輸入或容差範圍的數字（可能為模型幻覺）。
 */
data class UngroundedNumber(
    val fieldName: String,
    val value: BigDecimal,
)

/**
 * 數字一致性核對結果（Fail-closed）。
 */
sealed class NumericVerificationResult {
    data class Verified(
        val traces: List<NumericTraceEntry>,
        val warnings: List<String> = emptyList(),
    ) : NumericVerificationResult()

    data class Rejected(
        val ungrounded: List<UngroundedNumber>,
        val traces: List<NumericTraceEntry> = emptyList(),
    ) : NumericVerificationResult()
}

/**
 * 純 Kotlin + BigDecimal 數字一致性與容差核對器：
 * 確保端側 LLM 輸出的所有金融數字皆可追溯回原始輸入、受控單位換算或容差範圍內。
 */
object NumericConsistencyVerifier {

    private val SHARES_PER_LOT = BigDecimal(1000)
    private val HALF_LOT_SHARES = BigDecimal(500)

    private val ARABIC_NUMBER_REGEX = Regex("""-?\d+(?:,\d{3})*(?:\.\d+)?""")
    private val MIXED_OR_CHINESE_NUM_REGEX = Regex(
        """(?:\d+(?:,\d{3})*(?:\.\d+)?[十拾百佰千仟萬億][零〇一壹二兩貳三參四肆五伍六陸七柒八捌九玖0-9]*)|[零〇一壹二兩貳三參四肆五伍六陸七柒八捌九玖十拾百佰千仟萬億點半]+""",
    )
    private val COMBINED_LOT_SHARE_REGEX = Regex("""([0-9.,，．點零〇一壹二兩貳三參四肆五伍六陸七柒八捌九玖十拾百佰千仟]+)\s*[張章]\s*([0-9.,，．點零〇一壹二兩貳三參四肆五伍六陸七柒八捌九玖十拾百佰千仟]+)\s*股""")
    private val HALF_LOT_EXT_REGEX = Regex("""([0-9.,，．點零〇一壹二兩貳三參四肆五伍六陸七柒八捌九玖十拾百佰千仟]+)\s*[張章]半""")
    private val LOT_ONLY_REGEX = Regex("""([0-9.,，．點零〇一壹二兩貳三參四肆五伍六陸七柒八捌九玖十拾百佰千仟]+)\s*[張章]""")
    private val OCR_CORRUPTED_NUMBER_REGEX = Regex("""[0-9Oo]+(?:,[0-9Oo]{3})*(?:\.[0-9Oo]+)?""")
    private val LINE_LIST_ORDINAL_PREFIX = Regex("""(?m)^\s*\d{1,2}\.\s+""")

    private val CHINESE_DIGIT_MAP: Map<Char, Char> = mapOf(
        '零' to '0', '〇' to '0',
        '一' to '1', '壹' to '1',
        '二' to '2', '兩' to '2', '貳' to '2',
        '三' to '3', '參' to '3',
        '四' to '4', '肆' to '4',
        '五' to '5', '伍' to '5',
        '六' to '6', '陸' to '6',
        '七' to '7', '柒' to '7',
        '八' to '8', '捌' to '8',
        '九' to '9', '玖' to '9',
    )

    private val CHINESE_UNIT_CHARS = setOf('十', '拾', '百', '佰', '千', '仟', '萬', '億')

    internal data class ExtractedSourceNumbers(
        val directNumbers: List<BigDecimal>,
        val lotSharesNumbers: List<BigDecimal>,
        val ocrNormalizedNumbers: List<BigDecimal>,
    )

    fun verifyLedgerDrafts(
        rawInput: String,
        drafts: List<LedgerDraft>,
        allowOcrZeroCorrection: Boolean = false,
        derivedPriceRelativeTolerance: BigDecimal = BigDecimal("0.001"),
        derivedPriceAbsoluteTolerance: BigDecimal = BigDecimal.ONE,
    ): NumericVerificationResult {
        val sources = extractSourceNumbers(rawInput, allowOcrZeroCorrection)
        val traces = mutableListOf<NumericTraceEntry>()
        val ungrounded = mutableListOf<UngroundedNumber>()
        val warnings = mutableListOf<String>()

        drafts.forEachIndexed { index, draft ->
            val prefix = if (drafts.size > 1) "items[$index]." else ""
            when (draft) {
                is LedgerDraft.TradeDraft -> {
                    draft.shares?.let { shares ->
                        verifyField(
                            fieldName = "${prefix}shares",
                            value = shares,
                            directPool = sources.directNumbers,
                            lotSharesPool = sources.lotSharesNumbers,
                            ocrPool = sources.ocrNormalizedNumbers,
                            allowLotConversion = true,
                            allowOcrCorrection = allowOcrZeroCorrection,
                            traces = traces,
                            ungrounded = ungrounded,
                            warnings = warnings,
                        )
                    }
                    draft.price?.let { price ->
                        val matched = tryDirectOrOcrMatch(
                            fieldName = "${prefix}price",
                            value = price,
                            directPool = sources.directNumbers,
                            ocrPool = sources.ocrNormalizedNumbers,
                            allowOcrCorrection = allowOcrZeroCorrection,
                            traces = traces,
                            warnings = warnings,
                        )
                        if (!matched) {
                            val shares = draft.shares
                            val derivedFromTotal = if (shares != null && shares.signum() > 0) {
                                findDerivedTotalAmount(
                                    price = price,
                                    shares = shares,
                                    directPool = sources.directNumbers,
                                    relativeTolerance = derivedPriceRelativeTolerance,
                                    absoluteTolerance = derivedPriceAbsoluteTolerance,
                                )
                            } else {
                                null
                            }
                            if (derivedFromTotal != null) {
                                traces += NumericTraceEntry(
                                    fieldName = "${prefix}price",
                                    value = price,
                                    reason = NumericTraceReason.DERIVED_PRICE_TOTAL_DIV_SHARES,
                                    requiresUserReview = true,
                                )
                                warnings += "${prefix}price (${price.toPlainString()}) 係由總價 ${derivedFromTotal.toPlainString()} ÷ ${shares!!.toPlainString()} 股推算，請覆核"
                            } else {
                                ungrounded += UngroundedNumber("${prefix}price", price)
                            }
                        }
                    }
                }

                is LedgerDraft.DividendDraft -> {
                    draft.cashPerShare?.let { v ->
                        verifySimpleField("${prefix}cashPerShare", v, sources, allowOcrZeroCorrection, traces, ungrounded, warnings)
                    }
                    draft.stockPerShare?.let { v ->
                        verifySimpleField("${prefix}stockPerShare", v, sources, allowOcrZeroCorrection, traces, ungrounded, warnings)
                    }
                    draft.heldShares?.let { v ->
                        verifyField(
                            fieldName = "${prefix}heldShares",
                            value = v,
                            directPool = sources.directNumbers,
                            lotSharesPool = sources.lotSharesNumbers,
                            ocrPool = sources.ocrNormalizedNumbers,
                            allowLotConversion = true,
                            allowOcrCorrection = allowOcrZeroCorrection,
                            traces = traces,
                            ungrounded = ungrounded,
                            warnings = warnings,
                        )
                    }
                    draft.nhiFee?.let { v ->
                        verifySimpleField("${prefix}nhiFee", v, sources, allowOcrZeroCorrection, traces, ungrounded, warnings)
                    }
                    draft.remittanceFee?.let { v ->
                        verifySimpleField("${prefix}remittanceFee", v, sources, allowOcrZeroCorrection, traces, ungrounded, warnings)
                    }
                }

                is LedgerDraft.CashFlowDraft -> {
                    draft.amount?.let { v ->
                        verifySimpleField("${prefix}amount", v, sources, allowOcrZeroCorrection, traces, ungrounded, warnings)
                    }
                }
            }
        }

        return if (ungrounded.isEmpty()) {
            NumericVerificationResult.Verified(traces = traces, warnings = warnings)
        } else {
            NumericVerificationResult.Rejected(ungrounded = ungrounded, traces = traces)
        }
    }

    /**
     * 核對健檢解讀（PortfolioFacts 敘述）內出現的所有數字，禁止模型無中生有數字。
     */
    fun verifyFactsNarrative(
        factsNumbers: Set<BigDecimal>,
        narrativeText: String,
        allowedIdentifiers: Set<String> = emptySet(),
        roundingTolerance: BigDecimal = BigDecimal("0.05"),
    ): NumericVerificationResult {
        val sanitized = LINE_LIST_ORDINAL_PREFIX.replace(narrativeText, "")
        val normalized = normalizeFullWidth(sanitized)
        val traces = mutableListOf<NumericTraceEntry>()
        val ungrounded = mutableListOf<UngroundedNumber>()

        var idx = 0
        for (match in ARABIC_NUMBER_REGEX.findAll(normalized)) {
            val rawToken = match.value.replace(",", "")
            if (rawToken in allowedIdentifiers) continue
            val value = rawToken.toBigDecimalOrNull() ?: continue
            val fieldName = "narrative[${idx++}]"
            if (factsNumbers.any { it.compareTo(value) == 0 }) {
                traces += NumericTraceEntry(fieldName, value, NumericTraceReason.EXACT_MATCH)
            } else if (factsNumbers.any { it.subtract(value).abs().compareTo(roundingTolerance) <= 0 }) {
                traces += NumericTraceEntry(fieldName, value, NumericTraceReason.ROUNDING_TOLERANCE)
            } else {
                ungrounded += UngroundedNumber(fieldName, value)
            }
        }

        return if (ungrounded.isEmpty()) {
            NumericVerificationResult.Verified(traces = traces)
        } else {
            NumericVerificationResult.Rejected(ungrounded = ungrounded, traces = traces)
        }
    }

    internal fun extractSourceNumbers(
        rawInput: String,
        allowOcrZeroCorrection: Boolean,
    ): ExtractedSourceNumbers {
        val normalized = normalizeFullWidth(rawInput)
        val direct = mutableListOf<BigDecimal>()
        val lotShares = mutableListOf<BigDecimal>()
        val ocrNormalized = mutableListOf<BigDecimal>()

        // 1. 阿拉伯數字（含千分位、小數、負數）
        for (match in ARABIC_NUMBER_REGEX.findAll(normalized)) {
            val cleaned = match.value.replace(",", "")
            cleaned.toBigDecimalOrNull()?.let { direct += it }
        }

        // 2. 中文數字、混合阿拉伯大單位（如「8萬」「1.5萬」「2萬5」）與口語逐字數字（如「二一零」-> 210）
        for (match in MIXED_OR_CHINESE_NUM_REGEX.findAll(normalized)) {
            val token = match.value
            if (token == "半") {
                direct += BigDecimal("0.5")
                continue
            }
            ChineseNumberParser.parse(token)?.let { direct += it }
            parseSpokenDigitSequence(token)?.let { direct += it }
        }

        // 3. 張數換算成股數（× 1000）
        for (match in COMBINED_LOT_SHARE_REGEX.findAll(normalized)) {
            val lots = parseFlexibleNumber(match.groupValues[1])
            val extra = parseFlexibleNumber(match.groupValues[2])
            if (lots != null && extra != null) {
                lotShares += lots.multiply(SHARES_PER_LOT).add(extra)
            }
        }
        for (match in HALF_LOT_EXT_REGEX.findAll(normalized)) {
            val lots = parseFlexibleNumber(match.groupValues[1])
            if (lots != null) {
                lotShares += lots.add(BigDecimal("0.5")).multiply(SHARES_PER_LOT)
            }
        }
        if (normalized.contains("半張") || normalized.contains("半章")) {
            lotShares += HALF_LOT_SHARES
        }
        for (match in LOT_ONLY_REGEX.findAll(normalized)) {
            val lots = parseFlexibleNumber(match.groupValues[1])
            if (lots != null && lots.signum() > 0) {
                lotShares += lots.multiply(SHARES_PER_LOT)
            }
        }

        // 4. OCR O -> 0 受控正規化（僅當含至少一個真實數字與 O/o 時才納入）
        if (allowOcrZeroCorrection) {
            for (match in OCR_CORRUPTED_NUMBER_REGEX.findAll(normalized)) {
                val raw = match.value
                val hasDigit = raw.any { it in '0'..'9' }
                val hasO = raw.any { it == 'O' || it == 'o' }
                if (hasDigit && hasO) {
                    val fixed = raw.replace("O", "0").replace("o", "0").replace(",", "")
                    fixed.toBigDecimalOrNull()?.let { ocrNormalized += it }
                }
            }
        }

        return ExtractedSourceNumbers(
            directNumbers = direct,
            lotSharesNumbers = lotShares,
            ocrNormalizedNumbers = ocrNormalized,
        )
    }

    private fun verifySimpleField(
        fieldName: String,
        value: BigDecimal,
        sources: ExtractedSourceNumbers,
        allowOcrCorrection: Boolean,
        traces: MutableList<NumericTraceEntry>,
        ungrounded: MutableList<UngroundedNumber>,
        warnings: MutableList<String>,
    ) {
        verifyField(
            fieldName = fieldName,
            value = value,
            directPool = sources.directNumbers,
            lotSharesPool = sources.lotSharesNumbers,
            ocrPool = sources.ocrNormalizedNumbers,
            allowLotConversion = false,
            allowOcrCorrection = allowOcrCorrection,
            traces = traces,
            ungrounded = ungrounded,
            warnings = warnings,
        )
    }

    private fun verifyField(
        fieldName: String,
        value: BigDecimal,
        directPool: List<BigDecimal>,
        lotSharesPool: List<BigDecimal>,
        ocrPool: List<BigDecimal>,
        allowLotConversion: Boolean,
        allowOcrCorrection: Boolean,
        traces: MutableList<NumericTraceEntry>,
        ungrounded: MutableList<UngroundedNumber>,
        warnings: MutableList<String>,
    ) {
        if (tryDirectOrOcrMatch(
                fieldName = fieldName,
                value = value,
                directPool = directPool,
                ocrPool = ocrPool,
                allowOcrCorrection = allowOcrCorrection,
                traces = traces,
                warnings = warnings,
            )
        ) {
            return
        }
        if (allowLotConversion && lotSharesPool.any { it.compareTo(value) == 0 }) {
            traces += NumericTraceEntry(fieldName, value, NumericTraceReason.LOT_TO_SHARES_X1000)
            return
        }
        ungrounded += UngroundedNumber(fieldName, value)
    }

    private fun tryDirectOrOcrMatch(
        fieldName: String,
        value: BigDecimal,
        directPool: List<BigDecimal>,
        ocrPool: List<BigDecimal>,
        allowOcrCorrection: Boolean,
        traces: MutableList<NumericTraceEntry>,
        warnings: MutableList<String>,
    ): Boolean {
        if (directPool.any { it.compareTo(value) == 0 }) {
            traces += NumericTraceEntry(fieldName, value, NumericTraceReason.EXACT_MATCH)
            return true
        }
        if (allowOcrCorrection && ocrPool.any { it.compareTo(value) == 0 }) {
            traces += NumericTraceEntry(
                fieldName = fieldName,
                value = value,
                reason = NumericTraceReason.OCR_ZERO_NORMALIZED,
                requiresUserReview = true,
            )
            warnings += "$fieldName (${value.toPlainString()}) 經 OCR O→0 修正推導，請覆核"
            return true
        }
        return false
    }

    private fun findDerivedTotalAmount(
        price: BigDecimal,
        shares: BigDecimal,
        directPool: List<BigDecimal>,
        relativeTolerance: BigDecimal,
        absoluteTolerance: BigDecimal,
    ): BigDecimal? {
        val impliedTotal = price.multiply(shares)
        for (candidateTotal in directPool) {
            if (candidateTotal.signum() <= 0) continue
            val diff = impliedTotal.subtract(candidateTotal).abs()
            val relBound = candidateTotal.abs().multiply(relativeTolerance).setScale(6, RoundingMode.HALF_UP)
            val bound = if (relBound.compareTo(absoluteTolerance) > 0) relBound else absoluteTolerance
            if (diff.compareTo(bound) <= 0) {
                return candidateTotal
            }
        }
        return null
    }

    private fun parseFlexibleNumber(raw: String): BigDecimal? {
        ChineseNumberParser.parse(raw)?.let { return it }
        return parseSpokenDigitSequence(raw)
    }

    private fun parseSpokenDigitSequence(token: String): BigDecimal? {
        if (token.length !in 2..6) return null
        if (token.any { it in CHINESE_UNIT_CHARS || it == '點' || it == '半' }) return null
        val sb = StringBuilder(token.length)
        for (ch in token) {
            val digit = CHINESE_DIGIT_MAP[ch] ?: return null
            sb.append(digit)
        }
        return sb.toString().toBigDecimalOrNull()
    }

    private fun normalizeFullWidth(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                in '０'..'９' -> sb.append(('0'.code + (ch.code - '０'.code)).toChar())
                '．' -> sb.append('.')
                '，' -> sb.append(',')
                '\u3000' -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
