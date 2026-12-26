package tw.com.investlife.domain.input

import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.util.Locale

/**
 * @property lastPrice 最近一次已知股價，只用來發現「數字抓錯欄位」這類離譜的成交價，不會寫進帳本。
 */
data class StockLookupEntry(
    val symbol: String,
    val name: String,
    val lastPrice: BigDecimal? = null,
) {
    /**
     * 成交價與最近股價是否差到不合理。半年以前的交易可能真的差很多，不做判斷。
     */
    fun isPriceFarFromLast(price: BigDecimal, tradeDate: LocalDate?, today: LocalDate): Boolean {
        val reference = lastPrice?.takeIf { it.signum() > 0 } ?: return false
        if (tradeDate != null && tradeDate.isBefore(today.minusMonths(RECENT_MONTHS))) return false
        val ratio = price.divide(reference, 4, RoundingMode.HALF_UP)
        return ratio > MAX_PRICE_RATIO || ratio < MIN_PRICE_RATIO
    }

    companion object {
        /** 台股沒有股價到這個水準；超過時必定是把金額當成了股價 */
        val MAX_PLAUSIBLE_PRICE: BigDecimal = BigDecimal(30_000)

        private const val RECENT_MONTHS = 6L
        private val MAX_PRICE_RATIO = BigDecimal(2)
        private val MIN_PRICE_RATIO = BigDecimal("0.5")
    }
}

enum class DraftField {
    INTENT,
    STOCK_SYMBOL,
    TRADE_TYPE,
    SHARES,
    PRICE,
    CASH_PER_SHARE,
    CASH_FLOW_TYPE,
    AMOUNT,
    DATE,
}

data class FieldAmbiguity(
    val field: DraftField,
    val rawText: String,
    val candidates: List<StockLookupEntry>,
)

data class ParseResult(
    val rawInput: String,
    val draft: LedgerDraft?,
    val missingFields: List<DraftField> = emptyList(),
    val ambiguities: List<FieldAmbiguity> = emptyList(),
    val rejectionMessage: String? = null,
    val needsLotCheck: Boolean = false,
    /** 欄位都有值但不確定對不對的原因，或留空的原因 */
    val warnings: List<String> = emptyList(),
) {
    val isComplete: Boolean
        get() = draft != null &&
            missingFields.isEmpty() &&
            ambiguities.isEmpty() &&
            warnings.isEmpty() &&
            rejectionMessage == null

    val isFailureForLogging: Boolean
        get() = !isComplete
}

/**
 * 規則式繁體中文自然語言記帳解析器（純 Kotlin、無副作用、不寫入任何資料）。
 *
 * 看不懂或有兩種解讀時，欄位留空並在 [ParseResult.warnings] 說明，不替使用者猜。
 */
object LedgerIntentParser {

    fun defaultCatalog(): List<StockLookupEntry> =
        TwStockCatalog.seeds.map { StockLookupEntry(it.symbol.uppercase(), it.name) }

    fun parse(
        input: String,
        catalog: List<StockLookupEntry> = defaultCatalog(),
        today: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
    ): ParseResult {
        val normalized = normalizeInput(input)
        if (normalized.isBlank()) {
            return ParseResult(
                rawInput = input,
                draft = null,
                missingFields = listOf(DraftField.INTENT),
            )
        }

        // 1. 優先拒絕未實作償還融資的資券當沖
        for (keyword in REJECTED_DAY_TRADE_KEYWORDS) {
            if (normalized.contains(keyword)) {
                return ParseResult(
                    rawInput = input,
                    draft = null,
                    rejectionMessage = "目前還不能記資券當沖，請改用一般買賣或現股當沖輸入",
                )
            }
        }

        val working = StringBuilder(normalized)

        // 2. 明確備註擷取（僅辨識「備註：...」）
        val note = extractExplicitNote(working)

        // 3. 日期解析（未指定時預設今天；看不懂時留空）
        val warnings = mutableListOf<String>()
        val spokenDate = extractDate(working, today, warnings)
        blankOutMatches(working, CLOCK_TIME_REGEX)

        // 4. 固定動作詞對照（最長優先，不推測俚語）
        val intent = detectIntent(working)
            ?: return ParseResult(
                rawInput = input,
                draft = null,
                missingFields = listOf(DraftField.INTENT),
            )

        val recordDate = if (intent is DetectedIntent.Dividend) {
            resolveExDate(spokenDate, today, warnings)
        } else {
            resolvePastDate(spokenDate, today, warnings)
        }

        val dedupCatalog = deduplicateCatalog(catalog)

        return when (intent) {
            is DetectedIntent.Rejected -> ParseResult(
                rawInput = input,
                draft = null,
                rejectionMessage = intent.message,
            )

            is DetectedIntent.CashFlow -> parseCashFlow(
                rawInput = input,
                working = working,
                date = recordDate,
                note = note,
                action = intent,
                warnings = warnings,
            )

            is DetectedIntent.Dividend -> parseDividend(
                rawInput = input,
                working = working,
                date = recordDate,
                stockDividendOnly = intent.stockDividendOnly,
                catalog = dedupCatalog,
                warnings = warnings,
            )

            is DetectedIntent.Trade -> parseTrade(
                rawInput = input,
                working = working,
                date = recordDate,
                today = today,
                note = note,
                tradeType = intent.tradeType,
                catalog = dedupCatalog,
                warnings = warnings,
            )
        }
    }

    private sealed interface DetectedIntent {
        data class CashFlow(val type: CashFlowType?, val isWithdrawal: Boolean) : DetectedIntent
        data class Dividend(val stockDividendOnly: Boolean) : DetectedIntent
        data class Trade(val tradeType: TradeType) : DetectedIntent
        data class Rejected(val message: String) : DetectedIntent
    }

    private class CashFlowActionRule(pattern: String, val type: CashFlowType?) {
        val regex = Regex(pattern)
        val isWithdrawal: Boolean =
            type == null || type == CashFlowType.WITHDRAW_PROFIT || type == CashFlowType.WITHDRAW_CAPITAL
    }

    private class TradeActionRule(pattern: String, val tradeType: TradeType) {
        val regex = Regex(pattern)
    }

