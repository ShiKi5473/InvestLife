package tw.com.investlife.domain.ocr

import tw.com.investlife.domain.ai.LlmBackendPreference
import tw.com.investlife.domain.ai.LlmEngineState
import tw.com.investlife.domain.ai.LlmGenerationRequest
import tw.com.investlife.domain.ai.LlmLedgerDraftMapper
import tw.com.investlife.domain.ai.LlmLedgerMapResult
import tw.com.investlife.domain.ai.LlmLedgerPromptBuilder
import tw.com.investlife.domain.ai.LlmResponseFormat
import tw.com.investlife.domain.ai.MappedLedgerDraftItem
import tw.com.investlife.domain.ai.NumericConsistencyVerifier
import tw.com.investlife.domain.ai.NumericVerificationResult
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import tw.com.investlife.domain.ai.OnDeviceModelInfo
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.StockLookupEntry
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 券商成交單 OCR 解析 UseCase：
 * 1. 優先執行純 Kotlin 確定性規則表格／卡片解析（支援民國年、千分位、OCR `O→0`、多筆表格、股利通知書）。
 * 2. 若啟用端側 LLM（P8-0 門檻通過），可由模型解析雜訊片段並強制經 [LlmLedgerDraftMapper] + [NumericConsistencyVerifier] 驗證。
 * 3. 比對帳戶既有交易／股利紀錄（同日、同代號、同股數、同價格），標示疑似重複並預設不勾選。
 */
