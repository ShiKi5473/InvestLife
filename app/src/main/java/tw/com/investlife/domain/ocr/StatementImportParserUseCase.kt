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
import java.math.RoundingMode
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
        var isVerified = true
        var llmNeedsClarification = false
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
                        isVerified = false,
                    )
                }

                is LlmLedgerMapResult.NumericVerificationFailed -> {
                    isVerified = false
                    warnings += "本機 AI 輸出未通過數字一致核對，已回退規則解析"
                }

                is LlmLedgerMapResult.NeedsClarification -> {
                    if (ruleItems.isEmpty() && llmAttempt.items.isNotEmpty()) {
                        chosenSource = StatementParseSource.ON_DEVICE_LLM
                        chosenItems = llmAttempt.items
                        isVerified = false
                        llmNeedsClarification = true
                        warnings += "部分欄位需人工確認：${llmAttempt.missingFields.joinToString()}"
                    }
                }

                is LlmLedgerMapResult.ParseError -> {
                    warnings += "本機 AI 解析失敗（${llmAttempt.message}），已保留規則解析結果"
                }
            }
        }

        val catalogBySymbol = catalog.associateBy { it.symbol.uppercase() }
        // 對最終結果再跑一次數字溯源與合理性檢查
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
            val itemWarnings = mutableListOf<String>()
            var itemRejected = false
            when (verification) {
                is NumericVerificationResult.Verified -> itemWarnings += verification.warnings
                is NumericVerificationResult.Rejected -> {
                    itemRejected = true
                    isVerified = false
                    val numbers = verification.ungrounded.joinToString("、") {
                        it.value.stripTrailingZeros().toPlainString()
                    }
                    itemWarnings += if (numbers.isNotEmpty()) {
                        "截圖上找不到 $numbers，請確認數字"
                    } else {
                        "數字核對未通過，請人工確認"
                    }
                }
            }
            when (val draft = item.draft) {
                is LedgerDraft.TradeDraft -> {
                    val shares = draft.shares
                    if (shares != null && shares.stripTrailingZeros().scale() > 0) {
                        itemRejected = true
                        itemWarnings += "股數不是整數（${shares.stripTrailingZeros().toPlainString()}），請人工確認"
                    }
                    val entry = draft.stockSymbol?.uppercase()?.let { catalogBySymbol[it] }
                    val price = draft.price
                    if (entry != null && price != null && entry.isPriceFarFromLast(price, draft.date, referenceToday)) {
                        itemRejected = true
                        itemWarnings += "成交價 ${price.stripTrailingZeros().toPlainString()} 與最近股價差距過大，請人工確認"
                    }
                }
                is LedgerDraft.DividendDraft -> {
                    if (draft.exDate == null) {
                        itemRejected = true
                        itemWarnings += "缺少除息日，請手動補填"
                    }
                }
                is LedgerDraft.CashFlowDraft -> Unit
            }
            if (item.needsLotCheck && item.draft is LedgerDraft.TradeDraft && item.draft.tradeType == TradeType.DAY_TRADE_SHORT_SELL) {
                itemRejected = true
            }
            if (llmNeedsClarification) {
                itemRejected = true
            }
            val shouldPreselect = duplicateHint == null && !itemRejected
            StatementImportCandidate(
                id = "ocr_${index}_${System.identityHashCode(item)}",
                draft = item.draft,
                needsLotCheck = item.needsLotCheck,
                isSuspectedDuplicate = duplicateHint != null,
                duplicateHint = duplicateHint,
                numericWarnings = itemWarnings.distinct(),
                selected = shouldPreselect,
            )
        }

        val unrecognizedLines = collectUnrecognizedLines(
            rawOcrText = cleaned,
            candidates = candidates,
            catalogBySymbol = catalogBySymbol,
        )

        return StatementImportParseOutcome(
            rawOcrText = rawOcrText,
            source = chosenSource,
            candidates = candidates,
            warnings = warnings.distinct(),
            isVerified = isVerified,
            unrecognizedLines = unrecognizedLines,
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
        val cleanedPromptInput = buildCleanedOcrPromptInput(rawOcrText)
        val genRes = engine.generate(
            LlmGenerationRequest(
                systemPrompt = LlmLedgerPromptBuilder.buildStatementOcrSystemPrompt(referenceToday),
                userPrompt = LlmLedgerPromptBuilder.buildLedgerUserPrompt(
                    rawInput = cleanedPromptInput,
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

    private fun buildCleanedOcrPromptInput(rawOcrText: String): String {
        val normalized = normalizeOcrText(rawOcrText)
        val keptLines = normalized.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isUiChromeLine(it) }
        return if (keptLines.isNotEmpty()) keptLines.joinToString("\n") else normalized
    }

    private fun buildCatalogHint(rawOcrText: String, catalog: List<StockLookupEntry>): String? {
        val normalized = normalizeOcrText(rawOcrText)
        val lines = normalized.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val fuzzyMatchedSymbols = matchCatalogEntriesByText(
            lines = filterChromeAndNoiseLines(lines),
            catalog = catalog,
        ).map { it.symbol.uppercase() }.toSet()

        val hits = catalog.filter { entry ->
            val symUpper = entry.symbol.uppercase()
            val nameNorm = normalizeNameForMatch(entry.name)
            symUpper in fuzzyMatchedSymbols ||
                normalized.contains(symUpper, ignoreCase = true) ||
                (nameNorm.length >= 2 && normalized.contains(nameNorm, ignoreCase = true))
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

        // 1. 先判斷是否為股利／收益分配通知書（支援多筆股利分段）
        if (isDividendSlip(normalized)) {
            val dividendItems = parseDividendSlips(lines, normalized, catalogBySymbol)
            if (dividendItems.isNotEmpty()) {
                return dividendItems
            }
        }

        // 2. 掃描表頭基準日期
        val headerDate = findHeaderDate(lines, referenceToday) ?: referenceToday

        // 3. 嘗試逐列解析（多筆或單列表格格式）
        val rowItems = mutableListOf<MappedLedgerDraftItem>()
        for (line in lines) {
            if (isNonTradeLine(line)) continue
            parseCompleteTradeRow(line, headerDate, catalogBySymbol, catalog)?.let { rowItems += it }
        }
        if (rowItems.isNotEmpty()) {
            return rowItems
        }

        // 4. 若非單列表格，先嘗試拆分為多張成交單卡片，各自獨立解析（避免折疊殘卡片或鄰近卡片相互汙染）
        val cardSections = splitIntoTradeCardSections(lines, headerDate.year)
        if (cardSections.isNotEmpty()) {
            val cardItems = cardSections.mapNotNull { section ->
                parseSingleTradeCard(
                    lines = section.lines,
                    headerDate = headerDate,
                    referenceToday = referenceToday,
                    catalogBySymbol = catalogBySymbol,
                    catalog = catalog,
                    inheritedYear = section.inheritedYear,
                )
            }
            if (cardItems.isNotEmpty()) {
                return cardItems
            }
        }

        // 5. 最終後備：整段作為單筆卡片解析
        val firstYearHeader = lines.firstNotNullOfOrNull { parseYearHeader(it) }
        parseSingleTradeCard(
            lines = lines,
            headerDate = headerDate,
            referenceToday = referenceToday,
            catalogBySymbol = catalogBySymbol,
            catalog = catalog,
            inheritedYear = firstYearHeader ?: headerDate.year,
        )?.let {
            return listOf(it)
        }

        return emptyList()
    }

    private fun isDividendSlip(normalized: String): Boolean =
        DIVIDEND_SLIP_HINTS.any { normalized.contains(it) }

    private fun parseDividendSlips(
        lines: List<String>,
        fullText: String,
        catalogBySymbol: Map<String, StockLookupEntry>,
    ): List<MappedLedgerDraftItem> {
        // 依股代號出現處分段，避免多筆股利通知混成一筆
        val chunks = mutableListOf<MutableList<String>>()
        for (line in lines) {
            val hasCode = STOCK_CODE_REGEX.containsMatchIn(ANY_DATE_REGEX.replace(line, " "))
            val currentHasAmount = chunks.lastOrNull()?.any {
                CASH_DIV_PER_SHARE_REGEX.containsMatchIn(it) || STOCK_DIV_PER_SHARE_REGEX.containsMatchIn(it)
            } == true
            if (chunks.isEmpty() || (hasCode && currentHasAmount)) {
                chunks += mutableListOf(line)
            } else {
                chunks.last() += line
            }
        }
        val items = chunks.mapNotNull { chunk ->
            parseDividendSlip(chunk, chunk.joinToString("\n"), catalogBySymbol)
        }
        return if (items.isNotEmpty()) items else listOfNotNull(parseDividendSlip(lines, fullText, catalogBySymbol))
    }

    private fun parseDividendSlip(
        lines: List<String>,
        fullText: String,
        catalogBySymbol: Map<String, StockLookupEntry>,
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

        // I8: 缺少除息日時不可靜默填入今天，保留 null 讓上層警告並取消預勾
        return MappedLedgerDraftItem(
            draft = LedgerDraft.DividendDraft(
                stockSymbol = symbol,
                stockName = name,
                exDate = exDate,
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
        catalog: List<StockLookupEntry>,
    ): MappedLedgerDraftItem? {
        val sb = StringBuilder(line)
        val rowDate = extractAndBlankDate(sb) ?: extractAndBlankShortDate(sb, fallbackDate) ?: fallbackDate
        // I3: 讀數字前先清掉時間、列首序號與英數委託單號
        blankPattern(sb, TIME_TOKEN_REGEX)
        blankPattern(sb, LEADING_ROW_INDEX_REGEX)
        blankPattern(sb, ALPHANUMERIC_ORDER_TOKEN_REGEX)

        var symbolMatch = findBestStockMatch(sb.toString(), catalogBySymbol)
        var symbol = symbolMatch?.value?.uppercase()
        if (symbolMatch != null && (symbol == null || !catalogBySymbol.containsKey(symbol))) {
            val nameMatch = matchCatalogEntriesByText(listOf(sb.toString()), catalog).firstOrNull()
            if (nameMatch != null) {
                symbol = nameMatch.symbol.uppercase()
                symbolMatch = null
            }
        }
        if (symbol == null) {
            symbol = matchCatalogEntriesByText(listOf(sb.toString()), catalog).firstOrNull()?.symbol?.uppercase()
                ?: return null
        }

        val actionMatch = findTradeAction(sb.toString()) ?: return null
        // I5: 券商簡稱與清單不同時，直接清掉代號與動作關鍵字之間的文字，避免名稱中的數字被當成股數
        if (symbolMatch != null) {
            if (symbolMatch.range.last < actionMatch.range.first) {
                blankOut(sb, symbolMatch.range.first, actionMatch.range.last + 1)
            } else {
                blankOut(sb, symbolMatch.range.first, symbolMatch.range.last + 1)
                blankOut(sb, actionMatch.range.first, actionMatch.range.last + 1)
            }
        } else {
            blankOut(sb, actionMatch.range.first, actionMatch.range.last + 1)
        }

        val resolvedName = catalogBySymbol[symbol]?.name
        if (resolvedName != null) {
            stripFirstOccurrence(sb, normalizeOcrText(resolvedName))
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

    private data class TradeCardSection(
        val lines: List<String>,
        val inheritedYear: Int?,
    )

    private fun splitIntoTradeCardSections(
        lines: List<String>,
        defaultYear: Int,
    ): List<TradeCardSection> {
        val sections = mutableListOf<TradeCardSection>()
        var currentLines = mutableListOf<String>()
        var currentYear: Int? = null
        var sectionYear: Int? = null

        fun flushSection() {
            if (currentLines.isNotEmpty()) {
                sections += TradeCardSection(
                    lines = currentLines.toList(),
                    inheritedYear = sectionYear ?: currentYear ?: defaultYear,
                )
                currentLines = mutableListOf()
            }
            sectionYear = currentYear
        }

        fun hasCardField(sectionLines: List<String>): Boolean = sectionLines.any { line ->
            LABELED_SHARES_REGEX.containsMatchIn(line) ||
                LABELED_PRICE_REGEX.containsMatchIn(line) ||
                LABELED_GROSS_AMOUNT_REGEX.containsMatchIn(line) ||
                CARD_CATEGORY_REGEX.containsMatchIn(line) ||
                LABELED_NET_AMOUNT_REGEX.containsMatchIn(line)
        }

        for (line in lines) {
            val yearFromHeader = parseYearHeader(line)
            if (yearFromHeader != null) {
                currentYear = yearFromHeader
                if (hasCardField(currentLines)) {
                    flushSection()
                } else {
                    sectionYear = yearFromHeader
                }
                continue
            }

            if (isUiChromeLine(line)) continue

            if (CARD_STOCK_HEADER_REGEX.matches(line) && hasCardField(currentLines)) {
                flushSection()
                sectionYear = yearFromHeaderOrDefault(currentYear, defaultYear)
                currentLines.add(line)
                continue
            }

            // I1: 國泰表格格式可能只有「日期＋名稱＋股數＋金額」而無「成交股數」標籤，遇到下一個日期列且目前段已有欄位即分段
            val lineStartsNewDate = ANY_DATE_REGEX.containsMatchIn(line) || SHORT_MONTH_DAY_REGEX.containsMatchIn(line)
            if (lineStartsNewDate &&
                hasCardField(currentLines) &&
                currentLines.any { ANY_DATE_REGEX.containsMatchIn(it) || SHORT_MONTH_DAY_REGEX.containsMatchIn(it) } &&
                !CARD_DATE_LINE_REGEX.containsMatchIn(line)
            ) {
                flushSection()
                sectionYear = yearFromHeaderOrDefault(currentYear, defaultYear)
                currentLines.add(line)
                continue
            }

            if (LABELED_SHARES_REGEX.containsMatchIn(line) &&
                currentLines.any { LABELED_SHARES_REGEX.containsMatchIn(it) }
            ) {
                val carryHeader = mutableListOf<String>()
                var idx = currentLines.lastIndex
                while (idx >= 0 && carryHeader.size < 2) {
                    val tail = currentLines[idx]
                    val isTailField = LABELED_SHARES_REGEX.containsMatchIn(tail) ||
                        LABELED_PRICE_REGEX.containsMatchIn(tail) ||
                        LABELED_GROSS_AMOUNT_REGEX.containsMatchIn(tail) ||
                        CARD_CATEGORY_REGEX.containsMatchIn(tail) ||
                        LABELED_NET_AMOUNT_REGEX.containsMatchIn(tail) ||
                        isNoiseSummaryLine(tail)
                    if (isTailField) break
                    carryHeader.add(0, tail)
                    idx--
                }
                if (carryHeader.isNotEmpty()) {
                    repeat(carryHeader.size) { currentLines.removeAt(currentLines.lastIndex) }
                }
                flushSection()
                sectionYear = currentYear ?: defaultYear
                currentLines.addAll(carryHeader)
                currentLines.add(line)
                continue
            }

            if (currentLines.isEmpty()) {
                sectionYear = currentYear ?: defaultYear
            }
            currentLines.add(line)
        }

        flushSection()
        return sections
    }

    private fun yearFromHeaderOrDefault(currentYear: Int?, defaultYear: Int): Int =
        currentYear ?: defaultYear

    private fun parseSingleTradeCard(
        lines: List<String>,
        headerDate: LocalDate,
        referenceToday: LocalDate,
        catalogBySymbol: Map<String, StockLookupEntry>,
        catalog: List<StockLookupEntry>,
        inheritedYear: Int? = null,
    ): MappedLedgerDraftItem? {
        val signedNetAmount = lines.firstNotNullOfOrNull { line ->
            if (SUMMARY_TOTAL_KEYWORDS.any { line.contains(it) }) return@firstNotNullOfOrNull null
            LABELED_NET_AMOUNT_REGEX.find(line)?.let { m -> parseSignedDecimal(m.groupValues[1]) }
        }
        val candidateLines = filterChromeAndNoiseLines(lines)
        val joined = candidateLines.joinToString("\n")
        val symbol = resolveStockInCard(candidateLines, catalogBySymbol, catalog) ?: return null
        var tradeType = findTradeTypeInCard(candidateLines, joined)

        var cardDate: LocalDate? = null
        var shares: BigDecimal? = null
        var price: BigDecimal? = null
        var grossAmount: BigDecimal? = null

        for (line in candidateLines) {
            CARD_DATE_LINE_REGEX.find(line)?.let { m ->
                cardDate = parseFlexibleDate(m.groupValues[1]) ?: cardDate
            }
            if (cardDate == null) {
                ANY_DATE_REGEX.find(line)?.let { m ->
                    cardDate = parseFlexibleDate(m.value) ?: cardDate
                }
            }
            LABELED_SHARES_REGEX.find(line)?.let { m ->
                val raw = m.groupValues[1]
                val isLots = line.substring(m.range.first).contains('張')
                shares = parseSharesOrLots(raw, isLots) ?: shares
            }
            LABELED_PRICE_REGEX.find(line)?.let { m ->
                price = parseDecimal(m.groupValues[1]) ?: price
            }
            LABELED_GROSS_AMOUNT_REGEX.find(line)?.let { m ->
                grossAmount = parseDecimal(m.groupValues[1]) ?: grossAmount
            }
        }

        if (cardDate == null) {
            val effectiveYear = inheritedYear ?: headerDate.year
            for (line in candidateLines) {
                parseShortMonthDay(line, effectiveYear, referenceToday)?.let {
                    cardDate = it
                    return@let
                }
                if (cardDate != null) break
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
        if (shares == null) {
            shares = extractSharesFromDateRowFallback(
                lines = candidateLines,
                price = price,
                grossAmount = grossAmount,
            )
        }
        if (price == null && shares != null && shares.signum() > 0 && grossAmount != null && grossAmount.signum() > 0) {
            price = grossAmount.divide(shares, 4, RoundingMode.HALF_UP).stripTrailingZeros()
        }

        // 僅針對現股交易以淨收付正負號輔助消歧（不影響融資／融券／當沖）
        if (tradeType == TradeType.SELL_CASH &&
            signedNetAmount != null &&
            signedNetAmount.signum() < 0 &&
            (grossAmount == null || signedNetAmount.abs().compareTo(grossAmount) >= 0)
        ) {
            tradeType = TradeType.BUY_CASH
        }
        if (tradeType == null &&
            signedNetAmount != null &&
            grossAmount != null &&
            grossAmount.signum() > 0 &&
            !joined.contains('資') &&
            !joined.contains('券') &&
            !joined.contains('沖')
        ) {
            tradeType = when {
                signedNetAmount.signum() < 0 && signedNetAmount.abs().compareTo(grossAmount) >= 0 ->
                    TradeType.BUY_CASH

                signedNetAmount.signum() > 0 &&
                    signedNetAmount.compareTo(grossAmount) < 0 &&
                    grossAmount.subtract(signedNetAmount).divide(grossAmount, 4, RoundingMode.HALF_UP) <= BigDecimal("0.01") &&
                    candidateLines.any { CARD_CATEGORY_REGEX.containsMatchIn(it) } ->
                    TradeType.SELL_CASH

                else -> null
            }
        }

        val resolvedTradeType = tradeType ?: return null
        if (resolvedTradeType == TradeType.DAY_TRADE_SHORT_SELL) return null

        val validShares = shares?.takeIf { it.signum() > 0 } ?: return null
        val rawPrice = price?.takeIf { it.signum() > 0 } ?: return null
        val validPrice = healMissingDecimalPointPrice(
            price = rawPrice,
            shares = validShares,
            grossAmount = grossAmount,
            dateRowLines = candidateLines,
        )

        return MappedLedgerDraftItem(
            draft = LedgerDraft.TradeDraft(
                stockSymbol = symbol,
                stockName = catalogBySymbol[symbol]?.name,
                tradeType = resolvedTradeType,
                shares = validShares,
                price = validPrice,
                date = cardDate ?: headerDate,
            ),
            needsLotCheck = resolvedTradeType == TradeType.SELL_CASH,
        )
    }

    /**
     * 找出帳戶裡疑似同一筆的紀錄；解析當下與寫入前都要檢查。
     */
    fun findDuplicateHint(
        draft: LedgerDraft,
        existingTransactions: List<Transaction>,
        existingDividends: List<Dividend>,
    ): String? {
        return when (draft) {
            is LedgerDraft.TradeDraft -> {
                val symbol = draft.stockSymbol?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                val shares = draft.shares ?: return null
                val price = draft.price ?: return null
                val date = draft.date ?: return null
                val exactDup = existingTransactions.firstOrNull { tx ->
                    tx.date == date &&
                        tx.stockSymbol.trim().equals(symbol, ignoreCase = true) &&
                        tx.shares.compareTo(shares) == 0 &&
                        tx.price.compareTo(price) == 0
                }
                if (exactDup != null) {
                    return "$date ${exactDup.stockSymbol} ${exactDup.shares.stripTrailingZeros().toPlainString()}股 @ ${exactDup.price.stripTrailingZeros().toPlainString()}"
                }
                val mergedOrPartialDup = existingTransactions.firstOrNull { tx ->
                    tx.date == date &&
                        tx.stockSymbol.trim().equals(symbol, ignoreCase = true) &&
                        tx.price.compareTo(price) == 0 &&
                        (draft.tradeType == null || tx.tradeType.isBuySide == draft.tradeType.isBuySide)
                }
                mergedOrPartialDup?.let {
                    "同日同價已有紀錄：${it.stockSymbol} ${it.shares.stripTrailingZeros().toPlainString()}股 @ ${it.price.stripTrailingZeros().toPlainString()}（可能已合併登錄）"
                }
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

    private fun findHeaderDate(lines: List<String>, referenceToday: LocalDate): LocalDate? {
        for (line in lines) {
            CARD_DATE_LINE_REGEX.find(line)?.let { m ->
                parseFlexibleDate(m.groupValues[1])?.let { return it }
            }
            if (isNoiseSummaryLine(line)) continue
            ANY_DATE_REGEX.find(line)?.let { m ->
                parseFlexibleDate(m.value)?.let { return it }
            }
        }
        var activeYear: Int? = null
        for (line in lines) {
            parseYearHeader(line)?.let {
                activeYear = it
                return@let
            }
            if (isNonTradeLine(line)) continue
            parseShortMonthDay(line, activeYear ?: referenceToday.year, referenceToday)?.let { return it }
        }
        return null
    }

    private fun parseYearHeader(line: String): Int? {
        val m = YEAR_HEADER_LINE_REGEX.matchEntire(line) ?: return null
        val rawYear = m.groupValues[1].toIntOrNull() ?: return null
        val gregorianYear = if (rawYear in 1..250) rawYear + 1911 else rawYear
        return gregorianYear.takeIf { it in 1990..2100 }
    }

    private fun parseShortMonthDay(
        line: String,
        fallbackYear: Int,
        referenceToday: LocalDate,
    ): LocalDate? {
        if (ANY_DATE_REGEX.containsMatchIn(line)) return null
        val m = SHORT_MONTH_DAY_REGEX.find(line) ?: return null
        val month = m.groupValues[1].toIntOrNull() ?: return null
        val day = m.groupValues[2].toIntOrNull() ?: return null
        val candidate = runCatching { LocalDate.of(fallbackYear, month, day) }.getOrNull() ?: return null
        // I7: 未寫年份的月/日若晚於今天，自動減一年（例如 2027-01-04 匯入 12/30 → 2026-12-30）
        return if (candidate.isAfter(referenceToday)) candidate.minusYears(1) else candidate
    }

    private fun extractAndBlankShortDate(sb: StringBuilder, fallbackDate: LocalDate): LocalDate? {
        if (ANY_DATE_REGEX.containsMatchIn(sb.toString())) return null
        val match = SHORT_MONTH_DAY_REGEX.find(sb.toString()) ?: return null
        val month = match.groupValues[1].toIntOrNull() ?: return null
        val day = match.groupValues[2].toIntOrNull() ?: return null
        val candidate = runCatching { LocalDate.of(fallbackDate.year, month, day) }.getOrNull() ?: return null
        blankOut(sb, match.range.first, match.range.last + 1)
        return if (candidate.isAfter(fallbackDate)) candidate.minusYears(1) else candidate
    }

    private fun blankPattern(sb: StringBuilder, regex: Regex) {
        regex.findAll(sb.toString()).toList().forEach { m ->
            blankOut(sb, m.range.first, m.range.last + 1)
        }
    }

    private fun collectUnrecognizedLines(
        rawOcrText: String,
        candidates: List<StatementImportCandidate>,
        catalogBySymbol: Map<String, StockLookupEntry>,
    ): List<String> {
        if (candidates.isEmpty()) return emptyList()
        val matchedSymbols = candidates.mapNotNull {
            when (val d = it.draft) {
                is LedgerDraft.TradeDraft -> d.stockSymbol?.uppercase()
                is LedgerDraft.DividendDraft -> d.stockSymbol?.uppercase()
                is LedgerDraft.CashFlowDraft -> null
            }
        }.toSet()
        val matchedNames = matchedSymbols.mapNotNull { catalogBySymbol[it]?.name?.let(::normalizeNameForMatch) }.toSet()
        return normalizeOcrText(rawOcrText).lines()
            .map { it.trim() }
            .filter { line ->
                line.isNotEmpty() &&
                    !isNonTradeLine(line) &&
                    parseYearHeader(line) == null &&
                    !LABELED_SHARES_REGEX.containsMatchIn(line) &&
                    !LABELED_PRICE_REGEX.containsMatchIn(line) &&
                    !LABELED_GROSS_AMOUNT_REGEX.containsMatchIn(line) &&
                    !LABELED_NET_AMOUNT_REGEX.containsMatchIn(line) &&
                    !CARD_DATE_LINE_REGEX.containsMatchIn(line) &&
                    !CARD_CATEGORY_REGEX.containsMatchIn(line) &&
                    hasTradeActionKeyword(line) &&
                    matchedSymbols.none { line.contains(it, ignoreCase = true) } &&
                    matchedNames.none { it.length >= 2 && normalizeNameForMatch(line).contains(it) }
            }
            .distinct()
    }

    private fun hasTradeActionKeyword(line: String): Boolean =
        ROW_TRADE_ACTIONS.any { (kw, _) -> line.contains(kw) } || line.contains("買進") || line.contains("賣出")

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
        // I6: 交易別（融資/融券/當沖）與買賣別分開寫時，先各自偵測再組合
        val isMargin = fullText.contains("融資")
        val isShort = fullText.contains("融券")
        val isDayTrade = fullText.contains("當沖") || fullText.contains("現沖")
        val isBuy = fullText.contains("買進") || fullText.contains("買入") || fullText.contains("回補")
        val isSell = fullText.contains("賣出") || fullText.contains("放空")
        return when {
            isMargin && isBuy -> TradeType.BUY_MARGIN
            isMargin && isSell -> TradeType.SELL_MARGIN
            isShort && isSell -> TradeType.SELL_SHORT
            isShort && isBuy -> TradeType.BUY_SHORT
            isDayTrade && isBuy -> TradeType.DAY_TRADE_BUY_FIRST
            isDayTrade && isSell -> TradeType.DAY_TRADE_SELL_FIRST
            isBuy -> TradeType.BUY_CASH
            isSell -> TradeType.SELL_CASH
            else -> null
        }
    }

    private fun filterChromeAndNoiseLines(lines: List<String>): List<String> =
        lines.filterNot { isNonTradeLine(it) }

    private fun isUiChromeLine(line: String): Boolean =
        STATUS_BAR_LINE_REGEX.containsMatchIn(line) ||
            ACCOUNT_HEADER_LINE_REGEX.containsMatchIn(line) ||
            BOTTOM_NAV_LINE_REGEX.containsMatchIn(line) ||
            UI_CHROME_LINE_REGEX.containsMatchIn(line)

    private fun isNonTradeLine(line: String): Boolean =
        isNoiseSummaryLine(line) || isUiChromeLine(line)

    private fun resolveStockInCard(
        lines: List<String>,
        catalogBySymbol: Map<String, StockLookupEntry>,
        catalog: List<StockLookupEntry>,
    ): String? {
        // I2: 先比對股票名稱，再檢查代號；掃描代號前先排除價格／價金／淨收付／股數標籤的數字，避免 4 位數金額撞到其他股號
        matchCatalogEntriesByText(lines, catalog).firstOrNull()?.let {
            return it.symbol.uppercase()
        }
        val cleanedText = lines.joinToString("\n") { line ->
            var working = ANY_DATE_REGEX.replace(line, " ")
            working = TIME_TOKEN_REGEX.replace(working, " ")
            working = ACCOUNT_PAIR_REGEX.replace(working, " ")
            working = LETTER_ORDER_CODE_REGEX.replace(working, " ")
            working = LABELED_PRICE_REGEX.replace(working, " ")
            working = LABELED_GROSS_AMOUNT_REGEX.replace(working, " ")
            working = LABELED_NET_AMOUNT_REGEX.replace(working, " ")
            working = LABELED_SHARES_REGEX.replace(working, " ")
            working = parseYearHeader(working)?.let { " " } ?: working
            working
        }
        val codeMatches = STOCK_CODE_REGEX.findAll(cleanedText).toList()
        codeMatches.firstOrNull { catalogBySymbol.containsKey(it.value.uppercase()) }?.let {
            return it.value.uppercase()
        }
        return findBestStockMatch(cleanedText, catalogBySymbol)?.value?.uppercase()
    }

    private fun matchCatalogEntriesByText(
        lines: List<String>,
        catalog: List<StockLookupEntry>,
    ): List<StockLookupEntry> {
        if (lines.isEmpty() || catalog.isEmpty()) return emptyList()
        val lineTokens = lines.map { cleanLineForNameMatch(it) }.filter { it.isNotEmpty() }
        if (lineTokens.isEmpty()) return emptyList()

        val searchWindows = buildList {
            addAll(lineTokens)
            for (i in 0 until lineTokens.lastIndex) {
                add(lineTokens[i] + lineTokens[i + 1])
            }
        }.distinct()

        data class ScoredEntry(
            val entry: StockLookupEntry,
            val isExact: Boolean,
            val score: Double,
            val nameLen: Int,
        ) {
            val effectiveRankScore: Double
                get() = nameLen.toDouble() * score + if (isExact) 0.25 else 0.0
        }

        val scored = mutableListOf<ScoredEntry>()
        for (entry in catalog) {
            val target = normalizeNameForMatch(entry.name)
            if (target.length < 2) continue

            if (searchWindows.any { it.contains(target) }) {
                scored += ScoredEntry(entry, isExact = true, score = 1.0, nameLen = target.length)
                continue
            }

            if (target.length >= 4) {
                val bestFuzzy = bestFuzzyWindowScore(searchWindows, target)
                if (bestFuzzy > 0.0) {
                    scored += ScoredEntry(entry, isExact = false, score = bestFuzzy, nameLen = target.length)
                }
            }
        }

        return scored
            .sortedWith(
                compareByDescending<ScoredEntry> { it.effectiveRankScore }
                    .thenByDescending { it.isExact }
                    .thenByDescending { it.nameLen },
            )
            .map { it.entry }
            .distinctBy { it.symbol.uppercase() }
    }

    private fun cleanLineForNameMatch(line: String): String {
        var working = ANY_DATE_REGEX.replace(line, " ")
        working = SHORT_MONTH_DAY_REGEX.replace(working, " ")
        working = LETTER_ORDER_CODE_REGEX.replace(working, " ")
        working = STANDALONE_NUMBER_TOKEN_REGEX.replace(working, " ")
        for ((keyword, _) in ROW_TRADE_ACTIONS) {
            working = working.replace(keyword, " ")
        }
        val sb = StringBuilder(working.length)
        for (ch in working) {
            when {
                ch == '臺' -> sb.append('台')
                ch in '\u4E00'..'\u9FFF' || ch in '0'..'9' -> sb.append(ch)
                ch in 'a'..'z' || ch in 'A'..'Z' -> sb.append(ch.uppercaseChar())
            }
        }
        return sb.toString()
    }

    private fun normalizeNameForMatch(name: String): String {
        val sb = StringBuilder(name.length)
        for (ch in name) {
            when {
                ch == '臺' -> sb.append('台')
                ch in '\u4E00'..'\u9FFF' || ch in '0'..'9' -> sb.append(ch)
                ch in 'a'..'z' || ch in 'A'..'Z' -> sb.append(ch.uppercaseChar())
            }
        }
        return sb.toString()
    }

    private fun bestFuzzyWindowScore(windows: List<String>, target: String): Double {
        val len = target.length
        val maxMismatches = if (len >= 6) 2 else 1
        var best = 0.0

        for (hay in windows) {
            if (hay.length < len) continue
            for (start in 0..(hay.length - len)) {
                var mismatches = 0
                var criticalMismatch = false
                for (i in 0 until len) {
                    val tc = target[i]
                    val hc = hay[start + i]
                    if (tc != hc) {
                        // 數字（如正2/反1/50）與方向關鍵字（正/反）必須精確一致
                        if (tc in '0'..'9' || tc == '正' || tc == '反') {
                            criticalMismatch = true
                            break
                        }
                        mismatches++
                        if (mismatches > maxMismatches) break
                    }
                }
                if (!criticalMismatch && mismatches <= maxMismatches) {
                    val ratio = (len - mismatches).toDouble() / len.toDouble()
                    if (ratio >= 0.75 && ratio > best) {
                        best = ratio
                    }
                }
            }
        }
        return best
    }

    private fun extractSharesFromDateRowFallback(
        lines: List<String>,
        price: BigDecimal?,
        grossAmount: BigDecimal?,
    ): BigDecimal? {
        for (line in lines) {
            if (!ANY_DATE_REGEX.containsMatchIn(line)) continue
            val sb = StringBuilder(line)
            extractAndBlankDate(sb)
            stripTrailingStockNameTokens(sb)
            val cleaned = CJK_ATTACHED_DIGIT_REGEX.replace(sb.toString(), " ")
            val nums = DECIMAL_TOKEN_REGEX.findAll(cleaned)
                .mapNotNull { parseDecimal(it.value) }
                .filter { it.signum() > 0 }
                .toList()
            if (nums.isEmpty()) continue

            if (price != null && price.signum() > 0) {
                for (candidate in nums) {
                    val estimatedGross = candidate.multiply(price)
                    if (grossAmount != null && grossAmount.signum() > 0) {
                        val relDiff = estimatedGross.subtract(grossAmount).abs()
                            .divide(grossAmount, 4, RoundingMode.HALF_UP)
                        if (relDiff <= MAX_GROSS_DIFF_RATIO) {
                            return candidate
                        }
                    } else {
                        val matchedSibling = nums.any { other ->
                            other.compareTo(candidate) != 0 &&
                                estimatedGross.subtract(other).abs()
                                    .divide(other, 4, RoundingMode.HALF_UP) <= MAX_NET_DIFF_RATIO
                        }
                        if (matchedSibling) {
                            return candidate
                        }
                    }
                }
            }

            if (nums.size >= 2 && nums.first().stripTrailingZeros().scale() <= 0) {
                return nums.first()
            }
        }
        return null
    }

    private fun healMissingDecimalPointPrice(
        price: BigDecimal,
        shares: BigDecimal,
        grossAmount: BigDecimal?,
        dateRowLines: List<String>,
    ): BigDecimal {
        // 僅在 OCR 辨識出純整數價格（遺失小數點）時檢查是否被放大 10/100/1000 倍
        if (price.stripTrailingZeros().scale() > 0 || shares.signum() <= 0) return price

        val (referenceImplied, tolerance) = if (grossAmount != null && grossAmount.signum() > 0) {
            grossAmount.divide(shares, 6, RoundingMode.HALF_UP) to MAX_HEAL_GROSS_DIFF_RATIO
        } else {
            val siblingAmounts = extractDateRowNumbers(dateRowLines)
                .filter { it.compareTo(shares) != 0 && it.compareTo(price) != 0 }
            val fallbackTotal = siblingAmounts.firstOrNull { it.signum() > 0 } ?: return price
            fallbackTotal.divide(shares, 6, RoundingMode.HALF_UP) to MAX_HEAL_NET_DIFF_RATIO
        }
        if (referenceImplied.signum() <= 0) return price

        val currentRelDiff = price.subtract(referenceImplied).abs()
            .divide(referenceImplied, 6, RoundingMode.HALF_UP)
        if (currentRelDiff <= MAX_NET_DIFF_RATIO) return price

        for (divisor in DECIMAL_SCALE_DIVISORS) {
            val candidate = price.divide(divisor, 4, RoundingMode.HALF_UP).stripTrailingZeros()
            val relDiff = candidate.subtract(referenceImplied).abs()
                .divide(referenceImplied, 6, RoundingMode.HALF_UP)
            if (relDiff <= tolerance) {
                return candidate
            }
        }
        return price
    }

    private fun extractDateRowNumbers(lines: List<String>): List<BigDecimal> = buildList {
        for (line in lines) {
            if (!ANY_DATE_REGEX.containsMatchIn(line)) continue
            val sb = StringBuilder(line)
            extractAndBlankDate(sb)
            stripTrailingStockNameTokens(sb)
            val cleaned = CJK_ATTACHED_DIGIT_REGEX.replace(sb.toString(), " ")
            DECIMAL_TOKEN_REGEX.findAll(cleaned)
                .mapNotNull { parseDecimal(it.value) }
                .filter { it.signum() > 0 }
                .forEach { add(it) }
        }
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

    private fun parseSignedDecimal(raw: String): BigDecimal? {
        val cleaned = raw.trim().replace(",", "").replace(" ", "")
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
                else -> sb.append(SIMPLIFIED_TO_TRADITIONAL_CHAR_MAP[ch] ?: ch)
            }
        }
        // 受控將數字前後誤認的 O/o 修正為 0（如 O0631L -> 00631L、1,OOO -> 1,000、235.5O -> 235.50）
        var result = OCR_O_CORRUPTION_REGEX.replace(sb.toString()) { m ->
            val token = m.value
            if (token.any { it in '0'..'9' } && token.any { it == 'O' || it == 'o' }) {
                token.replace('O', '0').replace('o', '0')
            } else {
                token
            }
        }
        // 修正繁體中文券商截圖高頻 OCR 錯別字
        for ((typo, canonical) in OCR_TYPO_REPLACEMENTS) {
            result = result.replace(typo, canonical)
        }
        result = OCR_TRAILING_SUBTOTAL_TYPO_REGEX.replace(result, "合計")
        return result
    }

    companion object {
        private val SHARES_PER_LOT = BigDecimal(1000)
        private val MAX_GROSS_DIFF_RATIO = BigDecimal("0.03")
        private val MAX_NET_DIFF_RATIO = BigDecimal("0.05")
        private val MAX_HEAL_GROSS_DIFF_RATIO = BigDecimal("0.015")
        private val MAX_HEAL_NET_DIFF_RATIO = BigDecimal("0.03")
        private val DECIMAL_SCALE_DIVISORS = listOf(
            BigDecimal(10),
            BigDecimal(100),
            BigDecimal(1000),
        )

        private val REJECTED_KEYWORDS = listOf("融資券當沖", "資券當沖", "資券沖", "券資沖")

        private val SIMPLIFIED_TO_TRADITIONAL_CHAR_MAP: Map<Char, Char> = mapOf(
            '臺' to '台',
            '现' to '現',
            '卖' to '賣',
            '买' to '買',
            '资' to '資',
            '冲' to '沖',
            '责' to '責',
            '员' to '員',
            '页' to '頁',
            '贵' to '貴',
            '贯' to '貫',
            '单' to '單',
            '价' to '價',
            '数' to '數',
            '续' to '續',
            '镇' to '鎮',
            '费' to '費',
            '税' to '稅',
            '证' to '證',
            '计' to '計',
            '账' to '帳',
            '号' to '號',
            '净' to '淨',
            '湾' to '灣',
            '权' to '權',
            '楼' to '樓',
            '进' to '進',
            '银' to '銀',
            '电' to '電',
            '积' to '積',
            '鸿' to '鴻',
            '联' to '聯',
            '发' to '發',
            '华' to '華',
            '国' to '國',
            '丰' to '豐',
            '广' to '廣',
            '达' to '達',
            '长' to '長',
            '荣' to '榮',
            '阳' to '陽',
            '纬' to '緯',
            '创' to '創',
            '产' to '產',
            '业' to '業',
            '债' to '債',
            '领' to '領',
            '备' to '備',
            '注' to '註',
            '币' to '幣',
            '别' to '別',
            '实' to '實',
            '总' to '總',
            '汇' to '匯',
            '补' to '補',
            '当' to '當',
            '还' to '還',
            '仓' to '倉',
            '开' to '開',
            '损' to '損',
            '万' to '萬',
            '块' to '塊',
            '张' to '張',
            '个' to '個',
            '选' to '選',
            '报' to '報',
            '复' to '複',
            '托' to '託',
            '筛' to '篩',
            '关' to '關',
            '贾' to '賈',
            '偿' to '償',
            '锁' to '鎖',
            '记' to '記',
            '书' to '書',
            '画' to '畫',
        )

        private val OCR_TYPO_REPLACEMENTS: List<Pair<String, String>> = listOf(
            "賈賣別" to "買賣別",
            "買責別" to "買賣別",
            "買貰別" to "買賣別",
            "買貴別" to "買賣別",
            "買賈別" to "買賣別",
            "買責" to "買賣",
            "現股責出" to "現股賣出",
            "現股員進" to "現股買進",
            "現責" to "現賣",
            "現貰" to "現賣",
            "現貴" to "現賣",
            "現貫" to "現賣",
            "現員" to "現買",
            "現頁" to "現買",
            "現賈" to "現買",
            "現貝" to "現買",
            "資責" to "資賣",
            "資員" to "資買",
            "資賈" to "資買",
            "資貝" to "資買",
            "券責" to "券賣",
            "券員" to "券買",
            "券賈" to "券買",
            "券貝" to "券買",
            "現沖責" to "現沖賣",
            "現沖員" to "現沖買",
            "現沖賈" to "現沖買",
            "現沖貝" to "現沖買",
            "成交服數" to "成交股數",
            "成交股教" to "成交股數",
            "現服" to "現股",
            "零服" to "零股",
            "服利" to "股利",
            "配服" to "配股",
            "單償" to "單價",
            "均償" to "均價",
            "償金" to "價金",
            "成交慎金" to "成交價金",
            "成交償金" to "成交價金",
            "成交債金" to "成交價金",
            "成交儥金" to "成交價金",
            "成交價全" to "成交價金",
            "成交單慎" to "成交單價",
            "成交單儥" to "成交單價",
            "成交單償" to "成交單價",
            "成交單債" to "成交單價",
            "成交單賃" to "成交單價",
            "成交單質" to "成交單價",
            "成交償" to "成交價",
            "成交債" to "成交價",
            "成交儥" to "成交價",
            "成交慎" to "成交價",
            "成交賃" to "成交價",
            "成交慣" to "成交價",
            "成交質" to "成交價",
            "手鎮費" to "手續費",
            "手績費" to "手續費",
            "手鎖費" to "手續費",
            "手讀費" to "手續費",
            "手贖費" to "手續費",
            "手纜費" to "手續費",
            "纜費" to "續費",
            "委記書號" to "委託書號",
            "委託畫號" to "委託書號",
            "委記畫號" to "委託書號",
            "交易税" to "交易稅",
        )
        private val OCR_TRAILING_SUBTOTAL_TYPO_REGEX = Regex("""(?<=[\s\d])台計(?=$|\s)""")

        private val SUMMARY_TOTAL_KEYWORDS = listOf("合計", "總計", "小計")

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
        private val ANY_DATE_REGEX = Regex("""(?<!\d)\d{3,4}[/.-]\d{1,2}[/.-]\d{1,2}(?!\d)""")
        private val DATE_PARTS_REGEX = Regex("""(\d{3,4})[/.-](\d{1,2})[/.-](\d{1,2})""")
        private val YEAR_HEADER_LINE_REGEX = Regex("""^\s*(\d{3,4})\s*年(?:\s*[vV▾▼▽⌄›»＞])?\s*$""")
        private val SHORT_MONTH_DAY_REGEX = Regex("""(?<![\d/:.-])(0?[1-9]|1[0-2])[/-](0?[1-9]|[12]\d|3[01])(?![\d/:.-])""")
        private val TIME_TOKEN_REGEX = Regex("""(?<!\d)\d{1,2}:\d{2}(?::\d{2})?(?!\d)""")
        private val LEADING_ROW_INDEX_REGEX = Regex("""^\s*\d{1,2}\s+(?=\S)""")
        private val ALPHANUMERIC_ORDER_TOKEN_REGEX = Regex("""(?<![A-Za-z0-9])[A-Za-z]+\d{2,}(?![A-Za-z0-9])""")
        private val CARD_STOCK_HEADER_REGEX = Regex("""^\s*(?:00\d{2,4}[A-Za-z]?|[1-9]\d{3}[A-Za-z]?)\s+(?:\d{3,4}[/-])?\d{1,2}[/-]\d{1,2}\s*$""")
        private val CARD_DATE_LINE_REGEX = Regex("""(?:成交日期|交易日期|成交日|日期)\s*[:：]?\s*(\d{3,4}[/-]\d{1,2}[/-]\d{1,2})""")
        private val CARD_CATEGORY_REGEX = Regex("""(?:類別|買賣別|買賣|交易別)\s*[:：]?\s*([^\n]+)""")

        private val STOCK_CODE_REGEX = Regex("""(?<![A-Za-z0-9.])(00\d{2,4}[A-Za-z]?|[1-9]\d{3}[A-Za-z]?)(?![A-Za-z0-9.])""")
        private val DECIMAL_TOKEN_REGEX = Regex("""\d+(?:,\d{3})*(?:\.\d+)?""")

        private val EXPLICIT_UNIT_SHARES_REGEX = Regex("""(\d+(?:,\d{3})*(?:\.\d+)?)\s*(?:張|股)""")
        private val LABELED_SHARES_REGEX = Regex("""(?:成交股數|累計成交|成交數量|股數|數量)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)\s*(?:張|股)?""")
        private val LABELED_PRICE_REGEX = Regex("""(?:成交價格|成交單價|成交價|均價|單價|價格)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")
        private val LABELED_GROSS_AMOUNT_REGEX = Regex("""(?:成交價金|成交金額|價金|(?<![\u4E00-\u9FFF])成本)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")
        private val LABELED_NET_AMOUNT_REGEX = Regex("""(?:淨收付金額|淨收付)\s*[:：]?\s*([+-]?\s*\d+(?:,\d{3})*(?:\.\d+)?)""")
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
        private val STANDALONE_NUMBER_TOKEN_REGEX = Regex("""(?<![\u4E00-\u9FFFA-Za-z.])\d+(?:,\d{3})*(?:\.\d+)?(?![\u4E00-\u9FFFA-Za-z])""")
        private val CJK_ATTACHED_DIGIT_REGEX = Regex("""(?<=[\u4E00-\u9FFF])\d+""")
        private val ACCOUNT_PAIR_REGEX = Regex("""\b\d{4}\s+\d{5,}\b""")
        private val LETTER_ORDER_CODE_REGEX = Regex("""(?<![A-Za-z0-9])[A-Za-z]\d{4,}(?![A-Za-z0-9])""")
        private val STATUS_BAR_LINE_REGEX = Regex("""^\d{1,2}:\d{2}\s+.*(?:VPN|5G|4G|Wi-?Fi|%|\.\d{2})""", RegexOption.IGNORE_CASE)
        private val ACCOUNT_HEADER_LINE_REGEX = Regex("""(?:帳務\s+\d{4}\s+\d{5,}|\b\d{4}\s+\d{6,}\b|證券-.*分公司|分公司\s*\d{5,})""")
        private val BOTTOM_NAV_LINE_REGEX = Regex("""(?:自選.*報價.*下單|行情.*選股.*下單)""")
        private val UI_CHROME_LINE_REGEX = Regex("""(?:證券.*期權|對帳單.*交割款|幣別.*台幣|^[Q\s]*篩選|總覽.*台股.*海外|全部買賣別|對帳單明細.*匯出|^帳務$)""")

        private val ROW_TRAILING_NOISE_REGEXES = listOf(
            Regex("""(?:實收退保證金|保證金|借券費|證交稅|手續費)\s*[+-]?\s*\d+(?:,\d{3})*(?:\.\d+)?"""),
            Regex("""[+-]\s*\d+(?:,\d{3})*(?:\.\d+)?"""),
        )
    }
}