    private fun detectIntent(working: StringBuilder): DetectedIntent? {
        val text = working.toString()

        // 先檢查資金異動（確保「回補提領」優先於交易的「回補」）
        for (rule in CASH_FLOW_ACTIONS) {
            val match = rule.regex.find(text) ?: continue
            if (!rule.isWithdrawal && WITHDRAWAL_WORD_REGEX.containsMatchIn(text.removeRange(match.range))) {
                return DetectedIntent.Rejected("同時提到存入和提領，看不出是哪一種，請分開輸入")
            }
            blankOutSpan(working, match.range.first, match.range.last + 1)
            return DetectedIntent.CashFlow(type = rule.type, isWithdrawal = rule.isWithdrawal)
        }

        // 再檢查交易關鍵字（需優先於「配股」等詞之前不會衝突；惟注意不要被股票名稱誤觸）
        val afterCashCheck = working.toString()
        for (rule in TRADE_ACTIONS) {
            val match = rule.regex.find(afterCashCheck) ?: continue
            blankOutSpan(working, match.range.first, match.range.last + 1)
            val oppositeSide = if (rule.tradeType.isBuySide) "賣" else "買"
            if (working.contains(oppositeSide)) {
                return DetectedIntent.Rejected("句子裡同時有買和賣，一次只能記一筆，請分開輸入")
            }
            return DetectedIntent.Trade(applyCreditWord(working, rule.tradeType))
        }

        // 檢查股利關鍵字（保留字串供後續擷取「配息 0.5」「配股 0.2」等數值）
        val hasCashDivKeyword = CASH_DIVIDEND_KEYWORDS.any { afterCashCheck.contains(it) }
        val hasStockDivKeyword = STOCK_DIVIDEND_KEYWORDS.any { afterCashCheck.contains(it) }
        if (hasCashDivKeyword || hasStockDivKeyword) {
            return DetectedIntent.Dividend(stockDividendOnly = hasStockDivKeyword && !hasCashDivKeyword)
        }

        return null
    }

    /**
     * 「融資」「當沖」等字沒有緊接在買賣前面時（例如「2603 當沖 兩張 210 買」），仍要反映在交易類型上。
     */
    private fun applyCreditWord(working: StringBuilder, tradeType: TradeType): TradeType {
        val isBuy = when (tradeType) {
            TradeType.BUY_CASH -> true
            TradeType.SELL_CASH -> false
            else -> return tradeType
        }
        for ((word, types) in CREDIT_WORDS) {
            val match = word.find(working) ?: continue
            blankOutSpan(working, match.range.first, match.range.last + 1)
            return if (isBuy) types.first else types.second
        }
        return tradeType
    }

    private fun parseCashFlow(
        rawInput: String,
        working: StringBuilder,
        date: LocalDate?,
        note: String?,
        action: DetectedIntent.CashFlow,
        warnings: MutableList<String>,
    ): ParseResult {
        blankOutMatches(working, COST_REGEX)
        blankOutAccountNumbers(working)
        val amount = extractCashFlowAmount(working, warnings)
        warnAboutUnusedNumbers(working, warnings)
        val missing = buildList {
            if (action.type == null) add(DraftField.CASH_FLOW_TYPE)
            if (amount == null) add(DraftField.AMOUNT)
            if (date == null) add(DraftField.DATE)
        }
        val draft = LedgerDraft.CashFlowDraft(
            type = action.type,
            amount = amount,
            date = date,
            note = note,
            isWithdrawal = action.isWithdrawal,
        )
        return ParseResult(
            rawInput = rawInput,
            draft = draft,
            missingFields = missing,
            warnings = warnings,
        )
    }

    /**
     * 帳號不是金額。「存入帳戶50000」裡的數字卻是金額，因此只寫「帳戶」時要另外還有數字才當成帳號。
     */
    private fun blankOutAccountNumbers(working: StringBuilder) {
        blankOutMatches(working, ACCOUNT_NUMBER_REGEX)
        val match = LOOSE_ACCOUNT_NUMBER_REGEX.find(working.toString()) ?: return
        val withoutAccount = StringBuilder(working)
        blankOutSpan(withoutAccount, match.range.first, match.range.last + 1)
        if (remainingNumbers(withoutAccount).isNotEmpty()) {
            blankOutSpan(working, match.range.first, match.range.last + 1)
        }
    }

    private fun parseDividend(
        rawInput: String,
        working: StringBuilder,
        date: LocalDate?,
        stockDividendOnly: Boolean,
        catalog: List<StockLookupEntry>,
        warnings: MutableList<String>,
    ): ParseResult {
        val isReceivedTotal = RECEIVED_TOTAL_REGEX.containsMatchIn(working)
        blankOutMatches(working, COST_REGEX)
        var stockResolution = resolveCertainStock(working, catalog)

        // 先擷取明確「每股」配息／配股金額（最無歧義）
        var cashPerShare = extractDividendPerShare(working, EXPLICIT_PER_SHARE_CASH_PATTERNS, allowStockCodeLike = true)
        var stockPerShare = extractDividendPerShare(working, EXPLICIT_PER_SHARE_STOCK_PATTERNS, allowStockCodeLike = true)

        // 若還沒抓到，嘗試通用「每股 <數字>」
        if (cashPerShare == null && stockPerShare == null) {
            val genericPerShare = extractDividendPerShare(working, GENERIC_PER_SHARE_PATTERNS, allowStockCodeLike = true)
            if (genericPerShare != null) {
                if (stockDividendOnly) stockPerShare = genericPerShare else cashPerShare = genericPerShare
            }
        }

        // 再擷取沒說「每股」的「配息／配股 <數值>」（排除 4 碼股票代號），數字太大時其實是領到的總額
        if (cashPerShare == null) {
            cashPerShare = extractDividendPerShare(working, EXPLICIT_CASH_DIV_PATTERNS)
                ?.takeUnless { isDividendTotal(it, maxCashPerShare(stockResolution, catalog), isReceivedTotal, warnings) }
        }
        if (stockPerShare == null) {
            stockPerShare = extractDividendPerShare(working, EXPLICIT_STOCK_DIV_PATTERNS)
                ?.takeUnless { isDividendTotal(it, MAX_STOCK_PER_SHARE, isReceivedTotal, warnings) }
        }

        // 移除剩餘股利關鍵字與輔助詞，方便後續解析代號與尾數金額
        for (kw in ALL_DIVIDEND_CLEANUP_KEYWORDS) {
            stripAllOccurrences(working, kw)
        }

        // 可選持有股數（僅帶「張」或「股」單位時擷取）
        val heldShares = extractShares(working)

        // 若仍未取得每股金額，依序嘗試「X元」／「X塊」與剩餘裸數字
        val dollarAmount = if (cashPerShare == null && stockPerShare == null && warnings.none { it == DIVIDEND_TOTAL_WARNING }) {
            extractDollarAmount(working)
        } else {
            null
        }
        if (stockResolution == null) {
            stockResolution = resolveByPartialName(working, catalog) ?: resolveByBareCode(working, catalog)
        }
        if (cashPerShare == null && stockPerShare == null && warnings.none { it == DIVIDEND_TOTAL_WARNING }) {
            val limit = if (stockDividendOnly) MAX_STOCK_PER_SHARE else maxCashPerShare(stockResolution, catalog)
            val perShare = (dollarAmount ?: extractOnlyRemainingNumber(working, "每股金額", warnings))
                ?.takeUnless { isDividendTotal(it, limit, isReceivedTotal, warnings) }
            if (stockDividendOnly) stockPerShare = perShare else cashPerShare = perShare
        }
        warnAboutUnusedNumbers(working, warnings)

        val resolvedStock = stockResolution ?: resolveUncertainName(working, catalog)
        val missing = buildList {
            if (resolvedStock.symbol == null) add(DraftField.STOCK_SYMBOL)
            if (cashPerShare == null && stockPerShare == null) add(DraftField.CASH_PER_SHARE)
            if (date == null) add(DraftField.DATE)
        }

        val draft = LedgerDraft.DividendDraft(
            stockSymbol = resolvedStock.symbol,
            stockName = resolvedStock.name,
            exDate = date,
            payDate = null,
            cashPerShare = cashPerShare,
            stockPerShare = stockPerShare,
            heldShares = heldShares,
        )

        return ParseResult(
            rawInput = rawInput,
            draft = draft,
            missingFields = missing,
            ambiguities = resolvedStock.ambiguities,
            warnings = warnings,
        )
    }

