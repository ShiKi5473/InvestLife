package tw.com.investlife.domain.input

import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.TwStockCatalog
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

data class StockLookupEntry(
    val symbol: String,
    val name: String,
)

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
) {
    val isComplete: Boolean
        get() = draft != null &&
            missingFields.isEmpty() &&
            ambiguities.isEmpty() &&
            rejectionMessage == null

    val isFailureForLogging: Boolean
        get() = !isComplete
}

/**
 * 規則式繁體中文自然語言記帳解析器（純 Kotlin、無副作用、不寫入任何資料）。
 */
object LedgerIntentParser {

    fun defaultCatalog(): List<StockLookupEntry> =
        TwStockCatalog.seeds.map { StockLookupEntry(it.symbol.uppercase(), it.name) }

    fun parse(
        input: String,
        catalog: List<StockLookupEntry> = defaultCatalog(),
        today: LocalDate = LocalDate.now(),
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
                    rejectionMessage = "目前尚未支援資券當沖（DAY_TRADE_SHORT_SELL 尚未實作償還融資），請改以一般交易或現沖輸入。",
                )
            }
        }

        val working = StringBuilder(normalized)

        // 2. 明確備註擷取（僅辨識「備註：...」）
        val note = extractExplicitNote(working)

        // 3. 日期解析（未指定時預設今天）
        val parsedDate = extractDate(working, today) ?: today

        // 4. 固定動作詞對照（最長優先，不推測俚語）
        val intent = detectIntent(working)
            ?: return ParseResult(
                rawInput = input,
                draft = null,
                missingFields = listOf(DraftField.INTENT),
            )

        val dedupCatalog = deduplicateCatalog(catalog)

        return when (intent) {
            is DetectedIntent.CashFlow -> parseCashFlow(
                rawInput = input,
                working = working,
                date = parsedDate,
                note = note,
                cashFlowType = intent.type,
            )

            is DetectedIntent.Dividend -> parseDividend(
                rawInput = input,
                working = working,
                date = parsedDate,
                stockDividendOnly = intent.stockDividendOnly,
                catalog = dedupCatalog,
            )

            is DetectedIntent.Trade -> parseTrade(
                rawInput = input,
                working = working,
                date = parsedDate,
                note = note,
                tradeType = intent.tradeType,
                needsLotCheck = intent.needsLotCheck,
                catalog = dedupCatalog,
            )
        }
    }

    private sealed interface DetectedIntent {
        data class CashFlow(val type: CashFlowType?) : DetectedIntent
        data class Dividend(val stockDividendOnly: Boolean) : DetectedIntent
        data class Trade(val tradeType: TradeType, val needsLotCheck: Boolean) : DetectedIntent
    }

    private data class CashFlowActionRule(val keyword: String, val type: CashFlowType?)
    private data class TradeActionRule(val keyword: String, val tradeType: TradeType, val needsLotCheck: Boolean)

    private fun detectIntent(working: StringBuilder): DetectedIntent? {
        val text = working.toString()

        // 先檢查資金異動（確保「回補提領」優先於交易的「回補」）
        for (rule in CASH_FLOW_ACTIONS) {
            val idx = text.indexOf(rule.keyword)
            if (idx >= 0) {
                blankOutSpan(working, idx, idx + rule.keyword.length)
                return DetectedIntent.CashFlow(rule.type)
            }
        }

        // 再檢查交易關鍵字（需優先於「配股」等詞之前不會衝突；惟注意不要被股票名稱誤觸）
        val afterCashCheck = working.toString()
        for (rule in TRADE_ACTIONS) {
            val idx = afterCashCheck.indexOf(rule.keyword)
            if (idx >= 0) {
                blankOutSpan(working, idx, idx + rule.keyword.length)
                return DetectedIntent.Trade(rule.tradeType, rule.needsLotCheck)
            }
        }

        // 檢查股利關鍵字（保留字串供後續擷取「配息 0.5」「配股 0.2」等數值）
        val hasCashDivKeyword = CASH_DIVIDEND_KEYWORDS.any { afterCashCheck.contains(it) }
        val hasStockDivKeyword = STOCK_DIVIDEND_KEYWORDS.any { afterCashCheck.contains(it) }
        if (hasCashDivKeyword || hasStockDivKeyword) {
            return DetectedIntent.Dividend(stockDividendOnly = hasStockDivKeyword && !hasCashDivKeyword)
        }

        return null
    }

    private fun parseCashFlow(
        rawInput: String,
        working: StringBuilder,
        date: LocalDate,
        note: String?,
        cashFlowType: CashFlowType?,
    ): ParseResult {
        val amount = extractCashFlowAmount(working)
        val missing = buildList {
            if (cashFlowType == null) add(DraftField.CASH_FLOW_TYPE)
            if (amount == null || amount.signum() <= 0) add(DraftField.AMOUNT)
        }
        val draft = LedgerDraft.CashFlowDraft(
            type = cashFlowType,
            amount = amount?.takeIf { it.signum() > 0 },
            date = date,
            note = note,
        )
        return ParseResult(
            rawInput = rawInput,
            draft = draft,
            missingFields = missing,
        )
    }

    private fun parseDividend(
        rawInput: String,
        working: StringBuilder,
        date: LocalDate,
        stockDividendOnly: Boolean,
        catalog: List<StockLookupEntry>,
    ): ParseResult {
        // 先擷取明確「每股」配息／配股金額（最無歧義）
        var cashPerShare = extractDividendPerShare(working, EXPLICIT_PER_SHARE_CASH_PATTERNS, allowStockCodeLike = true)
        var stockPerShare = extractDividendPerShare(working, EXPLICIT_PER_SHARE_STOCK_PATTERNS, allowStockCodeLike = true)

        // 再擷取「配息／配股 <數值>」（排除 4-6 碼股票代號）
        if (cashPerShare == null) {
            cashPerShare = extractDividendPerShare(working, EXPLICIT_CASH_DIV_PATTERNS)
        }
        if (stockPerShare == null) {
            stockPerShare = extractDividendPerShare(working, EXPLICIT_STOCK_DIV_PATTERNS)
        }

        // 若還沒抓到，嘗試通用「每股 <數字>」
        if (cashPerShare == null && stockPerShare == null) {
            val genericPerShare = extractDividendPerShare(working, GENERIC_PER_SHARE_PATTERNS, allowStockCodeLike = true)
            if (genericPerShare != null) {
                if (stockDividendOnly) stockPerShare = genericPerShare else cashPerShare = genericPerShare
            }
        }

        // 移除剩餘股利關鍵字與輔助詞，方便後續解析代號與尾數金額
        for (kw in ALL_DIVIDEND_CLEANUP_KEYWORDS) {
            stripAllOccurrences(working, kw)
        }

        // 嘗試擷取「X元」／「X塊」（若尚未擷取到每股金額）
        if (cashPerShare == null && stockPerShare == null) {
            for (dollarMatch in EXPLICIT_DOLLAR_REGEX.findAll(working.toString())) {
                val rawToken = dollarMatch.groupValues[1].trim()
                if (isLeadingZeroIntegerToken(rawToken)) continue
                val parsed = ChineseNumberParser.parse(rawToken)
                if (parsed != null && parsed.signum() > 0) {
                    if (stockDividendOnly) stockPerShare = parsed else cashPerShare = parsed
                    blankOutSpan(working, dollarMatch.range.first, dollarMatch.range.last + 1)
                    break
                }
            }
        }

        // 可選持有股數（僅帶「張」或「股」單位時擷取）
        val heldShares = extractShares(working)

        // 解析標的代號／名稱（於裸數字前執行，避免股票名稱中數字或「萬」「一」干擾）
        val stockResolution = resolveStock(working, catalog)

        // 若仍未取得每股金額，從剩餘裸數字擷取
        if (cashPerShare == null && stockPerShare == null) {
            val bareNum = extractRemainingNumber(working)
            if (bareNum != null && bareNum.signum() > 0) {
                if (stockDividendOnly) stockPerShare = bareNum else cashPerShare = bareNum
            }
        }

        val hasPositiveDividend = (cashPerShare != null && cashPerShare.signum() > 0) ||
            (stockPerShare != null && stockPerShare.signum() > 0)

        val missing = buildList {
            if (stockResolution.symbol == null) add(DraftField.STOCK_SYMBOL)
            if (!hasPositiveDividend) add(DraftField.CASH_PER_SHARE)
        }

        val draft = LedgerDraft.DividendDraft(
            stockSymbol = stockResolution.symbol,
            stockName = stockResolution.name,
            exDate = date,
            payDate = null,
            cashPerShare = cashPerShare?.takeIf { it.signum() > 0 },
            stockPerShare = stockPerShare?.takeIf { it.signum() > 0 },
            heldShares = heldShares?.takeIf { it.signum() > 0 },
        )

        return ParseResult(
            rawInput = rawInput,
            draft = draft,
            missingFields = missing,
            ambiguities = stockResolution.ambiguities,
        )
    }

    private fun parseTrade(
        rawInput: String,
        working: StringBuilder,
        date: LocalDate,
        note: String?,
        tradeType: TradeType,
        needsLotCheck: Boolean,
        catalog: List<StockLookupEntry>,
    ): ParseResult {
        // 1. 先擷取明確價格標記（@1050、成交價 1050、每股 1050、1050元）
        var price = extractExplicitTradePrice(working)

        // 2. 再擷取數量（張／股／半張／組合如 1張500股）
        val shares = extractShares(working)

        // 3. 接著解析標的代號與中文股名（在剩餘裸數字之前，以免「統一」「萬海」等字被數字解析干擾，也避免股票代號被當作價格）
        val stockResolution = resolveStock(working, catalog)

        // 4. 若價格尚未取得，擷取剩餘的裸數字（支援阿拉伯數字與中文數字）
        if (price == null) {
            price = extractRemainingNumber(working)
        }

        val validShares = shares?.takeIf { it.signum() > 0 && it.stripTrailingZeros().scale() <= 0 }
            ?.let { ChineseNumberParser.normalizeScale(it) }
        val validPrice = price?.takeIf { it.signum() > 0 }
            ?.let { ChineseNumberParser.normalizeScale(it) }

        val missing = buildList {
            if (stockResolution.symbol == null) add(DraftField.STOCK_SYMBOL)
            if (validShares == null) add(DraftField.SHARES)
            if (validPrice == null) add(DraftField.PRICE)
        }

        val draft = LedgerDraft.TradeDraft(
            stockSymbol = stockResolution.symbol,
            stockName = stockResolution.name,
            tradeType = tradeType,
            shares = validShares,
            price = validPrice,
            date = date,
            note = note,
        )

        return ParseResult(
            rawInput = rawInput,
            draft = draft,
            missingFields = missing,
            ambiguities = stockResolution.ambiguities,
            needsLotCheck = needsLotCheck,
        )
    }

    private fun extractExplicitNote(working: StringBuilder): String? {
        val match = EXPLICIT_NOTE_REGEX.find(working.toString()) ?: return null
        val noteText = match.groupValues[1].trim()
        blankOutSpan(working, match.range.first, match.range.last + 1)
        return noteText.takeIf { it.isNotEmpty() }
    }

    private fun extractDate(working: StringBuilder, today: LocalDate): LocalDate? {
        val text = working.toString()

        // 1. yyyy/M/d or yyyy-M-d
        ISO_SLASH_DATE_REGEX.find(text)?.let { match ->
            val y = match.groupValues[1].toIntOrNull()
            val m = match.groupValues[2].toIntOrNull()
            val d = match.groupValues[3].toIntOrNull()
            if (y != null && m != null && d != null) {
                val parsed = runCatching { LocalDate.of(y, m, d) }.getOrNull()
                if (parsed != null) {
                    blankOutSpan(working, match.range.first, match.range.last + 1)
                    return parsed
                }
            }
        }

        // 2. yyyy年M月d日
        CJK_FULL_DATE_REGEX.find(text)?.let { match ->
            val y = match.groupValues[1].toIntOrNull()
            val m = match.groupValues[2].toIntOrNull()
            val d = match.groupValues[3].toIntOrNull()
            if (y != null && m != null && d != null) {
                val parsed = runCatching { LocalDate.of(y, m, d) }.getOrNull()
                if (parsed != null) {
                    blankOutSpan(working, match.range.first, match.range.last + 1)
                    return parsed
                }
            }
        }

        // 3. M月d日
        CJK_MONTH_DAY_REGEX.find(text)?.let { match ->
            val m = match.groupValues[1].toIntOrNull()
            val d = match.groupValues[2].toIntOrNull()
            if (m != null && d != null) {
                val parsed = runCatching { LocalDate.of(today.year, m, d) }.getOrNull()
                if (parsed != null) {
                    blankOutSpan(working, match.range.first, match.range.last + 1)
                    return parsed
                }
            }
        }

        // 4. M/d
        SLASH_MONTH_DAY_REGEX.find(text)?.let { match ->
            val m = match.groupValues[1].toIntOrNull()
            val d = match.groupValues[2].toIntOrNull()
            if (m != null && d != null) {
                val parsed = runCatching { LocalDate.of(today.year, m, d) }.getOrNull()
                if (parsed != null) {
                    blankOutSpan(working, match.range.first, match.range.last + 1)
                    return parsed
                }
            }
        }

        // 5. 上週X / 上周X / 上星期X
        LAST_WEEKDAY_REGEX.find(text)?.let { match ->
            val ch = match.groupValues[1].first()
            val offset = weekdayOffsetFromMonday(ch)
            if (offset != null) {
                blankOutSpan(working, match.range.first, match.range.last + 1)
                return today
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    .minusWeeks(1)
                    .plusDays(offset.toLong())
            }
        }

        // 6. 相對日期（先檢查「大前天」再「前天」「昨天」「今天」）
        for ((keyword, delta) in RELATIVE_DATES) {
            val idx = text.indexOf(keyword)
            if (idx >= 0) {
                blankOutSpan(working, idx, idx + keyword.length)
                return today.minusDays(delta)
            }
        }

        return null
    }

    private fun weekdayOffsetFromMonday(ch: Char): Int? = when (ch) {
        '一' -> 0
        '二' -> 1
        '三' -> 2
        '四' -> 3
        '五' -> 4
        '六' -> 5
        '日', '天' -> 6
        else -> null
    }

    private fun extractCashFlowAmount(working: StringBuilder): BigDecimal? {
        val text = working.toString()
        // 優先抓帶貨幣單位「元／塊／台幣／NTD」的數字
        EXPLICIT_CURRENCY_AMOUNT_REGEX.find(text)?.let { match ->
            val parsed = ChineseNumberParser.parse(match.groupValues[1])
            if (parsed != null && parsed.signum() > 0) {
                blankOutSpan(working, match.range.first, match.range.last + 1)
                return ChineseNumberParser.normalizeScale(parsed)
            }
        }
        return extractRemainingNumber(working)?.let { ChineseNumberParser.normalizeScale(it) }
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
                if (!allowStockCodeLike && isLikelyStockCodeToken(rawToken)) continue
                val parsed = ChineseNumberParser.parse(rawToken)
                if (parsed != null && parsed.signum() > 0) {
                    blankOutSpan(working, match.range.first, match.range.last + 1)
                    return ChineseNumberParser.normalizeScale(parsed)
                }
            }
        }
        return null
    }

    private fun extractExplicitTradePrice(working: StringBuilder): BigDecimal? {
        val text = working.toString()
        for (regex in EXPLICIT_PRICE_PATTERNS) {
            for (match in regex.findAll(text)) {
                val rawToken = match.groupValues[1].trim()
                if (isLeadingZeroIntegerToken(rawToken)) continue
                val parsed = ChineseNumberParser.parse(rawToken)
                if (parsed != null && parsed.signum() > 0) {
                    blankOutSpan(working, match.range.first, match.range.last + 1)
                    return ChineseNumberParser.normalizeScale(parsed)
                }
            }
        }
        return null
    }

    private fun isLeadingZeroIntegerToken(rawToken: String): Boolean {
        val norm = ChineseNumberParser.normalizeNumberText(rawToken)
        return norm.startsWith("00") && !norm.contains('.') && !norm.contains('點')
    }

    private fun isLikelyStockCodeToken(rawToken: String): Boolean {
        val norm = ChineseNumberParser.normalizeNumberText(rawToken)
        return STOCK_CODE_REGEX.matches(norm)
    }

    private fun extractShares(working: StringBuilder): BigDecimal? {
        // 1. 組合：「X張Y股」或「X張半」
        COMBINED_LOTS_AND_SHARES_REGEX.find(working.toString())?.let { match ->
            val lots = ChineseNumberParser.parse(match.groupValues[1])
            val extraShares = ChineseNumberParser.parse(match.groupValues[2])
            if (lots != null && extraShares != null && lots.signum() >= 0 && extraShares.signum() >= 0) {
                val total = lots.multiply(SHARES_PER_LOT).add(extraShares)
                if (total.signum() > 0 && total.stripTrailingZeros().scale() <= 0) {
                    blankOutSpan(working, match.range.first, match.range.last + 1)
                    return ChineseNumberParser.normalizeScale(total)
                }
            }
        }

        HALF_LOT_EXTENSION_REGEX.find(working.toString())?.let { match ->
            val lots = ChineseNumberParser.parse(match.groupValues[1])
            if (lots != null && lots.signum() >= 0) {
                val total = lots.add(BigDecimal("0.5")).multiply(SHARES_PER_LOT)
                if (total.signum() > 0 && total.stripTrailingZeros().scale() <= 0) {
                    blankOutSpan(working, match.range.first, match.range.last + 1)
                    return ChineseNumberParser.normalizeScale(total)
                }
            }
        }

        // 2. 半張 -> 500
        val halfLotIdx = working.indexOf("半張")
        if (halfLotIdx >= 0) {
            blankOutSpan(working, halfLotIdx, halfLotIdx + 2)
            return BigDecimal(500)
        }

        // 3. X張 (支援小數張如 1.5張 -> 1500，中文如 兩張 -> 2000)
        LOTS_ONLY_REGEX.find(working.toString())?.let { match ->
            val lots = ChineseNumberParser.parse(match.groupValues[1])
            if (lots != null && lots.signum() > 0) {
                val total = lots.multiply(SHARES_PER_LOT)
                if (total.stripTrailingZeros().scale() <= 0) {
                    blankOutSpan(working, match.range.first, match.range.last + 1)
                    return ChineseNumberParser.normalizeScale(total)
                }
            }
        }

        // 4. 零股500 / 零股500股 / 500股 / 一千零五十股 / 三百股
        SHARES_ONLY_REGEX.find(working.toString())?.let { match ->
            val rawNum = match.groupValues[1].ifEmpty { match.groupValues[2] }
            val shares = ChineseNumberParser.parse(rawNum)
            if (shares != null && shares.signum() > 0 && shares.stripTrailingZeros().scale() <= 0) {
                blankOutSpan(working, match.range.first, match.range.last + 1)
                return ChineseNumberParser.normalizeScale(shares)
            }
        }

        return null
    }

    private data class StockResolution(
        val symbol: String?,
        val name: String?,
        val ambiguities: List<FieldAmbiguity> = emptyList(),
    )

    private fun resolveStock(
        working: StringBuilder,
        catalog: List<StockLookupEntry>,
    ): StockResolution {
        val bySymbol = catalog.associateBy { it.symbol.uppercase() }
        val text = working.toString()

        // A. 4–6 碼英數字代號（例如 2330、00878、00631L、00679B、006208、6789）
        val symbolMatches = STOCK_CODE_REGEX.findAll(text).toList()
        if (symbolMatches.isNotEmpty()) {
            val chosen = chooseBestStockCodeMatch(symbolMatches, bySymbol)
            val symbol = chosen.value.uppercase()
            blankOutSpan(working, chosen.range.first, chosen.range.last + 1)
            val entry = bySymbol[symbol]
            return StockResolution(
                symbol = symbol,
                name = entry?.name,
            )
        }

        // B. 中文名稱比對
        val cleanedQuery = isolateStockNameQuery(working.toString())
        if (cleanedQuery.isNotEmpty()) {
            val normalizedQuery = normalizeTaiwanVariant(cleanedQuery)

            // 1. 精確名稱完全符合（避免「統一」撞「統一FANG+」、「長榮」撞「長榮航」）
            val exactMatches = catalog.filter {
                normalizeTaiwanVariant(it.name).equals(normalizedQuery, ignoreCase = true)
            }
            if (exactMatches.size == 1) {
                val hit = exactMatches.first()
                removeMatchedNameFromWorking(working, cleanedQuery)
                return StockResolution(symbol = hit.symbol, name = hit.name)
            }

            // 2. 包含比對（唯一命中才採用，多筆放進 ambiguities）
            val containsMatches = catalog.filter {
                normalizeTaiwanVariant(it.name).contains(normalizedQuery, ignoreCase = true)
            }
            if (containsMatches.size == 1) {
                val hit = containsMatches.first()
                removeMatchedNameFromWorking(working, cleanedQuery)
                return StockResolution(symbol = hit.symbol, name = hit.name)
            }
            if (containsMatches.size > 1) {
                removeMatchedNameFromWorking(working, cleanedQuery)
                return StockResolution(
                    symbol = null,
                    name = null,
                    ambiguities = listOf(
                        FieldAmbiguity(
                            field = DraftField.STOCK_SYMBOL,
                            rawText = cleanedQuery,
                            candidates = containsMatches.take(MAX_AMBIGUITY_CANDIDATES),
                        ),
                    ),
                )
            }
        }

        // 3. 回退：檢查剩餘文字中是否內嵌已知目錄名稱（由長到短比對，避免前後綴干擾詞影響）
        val embeddedSource = working.toString()
        val normalizedEmbedded = normalizeTaiwanVariant(embeddedSource)
        val embeddedHits = catalog
            .filter { it.name.length >= 2 && normalizedEmbedded.contains(normalizeTaiwanVariant(it.name), ignoreCase = true) }
            .sortedByDescending { it.name.length }

        if (embeddedHits.isNotEmpty()) {
            val longestLen = embeddedHits.first().name.length
            val topHits = embeddedHits.filter { it.name.length == longestLen }
            if (topHits.size == 1) {
                val hit = topHits.first()
                val rawNormTarget = normalizeTaiwanVariant(hit.name)
                val idx = normalizedEmbedded.indexOf(rawNormTarget, ignoreCase = true)
                if (idx >= 0) {
                    blankOutSpan(working, idx, idx + rawNormTarget.length)
                }
                return StockResolution(symbol = hit.symbol, name = hit.name)
            } else {
                return StockResolution(
                    symbol = null,
                    name = null,
                    ambiguities = listOf(
                        FieldAmbiguity(
                            field = DraftField.STOCK_SYMBOL,
                            rawText = cleanedQuery.ifEmpty { embeddedSource.trim() },
                            candidates = topHits.take(MAX_AMBIGUITY_CANDIDATES),
                        ),
                    ),
                )
            }
        }

        return StockResolution(symbol = null, name = null)
    }

    private fun chooseBestStockCodeMatch(
        matches: List<MatchResult>,
        bySymbol: Map<String, StockLookupEntry>,
    ): MatchResult {
        if (matches.size == 1) return matches.first()

        // 00 開頭或含有英文字母（如 00878、00631L、00679B）必然是股票代號而非價格
        matches.firstOrNull { m ->
            val v = m.value.uppercase()
            v.startsWith("00") || v.any { it.isLetter() }
        }?.let { return it }

        // 若只有部份候選存在於目錄中（例如 2330 在目錄、1050 不在），優先取目錄內的候選
        val inCatalog = matches.filter { bySymbol.containsKey(it.value.uppercase()) }
        if (inCatalog.isNotEmpty()) return inCatalog.first()

        // 否則取句中最早出現的候選代碼，保留後方數字作為價格
        return matches.first()
    }

    private fun isolateStockNameQuery(remaining: String): String {
        var s = remaining
        // 移除剩餘數字（不改動 working buffer）
        s = ARABIC_OR_CHINESE_NUMBER_CLEANUP_REGEX.replace(s, " ")
        for (filler in FILLER_WORDS) {
            s = s.replace(filler, " ")
        }
        return s.trim().replace(MULTI_SPACE_REGEX, "")
    }

    private fun removeMatchedNameFromWorking(working: StringBuilder, cleanedQuery: String) {
        val current = working.toString()
        val idx = current.indexOf(cleanedQuery, ignoreCase = true)
        if (idx >= 0) {
            blankOutSpan(working, idx, idx + cleanedQuery.length)
            return
        }
        val normCurrent = normalizeTaiwanVariant(current)
        val normQuery = normalizeTaiwanVariant(cleanedQuery)
        val normIdx = normCurrent.indexOf(normQuery, ignoreCase = true)
        if (normIdx >= 0) {
            blankOutSpan(working, normIdx, normIdx + normQuery.length)
        }
    }

    private fun extractRemainingNumber(working: StringBuilder): BigDecimal? {
        val text = working.toString()
        // 先找阿拉伯數字或混合單位數字（如 1050、22.5、5萬）
        for (match in BARE_ARABIC_OR_MIXED_NUMBER_REGEX.findAll(text)) {
            val parsed = ChineseNumberParser.parse(match.value)
            if (parsed != null && parsed.signum() > 0) {
                blankOutSpan(working, match.range.first, match.range.last + 1)
                return ChineseNumberParser.normalizeScale(parsed)
            }
        }
        // 再找中文數字（如 一千零五十、五萬、三百五）
        for (match in BARE_CHINESE_NUMBER_REGEX.findAll(text)) {
            val candidate = match.value
            val parsed = ChineseNumberParser.parse(candidate)
            if (parsed != null && parsed.signum() > 0) {
                blankOutSpan(working, match.range.first, match.range.last + 1)
                return ChineseNumberParser.normalizeScale(parsed)
            }
        }
        return null
    }

    private fun deduplicateCatalog(catalog: List<StockLookupEntry>): List<StockLookupEntry> {
        val map = linkedMapOf<String, StockLookupEntry>()
        for (item in catalog) {
            val sym = item.symbol.trim().uppercase()
            val name = item.name.trim()
            if (sym.isEmpty()) continue
            val existing = map[sym]
            if (existing == null || (existing.name.isBlank() && name.isNotBlank())) {
                map[sym] = StockLookupEntry(sym, name.ifBlank { sym })
            }
        }
        return map.values.toList()
    }

    private fun normalizeInput(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.trim()) {
            val mapped = when (ch) {
                in '０'..'９' -> ('0'.code + (ch.code - '０'.code)).toChar()
                in 'Ａ'..'Ｚ' -> ('A'.code + (ch.code - 'Ａ'.code)).toChar()
                in 'ａ'..'ｚ' -> ('a'.code + (ch.code - 'ａ'.code)).toChar()
                '＠' -> '@'
                '．' -> '.'
                '／' -> '/'
                '，' -> ','
                '：' -> ':'
                '－' -> '-'
                '\u3000' -> ' '
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString().replace(MULTI_SPACE_REGEX, " ").trim()
    }

    private fun normalizeTaiwanVariant(text: String): String = text.replace('臺', '台')

    private fun blankOutSpan(sb: StringBuilder, startInclusive: Int, endExclusive: Int) {
        val s = startInclusive.coerceAtLeast(0)
        val e = endExclusive.coerceAtMost(sb.length)
        for (i in s until e) {
            sb.setCharAt(i, ' ')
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
    private const val MAX_AMBIGUITY_CANDIDATES = 8

    // 允許阿拉伯數字（含千分位與小數）、中文數字或混合單位
    private const val NUM_CHARS = """0-9.,，．點零〇一壹二兩貳三參四肆五伍六陸七柒八捌九玖十拾百佰千仟萬億"""
    private const val CHINESE_NUM_CHARS = """零〇一壹二兩貳三參四肆五伍六陸七柒八捌九玖十拾百佰千仟萬億點"""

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
        CashFlowActionRule("入金", CashFlowType.ADD_CAPITAL),
        CashFlowActionRule("存入", CashFlowType.ADD_CAPITAL),
        // 僅說「提領」不推測本金／盈餘，交由使用者或 UI 補填
        CashFlowActionRule("提領", null),
    )

    private val TRADE_ACTIONS = listOf(
        TradeActionRule("融資買進", TradeType.BUY_MARGIN, needsLotCheck = false),
        TradeActionRule("融資買入", TradeType.BUY_MARGIN, needsLotCheck = false),
        TradeActionRule("融資買", TradeType.BUY_MARGIN, needsLotCheck = false),
        TradeActionRule("融資賣出", TradeType.SELL_MARGIN, needsLotCheck = false),
        TradeActionRule("融資賣", TradeType.SELL_MARGIN, needsLotCheck = false),
        TradeActionRule("融券賣出", TradeType.SELL_SHORT, needsLotCheck = false),
        TradeActionRule("融券放空", TradeType.SELL_SHORT, needsLotCheck = false),
        TradeActionRule("融券賣", TradeType.SELL_SHORT, needsLotCheck = false),
        TradeActionRule("放空", TradeType.SELL_SHORT, needsLotCheck = false),
        TradeActionRule("融券回補", TradeType.BUY_SHORT, needsLotCheck = false),
        TradeActionRule("券補", TradeType.BUY_SHORT, needsLotCheck = false),
        TradeActionRule("回補", TradeType.BUY_SHORT, needsLotCheck = false),
        TradeActionRule("現股當沖買", TradeType.DAY_TRADE_BUY_FIRST, needsLotCheck = false),
        TradeActionRule("現沖買進", TradeType.DAY_TRADE_BUY_FIRST, needsLotCheck = false),
        TradeActionRule("現沖買", TradeType.DAY_TRADE_BUY_FIRST, needsLotCheck = false),
        TradeActionRule("現股當沖賣", TradeType.DAY_TRADE_SELL_FIRST, needsLotCheck = false),
        TradeActionRule("現沖賣出", TradeType.DAY_TRADE_SELL_FIRST, needsLotCheck = false),
        TradeActionRule("現沖賣", TradeType.DAY_TRADE_SELL_FIRST, needsLotCheck = false),
        TradeActionRule("現股買進", TradeType.BUY_CASH, needsLotCheck = false),
        TradeActionRule("現股買", TradeType.BUY_CASH, needsLotCheck = false),
        TradeActionRule("現買", TradeType.BUY_CASH, needsLotCheck = false),
        TradeActionRule("買進", TradeType.BUY_CASH, needsLotCheck = false),
        TradeActionRule("買入", TradeType.BUY_CASH, needsLotCheck = false),
        TradeActionRule("買", TradeType.BUY_CASH, needsLotCheck = false),
        TradeActionRule("現股賣出", TradeType.SELL_CASH, needsLotCheck = true),
        TradeActionRule("現股賣", TradeType.SELL_CASH, needsLotCheck = true),
        TradeActionRule("現賣", TradeType.SELL_CASH, needsLotCheck = true),
        TradeActionRule("賣出", TradeType.SELL_CASH, needsLotCheck = true),
        TradeActionRule("賣", TradeType.SELL_CASH, needsLotCheck = true),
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

    private val RELATIVE_DATES = listOf(
        "大前天" to 3L,
        "前天" to 2L,
        "前日" to 2L,
        "昨天" to 1L,
        "昨日" to 1L,
        "今天" to 0L,
        "今日" to 0L,
    )

    private val FILLER_WORDS = listOf(
        "請幫我", "幫我", "記一筆", "記帳", "記錄", "台幣", "新台幣",
        "成交價", "成交單價", "單價", "價格", "價位", "每股",
        "合計", "總共", "金額",
    )

    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val EXPLICIT_NOTE_REGEX = Regex("""備註\s*[:：]\s*(.+)$""")

    private val ISO_SLASH_DATE_REGEX = Regex("""(?<!\d)(\d{4})[/-](\d{1,2})[/-](\d{1,2})(?!\d)""")
    private val CJK_FULL_DATE_REGEX = Regex("""(?<!\d)(\d{4})年(\d{1,2})月(\d{1,2})[日號]?""")
    private val CJK_MONTH_DAY_REGEX = Regex("""(?<!\d)(\d{1,2})月(\d{1,2})[日號]?""")
    private val SLASH_MONTH_DAY_REGEX = Regex("""(?<!\d)(\d{1,2})/(\d{1,2})(?!\d)""")
    private val LAST_WEEKDAY_REGEX = Regex("""(?:上週|上周|上星期)([一二三四五六日天])""")

    private val EXPLICIT_CURRENCY_AMOUNT_REGEX = Regex(
        """([$NUM_CHARS]+)\s*(?:元(?![大富太晶禎山])|塊錢|塊|台幣|NTD)""",
        RegexOption.IGNORE_CASE,
    )

    private val EXPLICIT_PER_SHARE_CASH_PATTERNS = listOf(
        Regex("""(?:現金股利|配息|除息)\s*每股\s*[:：]?\s*([$NUM_CHARS]+)\s*(?:[元塊](?![大富太晶禎山]))?"""),
        Regex("""每股\s*(?:現金股利|配息|現金)\s*[:：]?\s*([$NUM_CHARS]+)\s*(?:[元塊](?![大富太晶禎山]))?"""),
    )

    private val EXPLICIT_PER_SHARE_STOCK_PATTERNS = listOf(
        Regex("""(?:股票股利|配股)\s*每股\s*[:：]?\s*([$NUM_CHARS]+)\s*(?:[元塊股](?![大富太晶禎山]))?"""),
        Regex("""每股\s*(?:股票股利|配股|股票)\s*[:：]?\s*([$NUM_CHARS]+)\s*(?:[元塊股](?![大富太晶禎山]))?"""),
    )

    private val EXPLICIT_CASH_DIV_PATTERNS = listOf(
        Regex("""(?:現金股利|配息|除息)\s*[:：]?\s*([$NUM_CHARS]+)\s*(?:[元塊](?![大富太晶禎山]))?"""),
    )

    private val EXPLICIT_STOCK_DIV_PATTERNS = listOf(
        Regex("""(?:股票股利|配股)\s*[:：]?\s*([$NUM_CHARS]+)\s*(?:[元塊股](?![大富太晶禎山]))?"""),
    )

    private val GENERIC_PER_SHARE_PATTERNS = listOf(
        Regex("""每股\s*[:：]?\s*([$NUM_CHARS]+)\s*(?:[元塊](?![大富太晶禎山]))?"""),
    )

    private val EXPLICIT_DOLLAR_REGEX = Regex("""([$NUM_CHARS]+)\s*[元塊](?![大富太晶禎山])""")

    private val EXPLICIT_PRICE_PATTERNS = listOf(
        Regex("""@\s*([$NUM_CHARS]+)"""),
        Regex("""(?:成交價|成交單價|單價|均價|價格|價位|價|每股)\s*[:：]?\s*([$NUM_CHARS]+)\s*(?:[元塊](?![大富太晶禎山]))?"""),
        Regex("""([$NUM_CHARS]+)\s*[元塊](?![大富太晶禎山])"""),
    )

    private val COMBINED_LOTS_AND_SHARES_REGEX = Regex(
        """([$NUM_CHARS]+)\s*張\s*([$NUM_CHARS]+)\s*股""",
    )
    private val HALF_LOT_EXTENSION_REGEX = Regex(
        """([$NUM_CHARS]+)\s*張半""",
    )
    private val LOTS_ONLY_REGEX = Regex(
        """([$NUM_CHARS]+)\s*張""",
    )
    private val SHARES_ONLY_REGEX = Regex(
        """零股\s*([$NUM_CHARS]+)\s*股?|([$NUM_CHARS]+)\s*股""",
    )

    private val STOCK_CODE_REGEX = Regex(
        """(?<![A-Za-z0-9.])(00\d{2,4}[A-Za-z]?|[1-9]\d{3}[A-Za-z]?)(?![A-Za-z0-9.])""",
    )

    private val ARABIC_OR_CHINESE_NUMBER_CLEANUP_REGEX = Regex(
        """(?:^|\s)\d+(?:,\d{3})*(?:\.\d+)?(?:\s*[十拾百佰千仟萬億])?(?=\s|$)""",
    )

    private val BARE_ARABIC_OR_MIXED_NUMBER_REGEX = Regex(
        """(?<![A-Za-z0-9.])\d+(?:,\d{3})*(?:\.\d+)?(?:\s*[十拾百佰千仟萬億]\d?)?(?![A-Za-z0-9.])""",
    )

    private val BARE_CHINESE_NUMBER_REGEX = Regex(
        """[$CHINESE_NUM_CHARS]+""",
    )
}