@Singleton
class StatementImportParserUseCase private constructor(
    private val llmEngine: OnDeviceLlmEngine?,
    private val rulesOnlyMarker: Boolean,
) {
    @Inject
    constructor(llmEngine: OnDeviceLlmEngine) : this(llmEngine = llmEngine, rulesOnlyMarker = false)

    /** 供離線規則單元測試使用之無 LLM 建構子 */
    constructor() : this(llmEngine = null, rulesOnlyMarker = true)

    suspend fun parse(
        rawOcrText: String,
        catalog: List<StockLookupEntry> = LedgerIntentParser.defaultCatalog(),
        existingTransactions: List<Transaction> = emptyList(),
        existingDividends: List<Dividend> = emptyList(),
        referenceToday: LocalDate = LocalDate.now(),
        useOnDeviceLlm: Boolean = false,
        preferredModel: OnDeviceModelInfo? = null,
        preferLlmOverRules: Boolean = false,
    ): StatementImportParseOutcome {
        val cleaned = rawOcrText.trim()
        if (cleaned.isEmpty()) {
            return StatementImportParseOutcome(
                rawOcrText = rawOcrText,
                source = StatementParseSource.RULE_BASED,
                candidates = emptyList(),
                warnings = listOf("未辨識到任何文字內容"),
            )
        }

        if (REJECTED_KEYWORDS.any { cleaned.contains(it) }) {
            return StatementImportParseOutcome(
                rawOcrText = rawOcrText,
                source = StatementParseSource.RULE_BASED,
                candidates = emptyList(),
                rejectedReason = LlmLedgerDraftMapper.REJECTION_DAY_TRADE_SHORT_SELL,
            )
        }

        val ruleItems = parseByRules(
            rawOcrText = cleaned,
            catalog = catalog,
            referenceToday = referenceToday,
        )

        var chosenSource = StatementParseSource.RULE_BASED
        var chosenItems = ruleItems
        val warnings = mutableListOf<String>()

        val canUseLlm = useOnDeviceLlm && preferredModel != null && llmEngine != null
        if (canUseLlm && (preferLlmOverRules || ruleItems.isEmpty())) {
            val llmAttempt = tryParseWithOnDeviceLlm(
                rawOcrText = cleaned,
                catalog = catalog,
                referenceToday = referenceToday,
                model = preferredModel,
                engine = llmEngine,
            )
            when (llmAttempt) {
                is LlmLedgerMapResult.Success -> {
                    chosenSource = StatementParseSource.ON_DEVICE_LLM
                    chosenItems = llmAttempt.items
                    warnings += llmAttempt.verification.warnings
                }

                is LlmLedgerMapResult.Rejected -> {
                    return StatementImportParseOutcome(
                        rawOcrText = rawOcrText,
                        source = StatementParseSource.ON_DEVICE_LLM,
                        candidates = emptyList(),
                        rejectedReason = llmAttempt.reason,
                    )
                }

                is LlmLedgerMapResult.NumericVerificationFailed -> {
                    warnings += "端側 AI 輸出未通過數字一致核對，已回退規則解析"
                }

                is LlmLedgerMapResult.NeedsClarification -> {
                    if (ruleItems.isEmpty() && llmAttempt.items.isNotEmpty()) {
                        chosenSource = StatementParseSource.ON_DEVICE_LLM
                        chosenItems = llmAttempt.items
                        warnings += "部分欄位需人工確認：${llmAttempt.missingFields.joinToString()}"
                    }
                }

                is LlmLedgerMapResult.ParseError -> {
                    warnings += "端側 AI 解析失敗（${llmAttempt.message}），已保留規則解析結果"
                }
            }
        }

        // 對最終結果再跑一次數字溯源確認（純規則亦建立警示資訊供覆核）
        val candidates = chosenItems.mapIndexed { index, item ->
            val duplicateHint = findDuplicateHint(
                draft = item.draft,
                existingTransactions = existingTransactions,
                existingDividends = existingDividends,
            )
            val verification = NumericConsistencyVerifier.verifyLedgerDrafts(
                rawInput = cleaned,
                drafts = listOf(item.draft),
                allowOcrZeroCorrection = true,
            )
            val itemWarnings = (verification as? NumericVerificationResult.Verified)?.warnings.orEmpty()
            StatementImportCandidate(
                id = "ocr_${index}_${System.identityHashCode(item)}",
                draft = item.draft,
                needsLotCheck = item.needsLotCheck,
                isSuspectedDuplicate = duplicateHint != null,
                duplicateHint = duplicateHint,
                numericWarnings = itemWarnings,
                selected = duplicateHint == null,
            )
        }

        return StatementImportParseOutcome(
            rawOcrText = rawOcrText,
            source = chosenSource,
            candidates = candidates,
            warnings = warnings.distinct(),
        )
    }

    private suspend fun tryParseWithOnDeviceLlm(
        rawOcrText: String,
        catalog: List<StockLookupEntry>,
        referenceToday: LocalDate,
        model: OnDeviceModelInfo,
        engine: OnDeviceLlmEngine,
    ): LlmLedgerMapResult {
        val currentState = engine.state.value
        val needsLoad = currentState !is LlmEngineState.Ready || currentState.modelPath != model.absolutePath
        if (needsLoad) {
            val loadRes = engine.load(
                modelPath = model.absolutePath,
                modelName = model.fileName,
                backend = LlmBackendPreference.AUTO_GPU_FALLBACK_CPU,
            )
            if (loadRes.isFailure) {
                return LlmLedgerMapResult.ParseError(loadRes.exceptionOrNull()?.message ?: "模型載入失敗")
            }
        }

        val hint = buildCatalogHint(rawOcrText, catalog)
        val genRes = engine.generate(
            LlmGenerationRequest(
                systemPrompt = LlmLedgerPromptBuilder.buildLedgerSystemPrompt(referenceToday),
                userPrompt = LlmLedgerPromptBuilder.buildLedgerUserPrompt(
                    rawInput = rawOcrText,
                    candidateCatalogHint = hint,
                ),
                responseFormat = LlmResponseFormat.JSON,
                jsonSchema = LlmLedgerPromptBuilder.LEDGER_RESPONSE_JSON_SCHEMA,
                enableThinking = false,
                temperature = 0.0,
                topK = 1,
                topP = 1.0,
            ),
        )
        if (genRes.isFailure) {
            return LlmLedgerMapResult.ParseError(genRes.exceptionOrNull()?.message ?: "推論失敗")
        }

        return LlmLedgerDraftMapper.mapAndVerify(
            rawInput = rawOcrText,
            rawLlmOutput = genRes.getOrThrow().text,
            catalog = catalog,
            allowOcrZeroCorrection = true,
            defaultDate = referenceToday,
        )
    }

    private fun buildCatalogHint(rawOcrText: String, catalog: List<StockLookupEntry>): String? {
        val normalized = normalizeOcrText(rawOcrText)
        val hits = catalog.filter { entry ->
            normalized.contains(entry.symbol, ignoreCase = true) ||
                normalized.contains(entry.name, ignoreCase = true)
        }.take(8)
        return hits.takeIf { it.isNotEmpty() }
            ?.joinToString(",") { "${it.symbol}${it.name}" }
    }

    fun parseByRules(
        rawOcrText: String,
        catalog: List<StockLookupEntry> = LedgerIntentParser.defaultCatalog(),
        referenceToday: LocalDate = LocalDate.now(),
    ): List<MappedLedgerDraftItem> {
        val normalized = normalizeOcrText(rawOcrText)
        val lines = normalized.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()

        val catalogBySymbol = catalog.associateBy { it.symbol.uppercase() }

        // 1. 先判斷是否為股利／收益分配通知書
        if (isDividendSlip(normalized)) {
            parseDividendSlip(lines, normalized, catalogBySymbol, referenceToday)?.let {
                return listOf(it)
            }
        }

        // 2. 掃描表頭基準日期
        val headerDate = findHeaderDate(lines) ?: referenceToday

        // 3. 嘗試逐列解析（多筆或單列表格格式）
        val rowItems = mutableListOf<MappedLedgerDraftItem>()
        for (line in lines) {
            if (isNoiseSummaryLine(line)) continue
            parseCompleteTradeRow(line, headerDate, catalogBySymbol)?.let { rowItems += it }
        }
        if (rowItems.isNotEmpty()) {
            return rowItems
        }

        // 4. 若非單列表格，改用「多行單筆成交單卡片」模式擷取
        parseSingleTradeCard(lines, headerDate, catalogBySymbol)?.let {
            return listOf(it)
        }

        return emptyList()
    }

    private fun isDividendSlip(normalized: String): Boolean =
        DIVIDEND_SLIP_HINTS.any { normalized.contains(it) }

    private fun parseDividendSlip(
        lines: List<String>,
        fullText: String,
        catalogBySymbol: Map<String, StockLookupEntry>,
        referenceToday: LocalDate,
    ): MappedLedgerDraftItem? {
        val symbol = findBestStockSymbol(fullText, catalogBySymbol) ?: return null
        val name = catalogBySymbol[symbol]?.name

        var exDate: LocalDate? = null
        var payDate: LocalDate? = null
        var cashPerShare: BigDecimal? = null
        var stockPerShare: BigDecimal? = null
        var heldShares: BigDecimal? = null
        var nhiFee: BigDecimal? = null
        var remittanceFee: BigDecimal? = null

        for (line in lines) {
            EX_DATE_REGEX.find(line)?.let { m ->
                exDate = parseFlexibleDate(m.groupValues[1]) ?: exDate
            }
            PAY_DATE_REGEX.find(line)?.let { m ->
                payDate = parseFlexibleDate(m.groupValues[1]) ?: payDate
            }
            CASH_DIV_PER_SHARE_REGEX.find(line)?.let { m ->
                cashPerShare = parseDecimal(m.groupValues[1]) ?: cashPerShare
            }
            STOCK_DIV_PER_SHARE_REGEX.find(line)?.let { m ->
                stockPerShare = parseDecimal(m.groupValues[1]) ?: stockPerShare
            }
            HELD_SHARES_REGEX.find(line)?.let { m ->
                heldShares = parseSharesOrLots(m.groupValues[1], m.value.contains('張')) ?: heldShares
            }
            NHI_FEE_REGEX.find(line)?.let { m ->
                nhiFee = parseDecimal(m.groupValues[1]) ?: nhiFee
            }
            REMITTANCE_FEE_REGEX.find(line)?.let { m ->
                remittanceFee = parseDecimal(m.groupValues[1]) ?: remittanceFee
            }
        }

        val hasDividendAmount = (cashPerShare != null && cashPerShare.signum() > 0) ||
            (stockPerShare != null && stockPerShare.signum() > 0)
        if (!hasDividendAmount) return null

        return MappedLedgerDraftItem(
            draft = LedgerDraft.DividendDraft(
                stockSymbol = symbol,
                stockName = name,
                exDate = exDate ?: referenceToday,
                payDate = payDate,
                cashPerShare = cashPerShare,
                stockPerShare = stockPerShare,
                heldShares = heldShares,
                nhiFee = nhiFee,
                remittanceFee = remittanceFee,
            ),
            needsLotCheck = false,
        )
    }

    private fun parseCompleteTradeRow(
        line: String,
        fallbackDate: LocalDate,
        catalogBySymbol: Map<String, StockLookupEntry>,
    ): MappedLedgerDraftItem? {
        val sb = StringBuilder(line)
        val rowDate = extractAndBlankDate(sb) ?: fallbackDate

        val symbolMatch = findBestStockMatch(sb.toString(), catalogBySymbol) ?: return null
        val symbol = symbolMatch.value.uppercase()
        blankOut(sb, symbolMatch.range.first, symbolMatch.range.last + 1)

        val actionMatch = findTradeAction(sb.toString()) ?: return null
        blankOut(sb, actionMatch.range.first, actionMatch.range.last + 1)

        val resolvedName = catalogBySymbol[symbol]?.name
        if (resolvedName != null) {
            stripFirstOccurrence(sb, resolvedName)
        }
        // 移除可能被截斷的股名碎片（如「國泰永續」「元大台灣50」中的數字 50 / 20年 等）
        stripTrailingStockNameTokens(sb)

        // 移除列尾常見非成交欄位（手續費、證交稅、借券費、保證金、實收、成交金額標籤）
        val cleanedRow = stripRowTrailingNoise(sb.toString())

        val shares = extractSharesFromRow(cleanedRow) ?: return null
        val price = extractPriceFromRow(cleanedRow, shares) ?: return null
        if (shares.signum() <= 0 || price.signum() <= 0) return null

        val tradeType = actionMatch.tradeType
        if (tradeType == TradeType.DAY_TRADE_SHORT_SELL) return null

        return MappedLedgerDraftItem(
            draft = LedgerDraft.TradeDraft(
                stockSymbol = symbol,
                stockName = resolvedName,
                tradeType = tradeType,
                shares = shares,
                price = price,
                date = rowDate,
            ),
            needsLotCheck = tradeType == TradeType.SELL_CASH,
        )
    }

    private fun parseSingleTradeCard(
        lines: List<String>,
        headerDate: LocalDate,
        catalogBySymbol: Map<String, StockLookupEntry>,
    ): MappedLedgerDraftItem? {
        val joined = lines.joinToString("\n")
        val symbol = findBestStockSymbol(joined, catalogBySymbol) ?: return null
        val tradeType = findTradeTypeInCard(lines, joined) ?: return null
        if (tradeType == TradeType.DAY_TRADE_SHORT_SELL) return null

        var cardDate: LocalDate? = null
        var shares: BigDecimal? = null
        var price: BigDecimal? = null

        for (line in lines) {
            if (isNoiseSummaryLine(line)) continue
            CARD_DATE_LINE_REGEX.find(line)?.let { m ->
                cardDate = parseFlexibleDate(m.groupValues[1]) ?: cardDate
            }
            LABELED_SHARES_REGEX.find(line)?.let { m ->
                val raw = m.groupValues[1]
                val isLots = line.substring(m.range.first).contains('張')
                shares = parseSharesOrLots(raw, isLots) ?: shares
            }
            LABELED_PRICE_REGEX.find(line)?.let { m ->
                price = parseDecimal(m.groupValues[1]) ?: price
            }
        }

        if (shares == null) {
            EXPLICIT_UNIT_SHARES_REGEX.find(joined)?.let { m ->
                val isLots = m.value.contains('張')
                shares = parseSharesOrLots(m.groupValues[1], isLots)
            }
        }
        if (price == null) {
            EXPLICIT_AT_OR_UNIT_PRICE_REGEX.find(joined)?.let { m ->
                price = parseDecimal(m.groupValues[1])
            }
        }

        val validShares = shares?.takeIf { it.signum() > 0 } ?: return null
        val validPrice = price?.takeIf { it.signum() > 0 } ?: return null

        return MappedLedgerDraftItem(
            draft = LedgerDraft.TradeDraft(
                stockSymbol = symbol,
                stockName = catalogBySymbol[symbol]?.name,
                tradeType = tradeType,
                shares = validShares,
                price = validPrice,
                date = cardDate ?: headerDate,
            ),
            needsLotCheck = tradeType == TradeType.SELL_CASH,
        )
    }

    private fun findDuplicateHint(
        draft: LedgerDraft,
        existingTransactions: List<Transaction>,
        existingDividends: List<Dividend>,
    ): String? {
        return when (draft) {
            is LedgerDraft.TradeDraft -> {
                val symbol = draft.stockSymbol ?: return null
                val shares = draft.shares ?: return null
                val price = draft.price ?: return null
                val date = draft.date ?: return null
                val dup = existingTransactions.firstOrNull { tx ->
                    tx.date == date &&
                        tx.stockSymbol.equals(symbol, ignoreCase = true) &&
                        tx.shares.compareTo(shares) == 0 &&
                        tx.price.compareTo(price) == 0
                }
                dup?.let { "$date ${it.stockSymbol} ${it.shares.stripTrailingZeros().toPlainString()}股 @ ${it.price.stripTrailingZeros().toPlainString()}" }
            }

            is LedgerDraft.DividendDraft -> {
                val symbol = draft.stockSymbol ?: return null
                val exDate = draft.exDate ?: return null
                val cash = draft.cashPerShare
                val dup = existingDividends.firstOrNull { div ->
                    div.exDate == exDate &&
                        div.stockSymbol.equals(symbol, ignoreCase = true) &&
                        (cash == null || div.cashPerShare.compareTo(cash) == 0)
                }
                dup?.let { "$exDate ${it.stockSymbol} 股利紀錄已存在" }
            }

            is LedgerDraft.CashFlowDraft -> null
        }
    }

    private fun findHeaderDate(lines: List<String>): LocalDate? {
        for (line in lines) {
            CARD_DATE_LINE_REGEX.find(line)?.let { m ->
                parseFlexibleDate(m.groupValues[1])?.let { return it }
            }
            if (isNoiseSummaryLine(line)) continue
            ANY_DATE_REGEX.find(line)?.let { m ->
                parseFlexibleDate(m.value)?.let { return it }
            }
        }
        return null
    }

    private fun isNoiseSummaryLine(line: String): Boolean =
        NOISE_LINE_KEYWORDS.any { line.contains(it) } ||
            line.all { it == '-' || it == '=' || it == ' ' }

    private fun extractAndBlankDate(sb: StringBuilder): LocalDate? {
        val match = ANY_DATE_REGEX.find(sb.toString()) ?: return null
        val parsed = parseFlexibleDate(match.value) ?: return null
        blankOut(sb, match.range.first, match.range.last + 1)
        return parsed
    }

    private fun parseFlexibleDate(raw: String): LocalDate? {
        val m = DATE_PARTS_REGEX.matchEntire(raw.trim()) ?: return null
        val yearRaw = m.groupValues[1].toIntOrNull() ?: return null
        val month = m.groupValues[2].toIntOrNull() ?: return null
        val day = m.groupValues[3].toIntOrNull() ?: return null
        val gregorianYear = if (yearRaw in 1..250) yearRaw + 1911 else yearRaw
        return runCatching { LocalDate.of(gregorianYear, month, day) }.getOrNull()
    }

    private data class ActionMatch(val range: IntRange, val tradeType: TradeType)

    private fun findTradeAction(text: String): ActionMatch? {
        for ((keyword, type) in ROW_TRADE_ACTIONS) {
            val idx = text.indexOf(keyword)
            if (idx >= 0) {
                return ActionMatch(idx until (idx + keyword.length), type)
            }
        }
        return null
    }

    private fun findTradeTypeInCard(lines: List<String>, fullText: String): TradeType? {
        for (line in lines) {
            CARD_CATEGORY_REGEX.find(line)?.let { m ->
                val catText = m.groupValues[1]
                findTradeAction(catText)?.let { return it.tradeType }
            }
        }
        findTradeAction(fullText)?.let { return it.tradeType }
        // 支援「買進 現股」或「賣出 現股」顛倒寫法
        if (fullText.contains("買進") && fullText.contains("現股")) return TradeType.BUY_CASH
        if (fullText.contains("賣出") && fullText.contains("現股")) return TradeType.SELL_CASH
        if (fullText.contains("買進")) return TradeType.BUY_CASH
        if (fullText.contains("賣出")) return TradeType.SELL_CASH
        return null
    }

    private fun findBestStockSymbol(
        text: String,
        catalogBySymbol: Map<String, StockLookupEntry>,
    ): String? = findBestStockMatch(text, catalogBySymbol)?.value?.uppercase()

    private fun findBestStockMatch(
        text: String,
        catalogBySymbol: Map<String, StockLookupEntry>,
    ): MatchResult? {
        val matches = STOCK_CODE_REGEX.findAll(text).toList()
        if (matches.isEmpty()) return null
        return matches.firstOrNull { catalogBySymbol.containsKey(it.value.uppercase()) }
            ?: matches.firstOrNull { it.value.length >= 4 && !it.value.startsWith("0") }
            ?: matches.first()
    }

    private fun stripTrailingStockNameTokens(sb: StringBuilder) {
        val text = sb.toString()
        // 清理如「元大台灣50」「國泰20年美債」「元大美債20年」殘留的「20年」「50」以免誤當股數
        val updated = text
            .replace(STOCK_NAME_YEAR_REGEX, " ")
            .replace(STOCK_NAME_50_REGEX, " ")
            .replace(STOCK_NAME_LEVER_NAME_REGEX, " ")
        sb.clear().append(updated)
    }

    private fun stripRowTrailingNoise(rowText: String): String {
        var cleaned = rowText
        for (regex in ROW_TRAILING_NOISE_REGEXES) {
            cleaned = regex.replace(cleaned, " ")
        }
        return cleaned
    }

    private fun extractSharesFromRow(rowText: String): BigDecimal? {
        EXPLICIT_UNIT_SHARES_REGEX.find(rowText)?.let { m ->
            val isLots = m.value.contains('張')
            return parseSharesOrLots(m.groupValues[1], isLots)
        }
        val firstNum = DECIMAL_TOKEN_REGEX.find(rowText) ?: return null
        return parseDecimal(firstNum.value)
    }

    private fun extractPriceFromRow(rowText: String, shares: BigDecimal): BigDecimal? {
        LABELED_PRICE_REGEX.find(rowText)?.let { m ->
            parseDecimal(m.groupValues[1])?.let { return it }
        }
        var working = rowText
        EXPLICIT_UNIT_SHARES_REGEX.find(working)?.let { m ->
            working = working.removeRange(m.range)
        } ?: run {
            DECIMAL_TOKEN_REGEX.find(working)?.let { m ->
                working = working.removeRange(m.range)
            }
        }
        val nums = DECIMAL_TOKEN_REGEX.findAll(working).mapNotNull { parseDecimal(it.value) }.toList()
        if (nums.isEmpty()) return null
        // 若有多個數字（如 成交價 192.50 與 成交金額 96,250），優先回傳第一個不撞 shares 的合理單價
        return nums.firstOrNull { it.signum() > 0 && it.compareTo(shares) != 0 } ?: nums.firstOrNull()
    }

    private fun parseSharesOrLots(rawNum: String, isLots: Boolean): BigDecimal? {
        val base = parseDecimal(rawNum) ?: return null
        val shares = if (isLots) base.multiply(SHARES_PER_LOT) else base
        return shares.takeIf { it.signum() > 0 }?.stripTrailingZeros()
    }

    private fun parseDecimal(raw: String): BigDecimal? {
        val cleaned = raw.trim().replace(",", "")
        return cleaned.toBigDecimalOrNull()?.stripTrailingZeros()
    }

    private fun blankOut(sb: StringBuilder, startInclusive: Int, endExclusive: Int) {
        for (i in startInclusive.coerceAtLeast(0) until endExclusive.coerceAtMost(sb.length)) {
            sb.setCharAt(i, ' ')
        }
    }

    private fun stripFirstOccurrence(sb: StringBuilder, token: String) {
        val idx = sb.indexOf(token)
        if (idx >= 0) {
            blankOut(sb, idx, idx + token.length)
        }
    }

    private fun normalizeOcrText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                in '０'..'９' -> sb.append(('0'.code + (ch.code - '０'.code)).toChar())
                '．' -> sb.append('.')
                '，' -> sb.append(',')
                '：' -> sb.append(':')
                '｜' -> sb.append('|')
                '\u3000' -> sb.append(' ')
                '臺' -> sb.append('台')
                else -> sb.append(ch)
            }
        }
        // 受控將數字前後誤認的 O/o 修正為 0（如 O0631L -> 00631L、1,OOO -> 1,000、235.5O -> 235.50）
        return OCR_O_CORRUPTION_REGEX.replace(sb.toString()) { m ->
            val token = m.value
            if (token.any { it in '0'..'9' } && token.any { it == 'O' || it == 'o' }) {
                token.replace('O', '0').replace('o', '0')
            } else {
                token
            }
        }
    }

    companion object {
        private val SHARES_PER_LOT = BigDecimal(1000)

        private val REJECTED_KEYWORDS = listOf("融資券當沖", "資券當沖", "資券沖", "券資沖")

        private val NOISE_LINE_KEYWORDS = listOf(
            "合計", "總計", "小計", "系統公告", "系統時間", "委託編號", "委託書號",
            "當沖淨損益", "實發金額", "應付金額", "淨收付", "帳號", "例行維護",
        )

        private val DIVIDEND_SLIP_HINTS = listOf(
            "收益分配", "發放通知書", "每單位配發", "除息交易日", "股利發放",
        )

        private val ROW_TRADE_ACTIONS: List<Pair<String, TradeType>> = listOf(
            "現股當沖買" to TradeType.DAY_TRADE_BUY_FIRST,
            "現沖買進" to TradeType.DAY_TRADE_BUY_FIRST,
            "現沖買" to TradeType.DAY_TRADE_BUY_FIRST,
            "現股當沖賣" to TradeType.DAY_TRADE_SELL_FIRST,
            "現沖賣出" to TradeType.DAY_TRADE_SELL_FIRST,
            "現沖賣" to TradeType.DAY_TRADE_SELL_FIRST,
            "融資買進" to TradeType.BUY_MARGIN,
            "融資買入" to TradeType.BUY_MARGIN,
            "融資買" to TradeType.BUY_MARGIN,
            "資買" to TradeType.BUY_MARGIN,
            "融資賣出" to TradeType.SELL_MARGIN,
            "融資賣" to TradeType.SELL_MARGIN,
            "資賣" to TradeType.SELL_MARGIN,
            "融券賣出" to TradeType.SELL_SHORT,
            "融券放空" to TradeType.SELL_SHORT,
            "融券賣" to TradeType.SELL_SHORT,
            "券賣" to TradeType.SELL_SHORT,
            "放空" to TradeType.SELL_SHORT,
            "融券回補" to TradeType.BUY_SHORT,
            "券買" to TradeType.BUY_SHORT,
            "回補" to TradeType.BUY_SHORT,
            "現股買進" to TradeType.BUY_CASH,
            "現股買入" to TradeType.BUY_CASH,
            "現股買" to TradeType.BUY_CASH,
            "現買" to TradeType.BUY_CASH,
            "現股賣出" to TradeType.SELL_CASH,
            "現股賣" to TradeType.SELL_CASH,
            "現賣" to TradeType.SELL_CASH,
        )

        private val OCR_O_CORRUPTION_REGEX = Regex("""[0-9Oo]+(?:,[0-9Oo]{3})*(?:\.[0-9Oo]+)?[A-Za-z]?""")
        private val ANY_DATE_REGEX = Regex("""(?<!\d)\d{3,4}[/-]\d{1,2}[/-]\d{1,2}(?!\d)""")
        private val DATE_PARTS_REGEX = Regex("""(\d{3,4})[/-](\d{1,2})[/-](\d{1,2})""")
        private val CARD_DATE_LINE_REGEX = Regex("""(?:成交日期|交易日期|成交日|日期)\s*[:：]?\s*(\d{3,4}[/-]\d{1,2}[/-]\d{1,2})""")
        private val CARD_CATEGORY_REGEX = Regex("""(?:類別|買賣|交易別)\s*[:：]?\s*([^\n]+)""")

        private val STOCK_CODE_REGEX = Regex("""(?<![A-Za-z0-9.])(00\d{2,4}[A-Za-z]?|[1-9]\d{3}[A-Za-z]?)(?![A-Za-z0-9.])""")
        private val DECIMAL_TOKEN_REGEX = Regex("""\d+(?:,\d{3})*(?:\.\d+)?""")

        private val EXPLICIT_UNIT_SHARES_REGEX = Regex("""(\d+(?:,\d{3})*(?:\.\d+)?)\s*(?:張|股)""")
        private val LABELED_SHARES_REGEX = Regex("""(?:成交股數|累計成交|成交數量|股數|數量)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)\s*(?:張|股)?""")
        private val LABELED_PRICE_REGEX = Regex("""(?:成交價格|成交單價|成交價|均價|單價|價格)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")
        private val EXPLICIT_AT_OR_UNIT_PRICE_REGEX = Regex("""@\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")

        private val EX_DATE_REGEX = Regex("""(?:除息交易日|除權息日|除息日)\s*[:：]?\s*(\d{3,4}[/-]\d{1,2}[/-]\d{1,2})""")
        private val PAY_DATE_REGEX = Regex("""(?:發放日期|發放日|入帳日)\s*[:：]?\s*(\d{3,4}[/-]\d{1,2}[/-]\d{1,2})""")
        private val CASH_DIV_PER_SHARE_REGEX = Regex("""(?:每單位配發金額|每股現金股利|每股配息|配發現金)\s*[:：]?\s*(\d+(?:\.\d+)?)""")
        private val STOCK_DIV_PER_SHARE_REGEX = Regex("""(?:每股股票股利|每股配股)\s*[:：]?\s*(\d+(?:\.\d+)?)""")
        private val HELD_SHARES_REGEX = Regex("""(?:持有股數|基準日股數|基準股數)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)\s*(?:張|股)?""")
        private val NHI_FEE_REGEX = Regex("""(?:二代健保補充保費|二代健保|健保費)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")
        private val REMITTANCE_FEE_REGEX = Regex("""(?:匯費)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")

        private val STOCK_NAME_YEAR_REGEX = Regex("""(?:美債|台灣|國泰|元大|富邦)\S*?\d+年\S*""")
        private val STOCK_NAME_50_REGEX = Regex("""(?:台灣|台|領袖|永續)\s*(?:50|30)\S*""")
        private val STOCK_NAME_LEVER_NAME_REGEX = Regex("""(?:正2|反1)""")

        private val ROW_TRAILING_NOISE_REGEXES = listOf(
            Regex("""(?:實收退保證金|保證金|借券費|證交稅|手續費)\s*[+-]?\s*\d+(?:,\d{3})*(?:\.\d+)?"""),
            Regex("""[+-]\s*\d+(?:,\d{3})*(?:\.\d+)?"""),
        )
    }
}