    /**
     * 每股現金股利的合理上限。高價股一股可以配上百元，低價股配不到股價那麼多，所以有股價時以股價為準。
     */
    private fun maxCashPerShare(stock: StockResolution?, catalog: List<StockLookupEntry>): BigDecimal {
        val lastPrice = stock?.symbol
            ?.let { symbol -> catalog.firstOrNull { it.symbol == symbol } }
            ?.lastPrice
            ?.takeIf { it.signum() > 0 }
            ?: return MAX_CASH_PER_SHARE
        return MAX_CASH_PER_SHARE.min(lastPrice).max(lastPrice.multiply(HIGH_PRICED_STOCK_MAX_YIELD))
    }

    /**
     * 「股利入帳 4990 元」講的是領到的總額；當成每股金額會讓股利放大上千倍。
     */
    private fun isDividendTotal(
        value: BigDecimal,
        maxPerShare: BigDecimal,
        isReceivedTotal: Boolean,
        warnings: MutableList<String>,
    ): Boolean {
        val isTotal = value > maxPerShare || (isReceivedTotal && value >= BigDecimal.TEN)
        if (isTotal) warnings += DIVIDEND_TOTAL_WARNING
        return isTotal
    }

    private fun parseTrade(
        rawInput: String,
        working: StringBuilder,
        date: LocalDate?,
        today: LocalDate,
        note: String?,
        tradeType: TradeType,
        catalog: List<StockLookupEntry>,
        warnings: MutableList<String>,
    ): ParseResult {
        // 1. 先移除手續費、稅與總金額，避免被當成成交價
        blankOutMatches(working, COST_REGEX)
        val totalAmount = extractTotalAmount(working)

        // 2. 先認股票名稱與一看就知道的代號；「統一10張」「台灣50」這類名稱含數字，要在讀數字之前處理
        val certainStock = resolveCertainStock(working, catalog)

        // 3. 帶單位的數量（張／股／半張／組合如 1張500股）與價格（@1050、成交價 1050、1050元）
        val shares = extractShares(working)
        var price = extractExplicitTradePrice(working)

        // 4. 剩下的裸數字：有股名時一定是價格，沒有股名時才可能是代號
        val stockResolution = certainStock
            ?: resolveByPartialName(working, catalog)
            ?: resolveByBareCode(working, catalog)
            ?: resolveUncertainName(working, catalog)
        if (price == null) {
            price = extractOnlyRemainingNumber(working, "成交價", warnings)
        }

        val checked = checkTradePrice(price, totalAmount, shares, working, warnings)
        val entry = stockResolution.symbol?.let { symbol -> catalog.firstOrNull { it.symbol == symbol } }
        if (checked != null && entry != null && entry.isPriceFarFromLast(checked, date, today)) {
            warnings += "成交價 ${formatNumber(checked)} 和${entry.name}最近股價 ${formatNumber(entry.lastPrice!!)} 差很多，請確認"
        }

        val missing = buildList {
            if (stockResolution.symbol == null) add(DraftField.STOCK_SYMBOL)
            if (shares == null) add(DraftField.SHARES)
            if (checked == null) add(DraftField.PRICE)
            if (date == null) add(DraftField.DATE)
        }

        val draft = LedgerDraft.TradeDraft(
            stockSymbol = stockResolution.symbol,
            stockName = stockResolution.name,
            tradeType = tradeType,
            shares = shares,
            price = checked,
            date = date,
            note = note,
        )

        return ParseResult(
            rawInput = rawInput,
            draft = draft,
            missingFields = missing,
            ambiguities = stockResolution.ambiguities,
            needsLotCheck = tradeType == TradeType.SELL_CASH,
            warnings = warnings,
        )
    }

    /**
     * 用總金額核對成交價；只有總金額時換算成單價並提醒確認。
     */
    private fun checkTradePrice(
        price: BigDecimal?,
        statedTotal: BigDecimal?,
        shares: BigDecimal?,
        working: StringBuilder,
        warnings: MutableList<String>,
    ): BigDecimal? {
        val isPriceActuallyTotal = price != null && price >= StockLookupEntry.MAX_PLAUSIBLE_PRICE
        val total = statedTotal ?: price?.takeIf { isPriceActuallyTotal }
        if (price != null && !isPriceActuallyTotal) {
            val expectedTotal = shares?.multiply(price)
            warnAboutUnusedNumbers(working, warnings, explainedTotal = expectedTotal)
            if (total != null && expectedTotal != null && !isCloseTo(total, expectedTotal)) {
                warnings += "總金額 ${formatNumber(total)} 和股數 × 成交價 ${formatNumber(expectedTotal)} 對不起來，請確認"
            }
            return price
        }
        warnAboutUnusedNumbers(working, warnings)
        if (total == null) return null
        val derived = shares?.let { total.divide(it, 6, RoundingMode.HALF_UP) }
            ?.takeIf { it.stripTrailingZeros().scale() <= 2 && it.signum() > 0 }
            ?.let(ChineseNumberParser::normalizeScale)
        warnings += if (derived != null) {
            "成交價是用總金額 ${formatNumber(total)} ÷ ${formatNumber(shares)} 股算出來的，請確認"
        } else {
            "只有總金額 ${formatNumber(total)}，請填成交價"
        }
        return derived
    }

    private fun isCloseTo(actual: BigDecimal, expected: BigDecimal): Boolean =
        actual.subtract(expected).abs() <= expected.multiply(TOTAL_TOLERANCE)

    private fun warnAboutUnusedNumbers(
        working: StringBuilder,
        warnings: MutableList<String>,
        explainedTotal: BigDecimal? = null,
    ) {
        val unused = remainingNumbers(working)
            .filterNot { (_, value) -> explainedTotal != null && isCloseTo(value, explainedTotal) }
        for ((match, _) in unused) {
            blankOutSpan(working, match.range.first, match.range.last + 1)
        }
        if (unused.isNotEmpty()) {
            warnings += "「${unused.joinToString("、") { (match, _) -> match.value.trim() }}」沒有用到，請確認有沒有漏記"
        }
    }

    private fun extractExplicitNote(working: StringBuilder): String? {
        val match = EXPLICIT_NOTE_REGEX.find(working.toString()) ?: return null
        val noteText = match.groupValues[1].trim()
        blankOutSpan(working, match.range.first, match.range.last + 1)
        return noteText.takeIf { it.isNotEmpty() }
    }

    private fun extractDate(working: StringBuilder, today: LocalDate, warnings: MutableList<String>): SpokenDate? {
        val spoken = LedgerDateParser.find(working.toString(), today) ?: return null
        blankOutSpan(working, spoken.range.first, spoken.range.last + 1)
        if (spoken.date == null) {
            warnings += "看不懂日期「${spoken.rawText}」是哪一天，請在表單選擇"
        }
        while (true) {
            val extra = LedgerDateParser.find(working.toString(), today) ?: break
            blankOutSpan(working, extra.range.first, extra.range.last + 1)
            if (extra.date != spoken.date) {
                warnings += "還提到另一個日期「${extra.rawText}」，沒有用到"
            }
        }
        return spoken
    }

    /**
     * 成交與出入金一定已經發生，不接受未來的日期；沒提到日期就是今天。
     */
    private fun resolvePastDate(spoken: SpokenDate?, today: LocalDate, warnings: MutableList<String>): LocalDate? {
        if (spoken == null) return today
        val date = spoken.date ?: return null
        if (date.isAfter(today)) {
            warnings += "日期 $date 在今天之後，請在表單重新選擇"
            return null
        }
        // 只差幾天卻被當成去年，多半是打錯日期
        if (spoken.upcoming != null && date.isBefore(today.minusMonths(LONG_AGO_MONTHS))) {
            warnings += "「${spoken.rawText}」今年還沒到，先當作 $date，請確認日期"
        }
        return date
    }

    /**
     * 除息日可以是已公告、還沒到的日子，沒寫年份時取最近的那一天。
     */
    private fun resolveExDate(spoken: SpokenDate?, today: LocalDate, warnings: MutableList<String>): LocalDate? {
        if (spoken == null) return today
        val upcoming = spoken.upcoming ?: return spoken.date
        warnings += "「${spoken.rawText}」先當作還沒到的 $upcoming，請確認日期"
        return upcoming
    }

    private fun extractCashFlowAmount(working: StringBuilder, warnings: MutableList<String>): BigDecimal? {
        // 比對的是字串副本，把數字塗掉之後訊息裡才還讀得到原文
        NEGATIVE_NUMBER_REGEX.find(working.toString())?.let { match ->
            blankOutSpan(working, match.range.first, match.range.last + 1)
            warnings += "金額不能是負數「${match.value.trim()}」，請確認是存入還是提領"
            return null
        }
        // 優先抓帶貨幣單位「元／塊／台幣／NTD」的數字
        for (match in EXPLICIT_CURRENCY_AMOUNT_REGEX.findAll(working.toString())) {
            val parsed = ChineseNumberParser.parse(match.groupValues[1])
            if (parsed != null && parsed.signum() > 0) {
                blankOutSpan(working, match.range.first, match.range.last + 1)
                return parsed
            }
        }
        return extractOnlyRemainingNumber(working, "金額", warnings)
    }

    private fun extractDividendPerShare(
        working: StringBuilder,
        patterns: List<Regex>,
        allowStockCodeLike: Boolean = false,
    ): BigDecimal? {
        val text = working.toString()
        for (regex in patterns) {
            for (match in regex.findAll(text)) {
                val rawToken = match.groupValues[1].trim()
                if (!allowStockCodeLike && STOCK_CODE_REGEX.matches(rawToken)) continue
                val parsed = parseDollarAmount(match) ?: continue
                blankOutSpan(working, match.range.first, match.range.last + 1)
                return parsed
            }
        }
        return null
    }

    private fun extractExplicitTradePrice(working: StringBuilder): BigDecimal? {
        val text = working.toString()
        for (match in LABELED_PRICE_REGEX.findAll(text)) {
            val parsed = parseDollarAmount(match) ?: continue
            blankOutSpan(working, match.range.first, match.range.last + 1)
            return parsed
        }
        return extractDollarAmount(working)
    }

    private fun extractDollarAmount(working: StringBuilder): BigDecimal? {
        for (match in DOLLAR_REGEX.findAll(working.toString())) {
            val parsed = parseDollarAmount(match) ?: continue
            blankOutSpan(working, match.range.first, match.range.last + 1)
            return parsed
        }
        return null
    }

    /**
     * 解析「52塊3」「89元5角」「二十二塊三毛五」「185塊半」；群組 1 為整數部分，2–5 為元之後的零頭。
     */
    private fun parseDollarAmount(match: MatchResult): BigDecimal? {
        val base = ChineseNumberParser.parse(match.groupValues[1])?.takeIf { it.signum() > 0 } ?: return null
        val (half, dimes, cents, digits) = match.destructured.toList().drop(1).take(4)
        val fraction = when {
            half.isNotEmpty() -> "5"
            dimes.isNotEmpty() -> toArabicDigits(dimes) + toArabicDigits(cents)
            digits.isNotEmpty() -> toArabicDigits(digits)
            else -> return base
        }
        // 已經有小數又帶零頭（205.5元3）時不知道是什麼意思
        if (base.scale() > 0) return null
        return ChineseNumberParser.normalizeScale(base.add(BigDecimal("0.$fraction")))
    }

    private fun toArabicDigits(raw: String): String =
        raw.map { ch -> if (ch in '0'..'9') ch else (ChineseNumberParser.parse(ch.toString()) ?: BigDecimal.ZERO).toPlainString() }
            .joinToString("")

    private fun extractTotalAmount(working: StringBuilder): BigDecimal? {
        val match = TOTAL_AMOUNT_REGEX.find(working) ?: return null
        val parsed = ChineseNumberParser.parse(match.groupValues[1])?.takeIf { it.signum() > 0 } ?: return null
        blankOutSpan(working, match.range.first, match.range.last + 1)
        return parsed
    }

    /**
     * 擷取帶單位的股數；換算後不是整數股時視為沒有股數。
     */
    private fun extractShares(working: StringBuilder): BigDecimal? {
        val (match, shares) = findShares(working.toString()) ?: return null
        if (shares.signum() <= 0 || shares.stripTrailingZeros().scale() > 0) return null
        blankOutSpan(working, match.range.first, match.range.last + 1)
        return ChineseNumberParser.normalizeScale(shares)
    }

    private fun findShares(text: String): Pair<MatchResult, BigDecimal>? {
        // 1張500股、1張又500股
        COMBINED_LOTS_AND_SHARES_REGEX.find(text)?.let { match ->
            val lots = ChineseNumberParser.parse(match.groupValues[1])
            val extraShares = ChineseNumberParser.parse(match.groupValues[2])
            if (lots != null && extraShares != null) {
                return match to lots.multiply(SHARES_PER_LOT).add(extraShares)
            }
        }
        // 兩張半
        HALF_LOT_EXTENSION_REGEX.find(text)?.let { match ->
            val lots = ChineseNumberParser.parse(match.groupValues[1])
            if (lots != null) return match to lots.add(HALF).multiply(SHARES_PER_LOT)
        }
        HALF_LOT_REGEX.find(text)?.let { return it to HALF.multiply(SHARES_PER_LOT) }
        // 1.5張、兩張
        LOTS_ONLY_REGEX.find(text)?.let { match ->
            val lots = ChineseNumberParser.parse(match.groupValues[1])
            if (lots != null) return match to lots.multiply(SHARES_PER_LOT)
        }
        // 500股、一千零五十股、50零股、零股 500
        for (regex in listOf(SHARES_ONLY_REGEX, SHARES_BEFORE_ODD_LOT_REGEX, ODD_LOT_SHARES_REGEX)) {
            val match = regex.find(text) ?: continue
            val shares = ChineseNumberParser.parse(match.groupValues[1]) ?: continue
            return match to shares
        }
        return null
    }

    private data class StockResolution(
        val symbol: String?,
        val name: String?,
        val ambiguities: List<FieldAmbiguity> = emptyList(),
    )

    /**
     * 認出一定是股票的部分：00 開頭或帶英文字母的代號，以及目錄裡的完整名稱。
     * 一般 4 碼數字可能是股價，不在這裡處理。
     */
    private fun resolveCertainStock(
        working: StringBuilder,
        catalog: List<StockLookupEntry>,
    ): StockResolution? {
        val codeMatch = CERTAIN_STOCK_CODE_REGEX.find(working)
        if (codeMatch != null) {
            val symbol = codeMatch.value.uppercase()
            blankOutSpan(working, codeMatch.range.first, codeMatch.range.last + 1)
            val entry = catalog.firstOrNull { it.symbol == symbol }
            entry?.let { blankOutName(working, it.name) }
            return StockResolution(symbol = symbol, name = entry?.name)
        }

        val text = normalizeTaiwanVariant(working.toString())
        val hits = longestEmbeddedNames(text, catalog)
            .filter { entry -> isWholeName(text, normalizeTaiwanVariant(entry.name)) }
        if (hits.isEmpty()) return null
        hits.forEach { blankOutName(working, it.name) }
        val hit = hits.singleOrNull() ?: return ambiguousStock(hits.joinToString("、") { it.name }, hits)
        // 「鴻海 2317」同時寫了名稱與代號
        Regex("""(?<![\d.,])${Regex.escape(hit.symbol)}(?![\d.,])""").find(working)?.let { match ->
            blankOutSpan(working, match.range.first, match.range.last + 1)
        }
        return StockResolution(symbol = hit.symbol, name = hit.name)
    }

    private fun longestEmbeddedNames(normalizedText: String, catalog: List<StockLookupEntry>): List<StockLookupEntry> {
        val hits = catalog.filter { entry ->
            entry.name.length >= 2 && normalizedText.contains(normalizeTaiwanVariant(entry.name), ignoreCase = true)
        }
        val longest = hits.maxOfOrNull { it.name.length } ?: return emptyList()
        return hits.filter { it.name.length == longest }
    }

    /**
     * 名稱後面緊接其他字時可能是另一檔股票（三商 ↔ 三商壽），不直接採用。
     */
    private fun isWholeName(text: String, name: String): Boolean {
        val end = text.indexOf(name, ignoreCase = true) + name.length
        val next = text.getOrNull(end) ?: return true
        return !next.isLetter() || next in CHINESE_NUM_CHARS || next in WORDS_AFTER_NAME
    }

    /**
     * 只有數字的代號。與股價長得一樣，因此只在句子裡沒有股名時採用。
     */
    private fun resolveByBareCode(
        working: StringBuilder,
        catalog: List<StockLookupEntry>,
    ): StockResolution? {
        val matches = BARE_STOCK_CODE_REGEX.findAll(working.toString()).toList()
        if (matches.isEmpty()) return null
        val listed = matches.mapNotNull { match -> catalog.firstOrNull { it.symbol == match.value }?.let { match to it } }
        val (chosen, entry) = when {
            listed.size == 1 -> listed.single()
            // 兩個數字都是上市代號時，另一個就是股價：挑股價對得上的那一檔
            listed.size > 1 -> listed.singleOrNull { (match, entry) ->
                entry.lastPrice != null && listed.any { (other, _) ->
                    other !== match && !entry.isPriceFarFromLast(BigDecimal(other.value), tradeDate = null, LocalDate.MIN.plusYears(1))
                }
            } ?: listed.first()
            // 不在目錄裡又沒有別的數字可當成交價時，它比較可能就是成交價
            remainingNumbers(working).size == 1 -> return null
            else -> matches.first() to null
        }
        blankOutSpan(working, chosen.range.first, chosen.range.last + 1)
        return StockResolution(symbol = chosen.value, name = entry?.name)
    }

    /**
     * 只說了名稱的一部分（例如「富邦」「正2」）：唯一符合才採用，多檔時交給使用者選。
     */
    private fun resolveByPartialName(
        working: StringBuilder,
        catalog: List<StockLookupEntry>,
    ): StockResolution? {
        for (query in partialNameQueries(working.toString())) {
            val normalizedQuery = normalizeTaiwanVariant(query)
            val matches = catalog
                .filter { normalizeTaiwanVariant(it.name).contains(normalizedQuery, ignoreCase = true) }
                .sortedWith(
                    compareBy(
                        { !normalizeTaiwanVariant(it.name).startsWith(normalizedQuery, ignoreCase = true) },
                        { it.name.length },
                        { it.symbol },
                    ),
                )
            if (matches.isEmpty()) continue
            blankOutName(working, query)
            val hit = matches.singleOrNull() ?: return ambiguousStock(query, matches)
            return StockResolution(symbol = hit.symbol, name = hit.name)
        }
        return null
    }

    private fun partialNameQueries(remaining: String): List<String> {
        var text = ISOLATED_NUMBER_REGEX.replace(remaining, " ")
        for (filler in FILLER_WORDS) {
            text = text.replace(filler, " ")
        }
        val words = text.trim().split(MULTI_SPACE_REGEX)
        // 名稱中間可能被空白隔開（元大 高股息），先整串比對，再逐詞比對
        return (listOf(words.joinToString("")) + words.sortedByDescending { it.length })
            .filter { it.length >= 2 }
            .distinct()
    }

    /**
     * 句子裡有目錄名稱但後面還接著別的字，列出來讓使用者自己選。
     */
    private fun resolveUncertainName(working: StringBuilder, catalog: List<StockLookupEntry>): StockResolution {
        val hits = longestEmbeddedNames(normalizeTaiwanVariant(working.toString()), catalog)
        if (hits.isEmpty()) return StockResolution(symbol = null, name = null)
        return ambiguousStock(partialNameQueries(working.toString()).firstOrNull() ?: hits.first().name, hits)
    }

    private fun ambiguousStock(rawText: String, candidates: List<StockLookupEntry>) = StockResolution(
        symbol = null,
        name = null,
        ambiguities = listOf(
            FieldAmbiguity(
                field = DraftField.STOCK_SYMBOL,
                rawText = rawText,
                candidates = candidates.take(MAX_AMBIGUITY_CANDIDATES),
            ),
        ),
    )

    private fun blankOutName(working: StringBuilder, name: String) {
        val idx = normalizeTaiwanVariant(working.toString()).indexOf(normalizeTaiwanVariant(name), ignoreCase = true)
        if (idx >= 0) blankOutSpan(working, idx, idx + name.length)
    }

    private fun remainingNumbers(working: StringBuilder): List<Pair<MatchResult, BigDecimal>> {
        val numbers = BARE_NUMBER_REGEX.findAll(working.toString())
            .mapNotNull { match ->
                ChineseNumberParser.parse(match.value)?.takeIf { it.signum() > 0 }?.let { match to it }
            }
            .toList()
        // 阿拉伯數字優先；單獨的「一」「三」多半是詞的一部分（第一、三商）
        return numbers.filter { (match, _) -> match.value.any { it in '0'..'9' } }
            .ifEmpty { numbers.filter { (match, _) -> match.value.length >= 2 }.ifEmpty { numbers } }
    }

    /**
     * 剩下唯一一個數字時才採用；有好幾個就留空，由使用者判斷。
     */
    private fun extractOnlyRemainingNumber(
        working: StringBuilder,
        fieldLabel: String,
        warnings: MutableList<String>,
    ): BigDecimal? {
        val numbers = remainingNumbers(working)
        for ((match, _) in numbers) {
            blankOutSpan(working, match.range.first, match.range.last + 1)
        }
        if (numbers.size > 1) {
            warnings += "「${numbers.joinToString("、") { (match, _) -> match.value.trim() }}」分不出哪個是$fieldLabel，請在表單填寫"
        }
        return numbers.singleOrNull()?.second
    }

    private fun deduplicateCatalog(catalog: List<StockLookupEntry>): List<StockLookupEntry> {
        val map = linkedMapOf<String, StockLookupEntry>()
        for (item in catalog) {
            val sym = item.symbol.trim().uppercase()
            val name = item.name.trim()
            if (sym.isEmpty()) continue
            val existing = map[sym]
            if (existing == null || (existing.name.isBlank() && name.isNotBlank())) {
                map[sym] = item.copy(symbol = sym, name = name.ifBlank { sym })
            }
        }
        return map.values.toList()
    }

    /**
     * 逗號只有在合法的千分位位置才算數字的一部分（1,050），其餘是斷句（「2317，2張，205」），換成空白。
     */
    private fun separatePunctuationCommas(raw: String): String {
        val thousandsOnly = COMMA_NUMBER_RUN_REGEX.replace(raw) { match ->
            val run = match.value
            if (THOUSANDS_NUMBER_REGEX.matches(run)) return@replace run.replace('，', ',')
            val sb = StringBuilder()
            var joinable = false
            for (part in COMMA_PART_REGEX.findAll(run)) {
                val (separator, digits) = part.destructured
                val joins = separator == "," && joinable && digits.length == 3
                sb.append(if (separator.isEmpty() || joins) separator else " ").append(digits)
                joinable = joins || digits.length <= 3
            }
            sb.toString()
        }
        return PUNCTUATION_COMMA_REGEX.replace(thousandsOnly, " ")
    }

    private fun normalizeInput(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in separatePunctuationCommas(toHalfWidthDigits(raw.trim()))) {
            val mapped = when (ch) {
                in 'Ａ'..'Ｚ' -> ('A'.code + (ch.code - 'Ａ'.code)).toChar()
                in 'ａ'..'ｚ' -> ('a'.code + (ch.code - 'ａ'.code)).toChar()
                '＠' -> '@'
                '／' -> '/'
                '：' -> ':'
                '－' -> '-'
                '\u3000' -> ' '
                else -> ch
            }
            sb.append(mapped)
        }
        return expandLetterUnits(sb.toString()).replace(MULTI_SPACE_REGEX, " ").trim()
    }

    /**
     * 「50k」「5w」是五萬；「00636K」這種帶字母的股票代號不變。
     */
    private fun expandLetterUnits(text: String): String = LETTER_UNIT_REGEX.replace(text) { match ->
        match.groupValues[1] + if (match.groupValues[2].equals("k", ignoreCase = true)) "千" else "萬"
    }

    private fun toHalfWidthDigits(raw: String): String = raw
        .map { ch ->
            when (ch) {
                in '０'..'９' -> '0' + (ch - '０')
                '．' -> '.'
                else -> ch
            }
        }
        .joinToString("")

    private fun formatNumber(value: BigDecimal): String =
        DecimalFormat("#,##0.####", DecimalFormatSymbols(Locale.US)).format(value)

    private fun normalizeTaiwanVariant(text: String): String = text.replace('臺', '台')

    private fun blankOutSpan(sb: StringBuilder, startInclusive: Int, endExclusive: Int) {
        val s = startInclusive.coerceAtLeast(0)
        val e = endExclusive.coerceAtMost(sb.length)
        for (i in s until e) {
            sb.setCharAt(i, ' ')
        }
    }

    private fun blankOutMatches(sb: StringBuilder, regex: Regex) {
        for (match in regex.findAll(sb.toString())) {
            blankOutSpan(sb, match.range.first, match.range.last + 1)
        }
    }

    private fun stripAllOccurrences(sb: StringBuilder, token: String) {
        while (true) {
            val idx = sb.indexOf(token)
            if (idx < 0) break
            blankOutSpan(sb, idx, idx + token.length)
        }
    }

    private val SHARES_PER_LOT = BigDecimal(1000)
    private val HALF = BigDecimal("0.5")
    private val TOTAL_TOLERANCE = BigDecimal("0.02")
    private const val MAX_AMBIGUITY_CANDIDATES = 8
    private const val LONG_AGO_MONTHS = 6L

    // 除了少數高價股，每股配息配股都遠低於這個數，超過就是領到的總額
    private val MAX_CASH_PER_SHARE = BigDecimal(100)
    private val HIGH_PRICED_STOCK_MAX_YIELD = BigDecimal("0.1")
    private val MAX_STOCK_PER_SHARE = BigDecimal(10)
    private const val DIVIDEND_TOTAL_WARNING = "金額看起來是領到的總額，不是每股配息，請填每股金額"

    private const val CHINESE_DIGITS = "零〇一壹二兩貳三參四肆五伍六陸七柒八捌九玖"
    private const val CHINESE_UNITS = "十拾百佰千仟萬億"
    private const val CHINESE_NUM_CHARS = CHINESE_DIGITS + CHINESE_UNITS

    // 一個完整的數字：1,050.5、3萬5000、1百50萬、0點5、二十二點三五。
    // 阿拉伯與中文數字相鄰但中間沒有單位時是兩個數字（「205兩張」「統一10張」）
    private const val NUM =
        """(?:(?<![\d.,/])\d+(?:點[\d$CHINESE_DIGITS]+|(?:,\d{3})*(?:\.\d+)?(?:\s?[$CHINESE_UNITS]+(?:零?\d+(?:\.\d+)?)?)*)""" +
            """|(?<![$CHINESE_NUM_CHARS])[$CHINESE_NUM_CHARS]+(?:點[$CHINESE_DIGITS]+)?)"""

    // 避免「元大」「元富」等股名開頭的「元」被當成貨幣單位
    private const val DOLLAR = """[元塊](?![大富太晶禎山])"""

    // 元之後緊接的零頭：半／X毛X／X角／一到兩位數字
    private const val DOLLAR_TAIL =
        """(?:(?:(半)|([\d$CHINESE_DIGITS])[角毛](?:([\d$CHINESE_DIGITS])分?)?|([\d$CHINESE_DIGITS]{1,2}))""" +
            """(?![\d.,$CHINESE_NUM_CHARS]))"""
    private const val AMOUNT = """($NUM)\s*(?:$DOLLAR$DOLLAR_TAIL?錢?)?"""

    private val REJECTED_DAY_TRADE_KEYWORDS = listOf(
        "融資券當沖",
        "資券當沖",
        "資券沖",
    )

    private val CASH_FLOW_ACTIONS = listOf(
        CashFlowActionRule("回補提領", CashFlowType.REPLENISH),
        CashFlowActionRule("補回提領", CashFlowType.REPLENISH),
        CashFlowActionRule("回補本金", CashFlowType.REPLENISH),
        CashFlowActionRule("提領本金", CashFlowType.WITHDRAW_CAPITAL),
        CashFlowActionRule("領出本金", CashFlowType.WITHDRAW_CAPITAL),
        CashFlowActionRule("出金本金", CashFlowType.WITHDRAW_CAPITAL),
        CashFlowActionRule("提領盈餘", CashFlowType.WITHDRAW_PROFIT),
        CashFlowActionRule("領出盈餘", CashFlowType.WITHDRAW_PROFIT),
        CashFlowActionRule("領盈餘", CashFlowType.WITHDRAW_PROFIT),
        CashFlowActionRule("新增本金", CashFlowType.ADD_CAPITAL),
        CashFlowActionRule("存入本金", CashFlowType.ADD_CAPITAL),
        // 「買入金像電」「轉入金寶」是股票
        CashFlowActionRule("(?<![買轉])入金", CashFlowType.ADD_CAPITAL),
        CashFlowActionRule("存入", CashFlowType.ADD_CAPITAL),
        // 僅說「提領」不推測本金／盈餘，交由使用者或 UI 補填
        CashFlowActionRule("提領|提款|(?<![賣轉匯])出金", null),
    )
    private val WITHDRAWAL_WORD_REGEX = Regex("提領|提款|領出")

    // 由上往下比對，長的寫法在前。「投資買」「工資買」不是融資，「證券賣出」不是融券
    private val TRADE_ACTIONS = listOf(
        TradeActionRule("融資買進", TradeType.BUY_MARGIN),
        TradeActionRule("融資買入", TradeType.BUY_MARGIN),
        TradeActionRule("融資買", TradeType.BUY_MARGIN),
        TradeActionRule("融資賣出", TradeType.SELL_MARGIN),
        TradeActionRule("融資賣", TradeType.SELL_MARGIN),
        TradeActionRule("(?<![投薪工外增集宏])資買[進入]?", TradeType.BUY_MARGIN),
        TradeActionRule("(?<![投薪工外增集宏])資賣出?", TradeType.SELL_MARGIN),
        TradeActionRule("融券賣出", TradeType.SELL_SHORT),
        TradeActionRule("融券放空", TradeType.SELL_SHORT),
        TradeActionRule("融券賣", TradeType.SELL_SHORT),
        TradeActionRule("(?<![證債票])券賣出?", TradeType.SELL_SHORT),
        TradeActionRule("放空", TradeType.SELL_SHORT),
        TradeActionRule("融券回補", TradeType.BUY_SHORT),
        TradeActionRule("(?<![證債票])券(?:買[進回]?|補)", TradeType.BUY_SHORT),
        TradeActionRule("回補", TradeType.BUY_SHORT),
        TradeActionRule("現股買進", TradeType.BUY_CASH),
        TradeActionRule("現股買", TradeType.BUY_CASH),
        TradeActionRule("現買", TradeType.BUY_CASH),
        TradeActionRule("買進", TradeType.BUY_CASH),
        TradeActionRule("買入", TradeType.BUY_CASH),
        TradeActionRule("買", TradeType.BUY_CASH),
        TradeActionRule("現股賣出", TradeType.SELL_CASH),
        TradeActionRule("現股賣", TradeType.SELL_CASH),
        TradeActionRule("現賣", TradeType.SELL_CASH),
        TradeActionRule("賣出", TradeType.SELL_CASH),
        TradeActionRule("賣", TradeType.SELL_CASH),
    )

    // 搭配單純的買／賣決定交易類型：（買, 賣）
    private val CREDIT_WORDS = listOf(
        Regex("現股當沖|當沖|現沖") to (TradeType.DAY_TRADE_BUY_FIRST to TradeType.DAY_TRADE_SELL_FIRST),
        Regex("融資(?!金額|利息)") to (TradeType.BUY_MARGIN to TradeType.SELL_MARGIN),
        Regex("融券") to (TradeType.BUY_SHORT to TradeType.SELL_SHORT),
    )

    private val CASH_DIVIDEND_KEYWORDS = listOf("現金股利", "配息", "除息", "股利")
    private val STOCK_DIVIDEND_KEYWORDS = listOf("股票股利", "配股")
    private val ALL_DIVIDEND_CLEANUP_KEYWORDS = listOf(
        "現金股利",
        "股票股利",
        "配息",
        "除息",
        "配股",
        "股利",
        "每股",
        "持有",
        "庫存",
    )

    private val FILLER_WORDS = listOf(
        "請幫我", "幫我", "記一筆", "記帳", "記錄", "新台幣", "台幣",
        "成交價", "成交單價", "單價", "價格", "價位", "每股", "成交",
        "合計", "總共", "金額", "股票", "零股", "現股", "盤中", "盤後",
    )

    // 股名後面可以直接接的字：量詞、連接詞與價格用語
    private const val WORDS_AFTER_NAME = "張股的了在用以共約均每價成單總花和跟又各零現融當券資配除領"

    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val EXPLICIT_NOTE_REGEX = Regex("""備註\s*[:：]\s*(.+)$""")

    private val COMMA_NUMBER_RUN_REGEX = Regex("""\d+(?:[,，]\d+)+""")
    private val COMMA_PART_REGEX = Regex("""([,，]?)(\d+)""")
    private val THOUSANDS_NUMBER_REGEX = Regex("""\d{1,3}(?:[,，]\d{3})+""")
    private val PUNCTUATION_COMMA_REGEX = Regex("""，|(?<!\d),|,(?!\d)""")
    private val LETTER_UNIT_REGEX = Regex(
        """(?<![A-Za-z0-9.,])((?:0|[1-9]\d{0,2})(?:\.\d+)?)([kw])(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE,
    )

    private val CLOCK_TIME_REGEX = Regex(
        """(?<![\d:])\d{1,2}:\d{2}(?::\d{2})?(?![\d:])""" +
            """|(?:上午|下午|早上|晚上|中午|凌晨|傍晚)(?:\s*(?:\d{1,2}|[$CHINESE_NUM_CHARS]{1,2})\s*點(?:半|(?:\d{1,2}|[$CHINESE_NUM_CHARS]{1,3})分)?)?""",
    )

    // 手續費與稅不是成交價，也不需要記（由 App 計算）。
    // 「1050元手續費20元」的 1050 是成交價：標籤後面有自己的數字或「免、另計」時，前面的數字不是費用
    private const val COST_VALUE = """\s*[:：]?\s*(?:[打是為共約扣收付]了?)?\s*$NUM"""
    private val COST_REGEX = Regex(
        """(?:手續費|證交稅|交易稅|稅金|稅|匯費|利息|健保費)$COST_VALUE\s*(?:折|${DOLLAR}錢?)?""" +
            """|$NUM\s*(?:${DOLLAR}錢?)?\s*的?(?:手續費|證交稅|交易稅|匯費)(?!$COST_VALUE|\s*(?:[全都]?免|另|內含|外加|已含|不計|打折))""",
    )
    private val TOTAL_AMOUNT_REGEX = Regex(
        """(?:一共|總共|共計|合計|總計|總價|總額|總金額|成交金額|買入金額|金額|花了|花費|花|共)\s*[:：]?\s*(?:花了|是|為)?\s*($NUM)\s*(?:${DOLLAR}錢?)?""",
    )
    private val ACCOUNT_NUMBER_REGEX = Regex("""(?:帳號|卡號|尾號|[末後][四五]碼)\s*[:：]?\s*\d+""")
    private val LOOSE_ACCOUNT_NUMBER_REGEX = Regex("""帳戶\s*[:：]?\s*\d+(?![\d,.]|\s*[元塊萬千])""")
    private val NEGATIVE_NUMBER_REGEX = Regex("""(?<![\d\w])-\s*\d[\d,.]*""")
    private val RECEIVED_TOTAL_REGEX = Regex("入帳|收到|領到|領了|入袋|共|總")

    private val EXPLICIT_CURRENCY_AMOUNT_REGEX = Regex(
        """($NUM)\s*(?:元(?![大富太晶禎山])|塊錢|塊|台幣|NTD)""",
        RegexOption.IGNORE_CASE,
    )

    private val EXPLICIT_PER_SHARE_CASH_PATTERNS = listOf(
        Regex("""(?:現金股利|配息|除息|股利)\s*每股\s*[:：]?\s*$AMOUNT"""),
        Regex("""每股\s*(?:現金股利|配息|現金)\s*[:：]?\s*$AMOUNT"""),
    )

    private val EXPLICIT_PER_SHARE_STOCK_PATTERNS = listOf(
        Regex("""(?:股票股利|配股)\s*每股\s*[:：]?\s*${AMOUNT}股?"""),
        Regex("""每股\s*(?:股票股利|配股|股票)\s*[:：]?\s*${AMOUNT}股?"""),
    )

    private val EXPLICIT_CASH_DIV_PATTERNS = listOf(
        Regex("""(?:現金股利|配息|除息|(?<!股票)股利)\s*[:：]?\s*$AMOUNT(?![\d.])(?!\s*(?:張|股(?![票利])))"""),
    )

    private val EXPLICIT_STOCK_DIV_PATTERNS = listOf(
        Regex("""(?:股票股利|配股)\s*[:：]?\s*${AMOUNT}股?(?!\s*張)"""),
    )

    private val GENERIC_PER_SHARE_PATTERNS = listOf(
        Regex("""每股\s*[:：]?\s*$AMOUNT"""),
    )

    private val DOLLAR_REGEX = Regex("""($NUM)\s*$DOLLAR$DOLLAR_TAIL?""")
    private val LABELED_PRICE_REGEX = Regex(
        """(?:@|(?:成交價|成交單價|單價|均價|價格|價位|價|每股)\s*[:：]?)\s*(?:在|是|為)?\s*$AMOUNT""",
    )

    private val COMBINED_LOTS_AND_SHARES_REGEX = Regex("""($NUM)\s*張\s*[又零加和]?\s*($NUM)\s*股""")
    private val HALF_LOT_EXTENSION_REGEX = Regex("""($NUM)\s*張半""")
    private val HALF_LOT_REGEX = Regex("""半張""")
    private val LOTS_ONLY_REGEX = Regex("""($NUM)\s*張""")
    // 「零股 50股」的「零」不是數字
    private val SHARES_ONLY_REGEX = Regex("""(?!零\s*股)($NUM)\s*股(?![利票息])""")
    private val SHARES_BEFORE_ODD_LOT_REGEX = Regex("""(?<![\d.])([1-9]\d{0,2}|[$CHINESE_NUM_CHARS]+)\s*零股(?=\s|$)""")
    private val ODD_LOT_SHARES_REGEX = Regex("""零股\s*($NUM)(?![\d.,$CHINESE_NUM_CHARS]|\s*[元塊])""")

    private val STOCK_CODE_REGEX = Regex("""00\d{2,4}[A-Za-z]?|[1-9]\d{3}[A-Za-z]?""")
    private val CERTAIN_STOCK_CODE_REGEX = Regex(
        """(?<![A-Za-z0-9.,/])(?:00\d{2,4}[A-Za-z]?|[1-9]\d{3}[A-Za-z])(?![A-Za-z0-9.,])""",
    )
    private val BARE_STOCK_CODE_REGEX = Regex(
        """(?<![A-Za-z0-9.,/])[1-9]\d{3}(?![A-Za-z0-9.,]|\s*[張元塊$CHINESE_UNITS]|\s*股(?!票))""",
    )

    private val ISOLATED_NUMBER_REGEX = Regex("""(?<!\S)$NUM(?!\S)""")
    // 緊接英文字母的數字（「50萬k」「3x」）看不懂，不當成金額
    private val BARE_NUMBER_REGEX = Regex("""(?<![A-Za-z])$NUM(?![\d.,]*(?!NT|TW)[A-Za-z])""")
}
