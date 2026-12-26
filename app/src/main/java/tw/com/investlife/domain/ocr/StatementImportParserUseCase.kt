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
import tw.com.investlife.domain.ai.NumericTraceEntry
import tw.com.investlife.domain.ai.NumericTraceReason
import tw.com.investlife.domain.ai.NumericVerificationResult
import tw.com.investlife.domain.ai.OnDeviceLlmEngine
import tw.com.investlife.domain.ai.OnDeviceModelInfo
import tw.com.investlife.domain.input.LedgerDateParser
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.StockLookupEntry
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.model.Transaction
import tw.com.investlife.worker.WorkScheduler
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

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

    private data class RuleDraftItem(
        val mapped: MappedLedgerDraftItem,
        val warnings: List<String> = emptyList(),
        val forceUnselected: Boolean = false,
        val fromLotsColumn: Boolean = false,
    )

    private data class RuleParseResult(
        val items: List<RuleDraftItem>,
        val unrecognizedLines: List<String>,
    )

    private data class StockResolution(
        val symbol: String,
        val matchedCodeRange: IntRange?,
        val matchedLineIndex: Int,
    )

    private data class TableHeaderInfo(
        val isLotsColumn: Boolean = false,
        val hasSharesColumn: Boolean = false,
        val hasPriceColumn: Boolean = false,
        val hasAmountColumn: Boolean = false,
        val priceBeforeShares: Boolean? = null,
        val hasOrderAndFillColumns: Boolean = false,
    ) {
        val hasExplicitQuantityColumn: Boolean
            get() = isLotsColumn || hasSharesColumn
    }

    private data class ParsedNumber(
        val value: BigDecimal,
        val hasDecimalPoint: Boolean,
        val start: Int,
        val end: Int,
    )

    private data class RowParseResult(
        val item: RuleDraftItem,
    )

    suspend fun parse(
        rawOcrText: String,
        catalog: List<StockLookupEntry> = LedgerIntentParser.defaultCatalog(),
        existingTransactions: List<Transaction> = emptyList(),
        existingDividends: List<Dividend> = emptyList(),
        referenceToday: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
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

        val ruleResult = parseByRulesDetailed(
            rawOcrText = cleaned,
            catalog = catalog,
            referenceToday = referenceToday,
        )

        var chosenSource = StatementParseSource.RULE_BASED
        var chosenItems: List<RuleDraftItem> = ruleResult.items
        var isVerified = true
        var llmNeedsClarification = false
        val warnings = mutableListOf<String>()

        val canUseLlm = useOnDeviceLlm && preferredModel != null && llmEngine != null
        if (canUseLlm && (preferLlmOverRules || ruleResult.items.isEmpty())) {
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
                    chosenItems = llmAttempt.items.map { RuleDraftItem(mapped = it) }
                    warnings += formatTraceWarnings(llmAttempt.verification.traces)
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
                    if (ruleResult.items.isEmpty() && llmAttempt.items.isNotEmpty()) {
                        chosenSource = StatementParseSource.ON_DEVICE_LLM
                        chosenItems = llmAttempt.items.map { RuleDraftItem(mapped = it) }
                        isVerified = false
                        llmNeedsClarification = true
                        val localizedFields = llmAttempt.missingFields.map { translateFieldName(it) }
                        warnings += if (localizedFields.isNotEmpty()) {
                            "部分欄位需人工確認：${localizedFields.joinToString("、")}"
                        } else {
                            "部分欄位需人工確認"
                        }
                    }
                }

                is LlmLedgerMapResult.ParseError -> {
                    warnings += "本機 AI 解析失敗（${llmAttempt.message}），已保留規則解析結果"
                }
            }
        }

        val catalogBySymbol = catalog.associateBy { it.symbol.uppercase() }
        // 對最終結果再跑一次數字溯源與合理性檢查
        val candidates = chosenItems.mapIndexed { index, ruleItem ->
            val item = ruleItem.mapped
            val duplicateHint = findDuplicateHint(
                draft = item.draft,
                existingTransactions = existingTransactions,
                existingDividends = existingDividends,
            )
            val verifierInput = if (ruleItem.fromLotsColumn && item.draft is LedgerDraft.TradeDraft && item.draft.shares != null) {
                val lots = item.draft.shares.divide(SHARES_PER_LOT).stripTrailingZeros().toPlainString()
                "$cleaned ${lots}張"
            } else {
                cleaned
            }
            val verification = NumericConsistencyVerifier.verifyLedgerDrafts(
                rawInput = verifierInput,
                drafts = listOf(item.draft),
                allowOcrZeroCorrection = true,
            )
            val itemWarnings = mutableListOf<String>()
            var itemRejected = ruleItem.forceUnselected
            itemWarnings += ruleItem.warnings

            when (verification) {
                is NumericVerificationResult.Verified -> {
                    itemWarnings += formatTraceWarnings(verification.traces)
                }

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
                    if (price != null && price > StockLookupEntry.MAX_PLAUSIBLE_PRICE) {
                        itemRejected = true
                        itemWarnings += "成交價 ${price.stripTrailingZeros().toPlainString()} 過高，請人工確認"
                    } else if (entry != null && price != null && entry.isPriceFarFromLast(price, draft.date, referenceToday)) {
                        itemRejected = true
                        itemWarnings += "成交價 ${price.stripTrailingZeros().toPlainString()} 與最近股價差距過大，請人工確認"
                    }
                    if (draft.date == null) {
                        itemRejected = true
                        itemWarnings += "缺少成交日，請手動補填"
                    }
                }

                is LedgerDraft.DividendDraft -> {
                    if (draft.exDate == null) {
                        itemRejected = true
                        itemWarnings += "缺少除息日，請手動補填"
                    }
                }

                is LedgerDraft.CashFlowDraft -> {
                    if (draft.date == null) {
                        itemRejected = true
                        itemWarnings += "缺少日期，請手動補填"
                    }
                }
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

        val unrecognizedLines = if (chosenSource == StatementParseSource.RULE_BASED) {
            ruleResult.unrecognizedLines
        } else {
            emptyList()
        }

        return StatementImportParseOutcome(
            rawOcrText = rawOcrText,
            source = chosenSource,
            candidates = candidates,
            warnings = warnings.distinct(),
            isVerified = isVerified,
            unrecognizedLines = unrecognizedLines,
        )
    }

    private fun formatTraceWarnings(traces: List<NumericTraceEntry>): List<String> =
        traces.mapNotNull { trace ->
            val fieldLabel = translateFieldName(trace.fieldName.substringAfterLast('.'))
            val valueStr = trace.value.stripTrailingZeros().toPlainString()
            when (trace.reason) {
                NumericTraceReason.OCR_ZERO_NORMALIZED ->
                    "$fieldLabel（$valueStr）經 OCR 字母 O 轉數字 0，請確認"
                NumericTraceReason.DERIVED_PRICE_TOTAL_DIV_SHARES ->
                    "$fieldLabel（$valueStr）由成交金額推算，請確認"
                else -> null
            }
        }.distinct()

    private fun translateFieldName(raw: String): String = when (raw) {
        "stockSymbol" -> "股票代號"
        "stockName" -> "股票名稱"
        "tradeType" -> "交易類型"
        "shares" -> "股數"
        "price" -> "成交價"
        "date" -> "成交日"
        "exDate" -> "除息日"
        "payDate" -> "發放日"
        "cashPerShare" -> "每股現金股利"
        "stockPerShare" -> "每股股票股利"
        "heldShares" -> "持有股數"
        "nhiFee" -> "二代健保費"
        "remittanceFee" -> "匯費"
        "amount" -> "金額"
        "cashFlowType" -> "異動類型"
        else -> raw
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
            defaultDate = null,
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
        val lines = filterChromeAndNoiseLines(normalized.lines().map { it.trim() }.filter { it.isNotEmpty() })
        val catalogBySymbol = catalog.associateBy { it.symbol.uppercase() }
        val resolved = resolveStockInLines(lines, catalogBySymbol, catalog)?.symbol
        val fuzzyMatchedSymbols = matchCatalogEntriesByText(
            lines = lines,
            catalog = catalog,
        ).map { it.symbol.uppercase() }.toSet()

        val hits = catalog.filter { entry ->
            val symUpper = entry.symbol.uppercase()
            val nameNorm = normalizeNameForMatch(entry.name)
            symUpper == resolved ||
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
        referenceToday: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
    ): List<MappedLedgerDraftItem> =
        parseByRulesDetailed(rawOcrText, catalog, referenceToday).items.map { it.mapped }

    private fun parseByRulesDetailed(
        rawOcrText: String,
        catalog: List<StockLookupEntry>,
        referenceToday: LocalDate,
    ): RuleParseResult {
        val normalized = normalizeOcrText(rawOcrText)
        val lines = normalized.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return RuleParseResult(emptyList(), emptyList())

        val catalogBySymbol = catalog.associateBy { it.symbol.uppercase() }

        // 1. 股利／收益分配通知書（支援多筆股利分段）
        if (isDividendSlip(normalized)) {
            val dividendResult = parseDividendSlips(lines, catalogBySymbol, catalog, referenceToday)
            if (dividendResult.items.isNotEmpty()) {
                return dividendResult
            }
        }

        // 2. 掃描表頭基準日期（找不到就維持 null，不用今天代替）
        val headerDate = findHeaderDate(lines, referenceToday)

        // 3. 嘗試逐列解析（多筆或單列表格格式），同時追蹤表頭欄位順序與分組日期
        val rowItems = mutableListOf<RuleDraftItem>()
        val consumedRowIndices = mutableSetOf<Int>()
        val unrecognizedRowLines = mutableListOf<String>()
        var activeGroupDate: LocalDate? = null
        var activeHeader: TableHeaderInfo? = null
        var activeYear: Int? = null

        for ((index, line) in lines.withIndex()) {
            parseYearHeader(line)?.let {
                activeYear = it
                consumedRowIndices += index
                return@let
            }
            if (parseYearHeader(line) != null) continue

            if (isNonTradeLine(line)) {
                // 「日期 115/12/01 帳號 ...」「成交日 2026/12/01 委託編號 ...」雖含雜訊關鍵字，仍要取出群組日期
                if (SUMMARY_TOTAL_KEYWORDS.none { line.contains(it) } && findTradeAction(line) == null && !isPageFractionLine(line)) {
                    val datesOnLine = extractAllFullDates(line)
                    if (datesOnLine.isNotEmpty()) {
                        activeGroupDate = pickAnchorDate(datesOnLine, referenceToday)
                    }
                }
                consumedRowIndices += index
                continue
            }

            parseTableHeader(line)?.let {
                activeHeader = it
                consumedRowIndices += index
                return@let
            }
            if (parseTableHeader(line) != null) continue

            val rowAttempt = parseCompleteTradeRow(
                line = line,
                anchorDate = activeGroupDate ?: headerDate,
                referenceToday = referenceToday,
                explicitYear = activeYear,
                headerInfo = activeHeader,
                catalogBySymbol = catalogBySymbol,
                catalog = catalog,
            )
            if (rowAttempt != null) {
                rowItems += rowAttempt.item
                consumedRowIndices += index
                continue
            }

            // 非成交列上的完整日期視為後續列的群組日期（例如「2026/12/24 成交回報」）
            if (findTradeAction(line) == null && !isPageFractionLine(line)) {
                val datesOnLine = extractAllFullDates(line)
                if (datesOnLine.isNotEmpty()) {
                    activeGroupDate = pickAnchorDate(datesOnLine, referenceToday)
                    consumedRowIndices += index
                    continue
                }
            }

            if (isPotentiallyUnrecognizedLine(line, catalogBySymbol, catalog)) {
                unrecognizedRowLines += line
            }
        }

        if (rowItems.isNotEmpty()) {
            return RuleParseResult(
                items = rowItems,
                unrecognizedLines = unrecognizedRowLines.distinct(),
            )
        }

        // 4. 若非單列表格，拆分為多張成交單卡片／國泰表格區塊，各自獨立解析
        val cardSections = splitIntoTradeCardSections(lines, headerDate?.year)
        if (cardSections.isNotEmpty()) {
            val cardItems = mutableListOf<RuleDraftItem>()
            val unrecognizedCardLines = mutableListOf<String>()
            for (section in cardSections) {
                val parsed = parseSingleTradeCard(
                    lines = section.lines,
                    headerDate = headerDate,
                    referenceToday = referenceToday,
                    catalogBySymbol = catalogBySymbol,
                    catalog = catalog,
                    inheritedYear = section.inheritedYear,
                )
                if (parsed != null) {
                    cardItems += parsed
                } else {
                    unrecognizedCardLines += summarizeUnrecognizedSection(section.lines, catalogBySymbol, catalog)
                }
            }
            if (cardItems.isNotEmpty()) {
                return RuleParseResult(
                    items = cardItems,
                    unrecognizedLines = unrecognizedCardLines.distinct(),
                )
            }
            return RuleParseResult(
                items = emptyList(),
                unrecognizedLines = unrecognizedCardLines.distinct(),
            )
        }

        // 5. 最終後備：整段作為單筆卡片解析
        val firstYearHeader = lines.firstNotNullOfOrNull { parseYearHeader(it) }
        val fallbackCard = parseSingleTradeCard(
            lines = lines,
            headerDate = headerDate,
            referenceToday = referenceToday,
            catalogBySymbol = catalogBySymbol,
            catalog = catalog,
            inheritedYear = firstYearHeader ?: headerDate?.year,
        )
        if (fallbackCard != null) {
            return RuleParseResult(listOf(fallbackCard), emptyList())
        }

        val fallbackUnrecognized = lines
            .filter { isPotentiallyUnrecognizedLine(it, catalogBySymbol, catalog) }
            .distinct()
        return RuleParseResult(emptyList(), fallbackUnrecognized)
    }

    private fun isDividendSlip(normalized: String): Boolean =
        DIVIDEND_SLIP_HINTS.any { normalized.contains(it) }

    private fun parseDividendSlips(
        lines: List<String>,
        catalogBySymbol: Map<String, StockLookupEntry>,
        catalog: List<StockLookupEntry>,
        referenceToday: LocalDate,
    ): RuleParseResult {
        val chunks = mutableListOf<MutableList<String>>()

        fun chunkHasAmount(chunk: List<String>): Boolean = chunk.any {
            CASH_DIV_PER_SHARE_REGEX.containsMatchIn(it) || STOCK_DIV_PER_SHARE_REGEX.containsMatchIn(it)
        }

        fun chunkHasStock(chunk: List<String>): Boolean =
            resolveStockInLines(chunk, catalogBySymbol, catalog) != null

        fun lineHasStock(line: String): Boolean =
            resolveStockInLines(listOf(line), catalogBySymbol, catalog) != null

        for (line in lines) {
            if (isUiChromeLine(line)) continue
            val current = chunks.lastOrNull()
            val shouldSplit = if (current == null) {
                true
            } else {
                val hasAmt = chunkHasAmount(current)
                val hasStk = chunkHasStock(current)
                val lineStartsDivFields = EX_DATE_REGEX.containsMatchIn(line) || CASH_DIV_PER_SHARE_REGEX.containsMatchIn(line)
                val lineHasCodeOrName = lineHasStock(line)
                val currentHasExDate = current.any { EX_DATE_REGEX.containsMatchIn(it) }
                val currentHasCash = current.any { CASH_DIV_PER_SHARE_REGEX.containsMatchIn(it) }
                val lineIsNewDividendRecord =
                    (lineHasCodeOrName && hasAmt && hasStk) ||
                        (hasAmt && hasStk && lineStartsDivFields && (currentHasExDate || currentHasCash))
                // 避免「證券名稱 鴻海 (2317)」被上一筆結尾的標籤混淆；只要已有一筆完整的股票＋配息即分段
                lineIsNewDividendRecord
            }
            if (shouldSplit) {
                chunks += mutableListOf(line)
            } else {
                chunks.last() += line
            }
        }

        val items = mutableListOf<RuleDraftItem>()
        val unrecognized = mutableListOf<String>()
        for (chunk in chunks) {
            val parsed = parseDividendSlip(chunk, catalogBySymbol, catalog, referenceToday)
            if (parsed != null) {
                items += parsed
            } else {
                val meaningful = chunk.filter {
                    !isNonTradeLine(it) &&
                        !DIVIDEND_SLIP_HINTS.any { hint -> it.contains(hint) && !it.any(Char::isDigit) } &&
                        isPotentiallyUnrecognizedLine(it, catalogBySymbol, catalog)
                }
                unrecognized += meaningful
            }
        }
        return RuleParseResult(items, unrecognized.distinct())
    }

    private fun parseDividendSlip(
        lines: List<String>,
        catalogBySymbol: Map<String, StockLookupEntry>,
        catalog: List<StockLookupEntry>,
        referenceToday: LocalDate,
    ): RuleDraftItem? {
        val cleanedLines = filterChromeAndNoiseLines(lines).filterNot { it.isBlank() }
        val stockRes = resolveStockInLines(cleanedLines, catalogBySymbol, catalog) ?: return null
        val symbol = stockRes.symbol
        val name = catalogBySymbol[symbol]?.name

        var exDate: LocalDate? = null
        var exShortMonthDay: Pair<Int, Int>? = null
        var payDate: LocalDate? = null
        var payShortMonthDay: Pair<Int, Int>? = null
        var cashPerShare: BigDecimal? = null
        var stockPerShare: BigDecimal? = null
        var heldShares: BigDecimal? = null
        var nhiFee: BigDecimal? = null
        var remittanceFee: BigDecimal? = null
        val warnings = mutableListOf<String>()
        var forceUnselected = false

        for (line in lines) {
            EX_DATE_REGEX.find(line)?.let { m ->
                val raw = m.groupValues[1]
                val full = parseFlexibleDate(raw)
                if (full != null) {
                    exDate = full
                } else {
                    parseShortMonthDayParts(raw)?.let { exShortMonthDay = it }
                }
            }
            PAY_DATE_REGEX.find(line)?.let { m ->
                val raw = m.groupValues[1]
                val full = parseFlexibleDate(raw)
                if (full != null) {
                    payDate = full
                } else {
                    parseShortMonthDayParts(raw)?.let { payShortMonthDay = it }
                }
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

        if (payDate == null && payShortMonthDay != null) {
            val (m, d) = payShortMonthDay
            val latest = LedgerDateParser.latestMonthDay(m, d, referenceToday)
            val upcoming = latest?.let { LedgerDateParser.upcomingMonthDay(it, referenceToday) }
            payDate = upcoming ?: latest
        }

        if (exDate == null && exShortMonthDay != null) {
            val (m, d) = exShortMonthDay
            if (payDate != null) {
                exDate = LedgerDateParser.latestMonthDay(m, d, payDate)
            } else {
                val latest = LedgerDateParser.latestMonthDay(m, d, referenceToday)
                val upcoming = latest?.let { LedgerDateParser.upcomingMonthDay(it, referenceToday) }
                if (latest != null && upcoming != null) {
                    val distLatest = abs(ChronoUnit.DAYS.between(latest, referenceToday))
                    val distUpcoming = abs(ChronoUnit.DAYS.between(upcoming, referenceToday))
                    val chosen = if (distUpcoming < distLatest) upcoming else latest
                    exDate = chosen
                    warnings += "除息日未寫年份，暫以 $chosen 處理，請確認是否正確"
                    forceUnselected = true
                } else {
                    exDate = latest
                }
            }
        }

        // 單列表格型股利明細（例如「2026/12/11 2330 台積電 每股配息 5 持有股數 1,000 發放日 2027/01/08」）沒有「除息日」標籤
        if (exDate == null && exShortMonthDay == null) {
            val bareLine = cleanedLines.firstOrNull { line ->
                CASH_DIV_PER_SHARE_REGEX.containsMatchIn(line)
            }
            if (bareLine != null) {
                var sanitized = PAY_DATE_REGEX.replace(bareLine, " ")
                sanitized = NON_EX_DATE_LABELED_REGEX.replace(sanitized, " ")
                ANY_DATE_REGEX.find(sanitized)?.let { m ->
                    exDate = parseFlexibleDate(m.value)
                }
            }
        }

        val hasDividendAmount = (cashPerShare != null && cashPerShare.signum() > 0) ||
            (stockPerShare != null && stockPerShare.signum() > 0)
        if (!hasDividendAmount) return null

        // I8: 缺少除息日時不可靜默填入今天，保留 null 讓上層警告並取消預勾
        return RuleDraftItem(
            mapped = MappedLedgerDraftItem(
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
            ),
            warnings = warnings,
            forceUnselected = forceUnselected,
        )
    }

    private fun parseCompleteTradeRow(
        line: String,
        anchorDate: LocalDate?,
        referenceToday: LocalDate,
        explicitYear: Int?,
        headerInfo: TableHeaderInfo?,
        catalogBySymbol: Map<String, StockLookupEntry>,
        catalog: List<StockLookupEntry>,
    ): RowParseResult? {
        val actionMatch = findTradeAction(line) ?: return null
        val tradeType = actionMatch.tradeType
        if (tradeType == TradeType.DAY_TRADE_SHORT_SELL) return null

        val sb = StringBuilder(line)
        val warnings = mutableListOf<String>()
        var forceUnselected = false

        // 1. 先抽第一個完整日期當 rowDate，其餘完整日期全部塗掉（避免交割日蓋掉成交日或混入數字）
        val fullDateMatches = ANY_DATE_REGEX.findAll(sb.toString()).toList()
        var rowDate: LocalDate? = null
        for (m in fullDateMatches) {
            val parsed = parseFlexibleDate(m.value)
            if (parsed != null) {
                if (rowDate == null) rowDate = parsed
                blankOut(sb, m.range.first, m.range.last + 1)
            }
        }

        // 2. 清掉時間、列首序號、英數委託單號
        blankPattern(sb, TIME_TOKEN_REGEX)
        blankPattern(sb, LEADING_ROW_INDEX_REGEX)
        blankPattern(sb, ALPHANUMERIC_ORDER_TOKEN_REGEX)

        // 3. 在動作之前出現的短日期才可能是成交日；後面的短日期（例如交割日 01/06 或區間 1-5）一律只塗掉不採用
        val actionNow = findTradeAction(sb.toString()) ?: actionMatch
        val shortDateMatches = SHORT_MONTH_DAY_REGEX.findAll(sb.toString()).toList()
        for (m in shortDateMatches) {
            val month = m.groupValues[1].toIntOrNull() ?: continue
            val day = m.groupValues[2].toIntOrNull() ?: continue
            val beforeAction = m.range.last < actionNow.range.first
            val shouldUse = rowDate == null && (beforeAction || anchorDate == null)
            if (shouldUse) {
                val resolved = resolveShortMonthDay(
                    month = month,
                    day = day,
                    explicitYear = explicitYear,
                    anchorDate = anchorDate,
                    referenceToday = referenceToday,
                )
                if (resolved != null) {
                    rowDate = resolved.first
                    resolved.second?.let {
                        warnings += it
                        forceUnselected = true
                    }
                }
            }
            blankOut(sb, m.range.first, m.range.last + 1)
        }
        val finalDate = rowDate ?: anchorDate

        // 4. 解析股票（共用 5 層優先序，並保留代號位置供 S4／R9 使用）
        val stockRes = resolveStockInLines(listOf(sb.toString()), catalogBySymbol, catalog) ?: return null
        val symbol = stockRes.symbol
        val resolvedName = catalogBySymbol[symbol]?.name
        val symRange = stockRes.matchedCodeRange

        // 5. 移除帶標籤的列尾雜訊（手續費、證交稅、保證金、借券費等），並另記淨收付提示
        val (noiseStrippedStr, netAmountHint) = stripRowTrailingNoiseWithNetHint(sb.toString())
        val work = StringBuilder(noiseStrippedStr)
        val act = findTradeAction(work.toString()) ?: return null

        // 6. S4: 代號之後還有 >= 2 個合法數字時，塗掉代號之前的文字（排除前置委託序號 12345 / 00123）
        if (symRange != null) {
            val afterSymEnd = (symRange.last + 1).coerceAtMost(work.length)
            val afterSymText = work.substring(afterSymEnd)
            val afterSymWithoutAction = findTradeAction(afterSymText)?.let {
                afterSymText.removeRange(it.range)
            } ?: afterSymText
            val numsAfterSym = parseStrictNumbers(afterSymWithoutAction)
            if (numsAfterSym.size >= 2 && symRange.first > 0) {
                blankOut(work, 0, symRange.first)
            }
        }

        // 7. R9: 只有在買賣別之後仍有 >= 2 個合法數字，且代號與買賣別之間沒有小數價格或可與後方乘積吻合的數字時，才整段塗掉
        val afterActText = work.substring((act.range.last + 1).coerceAtMost(work.length))
        val numsAfterAct = parseStrictNumbers(afterActText)
        val betweenNums = if (symRange != null && symRange.last < act.range.first) {
            parseStrictNumbers(work.substring((symRange.last + 1).coerceAtMost(act.range.first), act.range.first))
        } else {
            emptyList()
        }
        val betweenHasPriceLikeNumber = betweenNums.any { bn ->
            bn.hasDecimalPoint || (numsAfterAct.size >= 2 && numsAfterAct.any { a ->
                numsAfterAct.any { b -> a !== b && (isCloseRatio(bn.value.multiply(a.value), b.value, MAX_GROSS_DIFF_RATIO) || isCloseRatio(bn.value.multiply(b.value), a.value, MAX_GROSS_DIFF_RATIO)) }
            })
        }
        if (symRange != null && symRange.last < act.range.first && numsAfterAct.size >= 2 && !betweenHasPriceLikeNumber) {
            blankOut(work, symRange.first, act.range.last + 1)
        } else {
            if (symRange != null) {
                blankOut(work, symRange.first, symRange.last + 1)
            }
            blankOut(work, act.range.first, act.range.last + 1)
            if (resolvedName != null) {
                stripNameIgnoringSpaces(work, normalizeOcrText(resolvedName))
            }
            stripAbbreviatedNameTokens(work, resolvedName)
        }
        stripTrailingStockNameTokens(work)

        // 8. 萃取股數與成交價（含欄位順序、乘積核對、小數點、lastPrice 與 30,000 合理上限）
        val cleanedRow = work.toString()
        val stockEntry = catalogBySymbol[symbol]
        val isCreditTrade = tradeType in CREDIT_TRADE_TYPES
        val extraction = extractRowSharesAndPrice(
            rowText = cleanedRow,
            headerInfo = headerInfo,
            stockEntry = stockEntry,
            tradeDate = finalDate,
            referenceToday = referenceToday,
            netAmountHint = if (isCreditTrade) null else netAmountHint,
        ) ?: return null

        val shares = extraction.shares
        val price = extraction.price
        if (shares.signum() <= 0 || price.signum() <= 0) return null
        if (price > StockLookupEntry.MAX_PLAUSIBLE_PRICE) return null

        warnings += extraction.warnings
        if (extraction.forceUnselected) forceUnselected = true

        return RowParseResult(
            item = RuleDraftItem(
                mapped = MappedLedgerDraftItem(
                    draft = LedgerDraft.TradeDraft(
                        stockSymbol = symbol,
                        stockName = resolvedName,
                        tradeType = tradeType,
                        shares = shares,
                        price = price,
                        date = finalDate,
                    ),
                    needsLotCheck = tradeType == TradeType.SELL_CASH,
                ),
                warnings = warnings.distinct(),
                forceUnselected = forceUnselected,
                fromLotsColumn = headerInfo?.isLotsColumn == true,
            ),
        )
    }

    private data class SharesAndPrice(
        val shares: BigDecimal,
        val price: BigDecimal,
        val warnings: List<String> = emptyList(),
        val forceUnselected: Boolean = false,
    )

    private fun extractRowSharesAndPrice(
        rowText: String,
        headerInfo: TableHeaderInfo?,
        stockEntry: StockLookupEntry?,
        tradeDate: LocalDate?,
        referenceToday: LocalDate,
        netAmountHint: BigDecimal?,
    ): SharesAndPrice? {
        val warnings = mutableListOf<String>()
        var forceUnselected = false
        var remaining = rowText

        // 先偵測明確單位的股數／張數與有標籤的成交價
        var explicitShares: BigDecimal? = null
        var hasExplicitUnit = false
        EXPLICIT_UNIT_SHARES_REGEX.find(remaining)?.let { m ->
            val isLots = m.value.contains('張')
            explicitShares = parseSharesOrLots(m.groupValues[1], isLots)
            if (explicitShares != null) {
                hasExplicitUnit = true
                remaining = remaining.removeRange(m.range)
            }
        }

        var explicitPrice: BigDecimal? = null
        (LABELED_PRICE_REGEX.find(remaining) ?: EXPLICIT_AT_OR_UNIT_PRICE_REGEX.find(remaining))?.let { m ->
            val p = parseDecimal(m.groupValues[1])
            if (p != null && p.signum() > 0 && p <= StockLookupEntry.MAX_PLAUSIBLE_PRICE) {
                explicitPrice = p
                remaining = remaining.removeRange(m.range)
            }
        }

        val nums = parseStrictNumbers(remaining).filter { it.value.signum() > 0 }

        // 情況 A: 股數和成交價都有明確單位／標籤
        if (explicitShares != null && explicitPrice != null) {
            return SharesAndPrice(explicitShares, explicitPrice, warnings, forceUnselected)
        }

        // 情況 B: 只有明確股數，需從剩餘數字找成交價
        if (explicitShares != null) {
            val price = choosePriceGivenShares(
                shares = explicitShares,
                candidates = nums,
                stockEntry = stockEntry,
                tradeDate = tradeDate,
                referenceToday = referenceToday,
                netAmountHint = netAmountHint,
            ) ?: return null
            if (price > StockLookupEntry.MAX_PLAUSIBLE_PRICE) return null
            return SharesAndPrice(explicitShares, price, warnings, forceUnselected)
        }

        // 情況 C: 只有明確成交價，需從剩餘數字找股數
        if (explicitPrice != null) {
            val sharesNum = chooseSharesGivenPrice(
                price = explicitPrice,
                candidates = nums,
                isLotsColumn = headerInfo?.isLotsColumn == true,
                netAmountHint = netAmountHint,
            ) ?: return null
            val shares = if (headerInfo?.isLotsColumn == true) sharesNum.value.multiply(SHARES_PER_LOT) else sharesNum.value
            val confirmedByHeader = headerInfo?.hasExplicitQuantityColumn == true
            if (!confirmedByHeader && shares < SHARES_PER_LOT) {
                warnings += "股數 ${shares.stripTrailingZeros().toPlainString()} 未標註單位（股或張），請人工確認"
                forceUnselected = true
            }
            return SharesAndPrice(shares, explicitPrice, warnings, forceUnselected)
        }

        if (nums.size < 2) return null

        // 情況 D: 「委託價 委託量 成交價 成交量」4 欄格式，取後兩欄
        if (headerInfo?.hasOrderAndFillColumns == true && nums.size >= 4) {
            val fillPrice = nums[nums.size - 2].value
            val fillSharesRaw = nums[nums.size - 1].value
            val fillShares = if (headerInfo.isLotsColumn) fillSharesRaw.multiply(SHARES_PER_LOT) else fillSharesRaw
            if (fillPrice <= StockLookupEntry.MAX_PLAUSIBLE_PRICE) {
                return SharesAndPrice(fillShares, fillPrice, warnings, forceUnselected)
            }
        }

        val isLots = headerInfo?.isLotsColumn == true
        val lotFactor = if (isLots) SHARES_PER_LOT else BigDecimal.ONE

        // 情況 E: 有 >= 3 個數字或有淨收付金額，優先用「股數 × 價格 ≈ 金額」消歧
        val productMatch = findBestProductPair(
            nums = nums,
            lotFactor = lotFactor,
            headerInfo = headerInfo,
            stockEntry = stockEntry,
            tradeDate = tradeDate,
            referenceToday = referenceToday,
            netAmountHint = netAmountHint,
        )
        if (productMatch != null) {
            return productMatch
        }

        // 情況 F: 只有兩個數字，依表頭、小數點、lastPrice 判斷
        if (nums.size == 2) {
            val a = nums[0]
            val b = nums[1]
            // 僅有「股數 價金」而無成交價欄
            if (headerInfo?.hasAmountColumn == true && !headerInfo.hasPriceColumn && a.value.signum() > 0) {
                val qty = a.value.multiply(lotFactor)
                val derivedPrice = b.value.divide(qty, 4, RoundingMode.HALF_UP).stripTrailingZeros()
                if (derivedPrice.signum() > 0 && derivedPrice <= StockLookupEntry.MAX_PLAUSIBLE_PRICE) {
                    warnings += "成交價（${derivedPrice.toPlainString()}）由成交金額推算，請確認"
                    return SharesAndPrice(qty, derivedPrice, warnings, forceUnselected = true)
                }
                return null
            }

            val (sharesNum, priceNum, confidentOrder) = disambiguateTwoNumbers(
                first = a,
                second = b,
                headerInfo = headerInfo,
                stockEntry = stockEntry,
                tradeDate = tradeDate,
                referenceToday = referenceToday,
                lotFactor = lotFactor,
            ) ?: return null

            val shares = sharesNum.value.multiply(lotFactor).stripTrailingZeros()
            val price = priceNum.value.stripTrailingZeros()
            if (price > StockLookupEntry.MAX_PLAUSIBLE_PRICE) return null

            val hasQuantityHeader = headerInfo?.hasExplicitQuantityColumn == true
            if (!hasExplicitUnit && !hasQuantityHeader && shares < SHARES_PER_LOT) {
                warnings += "股數 ${shares.toPlainString()} 未標註單位（股或張），請人工確認"
                forceUnselected = true
            }
            if (!confidentOrder) {
                warnings += "股數與成交價順序不明確，請人工確認"
                forceUnselected = true
            }
            return SharesAndPrice(shares, price, warnings, forceUnselected)
        }

        // 情況 G: 多於 2 個數字但乘積對不上（例如含手續費、成交金額等），仍嘗試合理配對
        val first = nums[0]
        val second = nums[1]
        val (sharesNum, priceNum, _) = disambiguateTwoNumbers(
            first = first,
            second = second,
            headerInfo = headerInfo,
            stockEntry = stockEntry,
            tradeDate = tradeDate,
            referenceToday = referenceToday,
            lotFactor = lotFactor,
        ) ?: return null

        val shares = sharesNum.value.multiply(lotFactor).stripTrailingZeros()
        val price = priceNum.value.stripTrailingZeros()
        if (price > StockLookupEntry.MAX_PLAUSIBLE_PRICE) return null
        if (!hasExplicitUnit && headerInfo?.hasExplicitQuantityColumn != true && shares < SHARES_PER_LOT) {
            warnings += "股數 ${shares.toPlainString()} 未標註單位（股或張），請人工確認"
            forceUnselected = true
        }
        return SharesAndPrice(shares, price, warnings, forceUnselected)
    }

    private fun choosePriceGivenShares(
        shares: BigDecimal,
        candidates: List<ParsedNumber>,
        stockEntry: StockLookupEntry?,
        tradeDate: LocalDate?,
        referenceToday: LocalDate,
        netAmountHint: BigDecimal?,
    ): BigDecimal? {
        val plausible = candidates.filter { it.value <= StockLookupEntry.MAX_PLAUSIBLE_PRICE }
        if (plausible.isEmpty()) return null
        // 優先找能與其他數字或淨收付吻合的價格
        for (p in plausible) {
            val implied = shares.multiply(p.value)
            val matchesSibling = candidates.any { other ->
                other !== p && isCloseRatio(implied, other.value, MAX_GROSS_DIFF_RATIO)
            }
            val matchesNet = netAmountHint != null && isCloseRatio(implied, netAmountHint.abs(), MAX_NET_DIFF_RATIO)
            if (matchesSibling || matchesNet) return p.value
        }
        if (stockEntry?.lastPrice != null) {
            plausible.firstOrNull { !stockEntry.isPriceFarFromLast(it.value, tradeDate, referenceToday) }?.let {
                return it.value
            }
        }
        return (plausible.firstOrNull { it.hasDecimalPoint } ?: plausible.firstOrNull { it.value.compareTo(shares) != 0 } ?: plausible.first()).value
    }

    private fun chooseSharesGivenPrice(
        price: BigDecimal,
        candidates: List<ParsedNumber>,
        isLotsColumn: Boolean,
        netAmountHint: BigDecimal?,
    ): ParsedNumber? {
        val integers = candidates.filter { !it.hasDecimalPoint && it.value.stripTrailingZeros().scale() <= 0 }
        val pool = if (integers.isNotEmpty()) integers else candidates
        if (pool.isEmpty()) return null
        val factor = if (isLotsColumn) SHARES_PER_LOT else BigDecimal.ONE
        for (s in pool) {
            val implied = s.value.multiply(factor).multiply(price)
            val matchesSibling = candidates.any { other ->
                other !== s && isCloseRatio(implied, other.value, MAX_GROSS_DIFF_RATIO)
            }
            val matchesNet = netAmountHint != null && isCloseRatio(implied, netAmountHint.abs(), MAX_NET_DIFF_RATIO)
            if (matchesSibling || matchesNet) return s
        }
        return pool.firstOrNull { it.value.compareTo(price) != 0 } ?: pool.first()
    }

    private data class CandidatePair(val sharesIdx: Int, val priceIdx: Int, val tol: BigDecimal)

    private fun findBestProductPair(
        nums: List<ParsedNumber>,
        lotFactor: BigDecimal,
        headerInfo: TableHeaderInfo?,
        stockEntry: StockLookupEntry?,
        tradeDate: LocalDate?,
        referenceToday: LocalDate,
        netAmountHint: BigDecimal?,
    ): SharesAndPrice? {
        val matches = mutableListOf<CandidatePair>()
        for (i in nums.indices) {
            val s = nums[i]
            if (s.hasDecimalPoint || s.value.stripTrailingZeros().scale() > 0) continue
            val shares = s.value.multiply(lotFactor)
            for (j in nums.indices) {
                if (i == j) continue
                val p = nums[j]
                if (p.value > StockLookupEntry.MAX_PLAUSIBLE_PRICE) continue
                val implied = shares.multiply(p.value)

                var hitTol: BigDecimal? = null
                for (k in nums.indices) {
                    if (k == i || k == j) continue
                    val amt = nums[k].value
                    if (amt.signum() <= 0) continue
                    val diffRatio = implied.subtract(amt).abs().divide(amt, 6, RoundingMode.HALF_UP)
                    if (diffRatio <= MAX_GROSS_DIFF_RATIO) {
                        hitTol = if (hitTol == null || diffRatio < hitTol) diffRatio else hitTol
                    }
                }
                if (hitTol == null && netAmountHint != null && netAmountHint.signum() != 0) {
                    val absNet = netAmountHint.abs()
                    val diffRatio = implied.subtract(absNet).abs().divide(absNet, 6, RoundingMode.HALF_UP)
                    if (diffRatio <= MAX_NET_DIFF_RATIO) {
                        hitTol = diffRatio
                    }
                }
                if (hitTol != null) {
                    matches += CandidatePair(i, j, hitTol)
                }
            }
        }
        if (matches.isEmpty()) return null

        val minTol = matches.minOf { it.tol }
        // 若兩者誤差都很小（對稱互換 (a, b) vs (b, a)），一起進入消歧
        val best = matches.filter { it.tol.subtract(minTol).abs() <= BigDecimal("0.005") }
        val chosen = if (best.size == 1) {
            best.single()
        } else {
            best.sortedWith(
                compareByDescending<CandidatePair> { nums[it.priceIdx].hasDecimalPoint }
                    .thenByDescending { pair ->
                        when (headerInfo?.priceBeforeShares) {
                            true -> pair.priceIdx < pair.sharesIdx
                            false -> pair.sharesIdx < pair.priceIdx
                            null -> false
                        }
                    }
                    .thenByDescending { pair ->
                        stockEntry?.lastPrice != null &&
                            !stockEntry.isPriceFarFromLast(nums[pair.priceIdx].value, tradeDate, referenceToday)
                    }
                    .thenByDescending { pair ->
                        nums[pair.sharesIdx].value.remainder(SHARES_PER_LOT).signum() == 0
                    }
                    .thenBy { pair -> pair.sharesIdx },
            ).first()
        }

        val shares = nums[chosen.sharesIdx].value.multiply(lotFactor).stripTrailingZeros()
        val price = nums[chosen.priceIdx].value.stripTrailingZeros()
        val warnings = mutableListOf<String>()
        var forceUnselected = false
        if (headerInfo?.hasExplicitQuantityColumn != true && shares < SHARES_PER_LOT && chosen.tol > MAX_GROSS_DIFF_RATIO) {
            warnings += "股數 ${shares.toPlainString()} 未標註單位（股或張），請人工確認"
            forceUnselected = true
        }
        return SharesAndPrice(shares, price, warnings, forceUnselected)
    }

    private data class DisambiguatedPair(
        val shares: ParsedNumber,
        val price: ParsedNumber,
        val confident: Boolean,
    )

    private fun disambiguateTwoNumbers(
        first: ParsedNumber,
        second: ParsedNumber,
        headerInfo: TableHeaderInfo?,
        stockEntry: StockLookupEntry?,
        tradeDate: LocalDate?,
        referenceToday: LocalDate,
        lotFactor: BigDecimal,
    ): DisambiguatedPair? {
        val firstPlausiblePrice = first.value <= StockLookupEntry.MAX_PLAUSIBLE_PRICE
        val secondPlausiblePrice = second.value <= StockLookupEntry.MAX_PLAUSIBLE_PRICE
        if (!firstPlausiblePrice && !secondPlausiblePrice) return null

        // 若其中一方超過合理股價上限（例如 409,000），可能是「股數 金額」缺單價，不可對調當成股數與價格
        if (!firstPlausiblePrice || !secondPlausiblePrice) {
            return null
        }

        // 小數點幾乎一定是價格（台股成交股數皆為整數）
        if (first.hasDecimalPoint != second.hasDecimalPoint) {
            return if (first.hasDecimalPoint) {
                DisambiguatedPair(second, first, confident = true)
            } else {
                DisambiguatedPair(first, second, confident = true)
            }
        }

        // 表頭欄位順序
        when (headerInfo?.priceBeforeShares) {
            true -> return DisambiguatedPair(second, first, confident = true)
            false -> return DisambiguatedPair(first, second, confident = true)
            null -> Unit
        }

        // 依 lastPrice 消歧
        if (stockEntry?.lastPrice != null) {
            val firstClose = !stockEntry.isPriceFarFromLast(first.value, tradeDate, referenceToday)
            val secondClose = !stockEntry.isPriceFarFromLast(second.value, tradeDate, referenceToday)
            if (firstClose && !secondClose) return DisambiguatedPair(second, first, confident = true)
            if (!firstClose && secondClose) return DisambiguatedPair(first, second, confident = true)
        }

        // 若第一欄是「金額」量級但沒有乘積確認（例如 2,000 409,000 已在上面被擋），維持 (shares, price)
        val confident = !(lotFactor.compareTo(BigDecimal.ONE) == 0 && first.value.compareTo(second.value) != 0 &&
            second.value.remainder(SHARES_PER_LOT).signum() == 0 && first.value.remainder(SHARES_PER_LOT).signum() != 0)
        return DisambiguatedPair(first, second, confident = confident)
    }

    private fun isCloseRatio(a: BigDecimal, b: BigDecimal, maxDiffRatio: BigDecimal): Boolean {
        if (b.signum() <= 0) return false
        return a.subtract(b).abs().divide(b, 6, RoundingMode.HALF_UP) <= maxDiffRatio
    }

    private fun parseTableHeader(line: String): TableHeaderInfo? {
        if (ANY_DATE_REGEX.containsMatchIn(line) || line.any(Char::isDigit)) {
            // 表頭列通常不會有數字（只有欄位名稱）
            val withoutHeaderWords = line.replace("成交價", "").replace("單價", "")
            if (withoutHeaderWords.any(Char::isDigit)) return null
        }
        val sharesIdx = indexOfAny(line, listOf("成交股數", "股數", "數量"))
        val qtyAnyIdx = indexOfAny(line, listOf("成交股數", "股數", "數量", "成交量"))
        val lotsIdx = indexOfAny(line, listOf("張數"))
        val priceIdx = indexOfAny(line, listOf("成交單價", "成交價格", "成交價", "單價", "價格", "均價"))
        val amountIdx = indexOfAny(line, listOf("成交價金", "成交金額", "價金", "淨收付"))
        val hasOrderAndFill = line.contains("委託價") && line.contains("委託量") && line.contains("成交價") && line.contains("成交量")
        val headerHits = listOf(
            line.contains("日期"),
            line.contains("商品") || line.contains("股名") || line.contains("標的"),
            line.contains("買賣") || line.contains("類別"),
            qtyAnyIdx >= 0,
            lotsIdx >= 0,
            priceIdx >= 0,
            amountIdx >= 0,
            line.contains("手續費"),
            line.contains("交易稅") || line.contains("證交稅"),
        ).count { it }
        if (headerHits < 2) return null

        val qtyIdx = if (lotsIdx >= 0) lotsIdx else qtyAnyIdx
        val priceBeforeShares = if (priceIdx >= 0 && qtyIdx >= 0) {
            priceIdx < qtyIdx
        } else {
            null
        }
        val finalPriceBeforeShares = if (hasOrderAndFill) {
            line.indexOf("成交價") < line.indexOf("成交量")
        } else {
            priceBeforeShares
        }

        return TableHeaderInfo(
            isLotsColumn = lotsIdx >= 0 && sharesIdx < 0,
            hasSharesColumn = sharesIdx >= 0,
            hasPriceColumn = priceIdx >= 0,
            hasAmountColumn = amountIdx >= 0,
            priceBeforeShares = finalPriceBeforeShares,
            hasOrderAndFillColumns = hasOrderAndFill,
        )
    }

    private fun indexOfAny(text: String, keywords: List<String>): Int =
        keywords.map { text.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: -1

    private data class TradeCardSection(
        val lines: List<String>,
        val inheritedYear: Int?,
    )

    private fun splitIntoTradeCardSections(
        lines: List<String>,
        defaultYear: Int?,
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

        fun hasCardIdentityOrField(sectionLines: List<String>): Boolean =
            hasCardField(sectionLines) || sectionLines.any { findTradeAction(it) != null }

        fun isBareNameFragment(line: String): Boolean =
            !lineHasAnyDate(line) &&
                findTradeAction(line) == null &&
                !isCardFieldLine(line) &&
                !isNoiseSummaryLine(line) &&
                !isUiChromeLine(line) &&
                !isBrokerLine(line) &&
                parseYearHeader(line) == null &&
                line.none { it == '|' || it == ':' || it == '：' } &&
                line.length in 2..10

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
            if (parseTableHeader(line) != null) continue
            if (DATE_RANGE_HEADER_REGEX.containsMatchIn(line)) continue

            if (CARD_STOCK_HEADER_REGEX.matches(line) && hasCardField(currentLines)) {
                flushSection()
                sectionYear = currentYear ?: defaultYear
                currentLines.add(line)
                continue
            }

            // S1 / I1: 遇到新日期列且目前段已有日期與欄位／買賣別時分段，並帶走上一段尾端的股名碎片或股票＋動作標題
            val lineHasDate = lineHasAnyDate(line)
            val currentHasDate = currentLines.any { lineHasAnyDate(it) }
            val isNewCardDateLine = CARD_DATE_LINE_REGEX.containsMatchIn(line)
            if (lineHasDate &&
                currentHasDate &&
                hasCardIdentityOrField(currentLines) &&
                (!isNewCardDateLine || hasCardField(currentLines))
            ) {
                val carriedFragment = if (isNewCardDateLine) {
                    currentLines.lastOrNull()?.takeIf { !isCardFieldLine(it) && !lineHasAnyDate(it) }
                } else {
                    currentLines.lastOrNull()?.takeIf { isBareNameFragment(it) }
                }
                if (carriedFragment != null) {
                    currentLines.removeAt(currentLines.lastIndex)
                }
                flushSection()
                sectionYear = currentYear ?: defaultYear
                if (carriedFragment != null) currentLines.add(carriedFragment)
                currentLines.add(line)
                continue
            }

            if (LABELED_SHARES_REGEX.containsMatchIn(line) &&
                currentLines.any { LABELED_SHARES_REGEX.containsMatchIn(it) }
            ) {
                val carryHeader = mutableListOf<String>()
                var idx = currentLines.lastIndex
                val totalDatesInCurrent = currentLines.count { lineHasAnyDate(it) }
                while (idx >= 0 && carryHeader.size < 2) {
                    val tail = currentLines[idx]
                    val isTailDateLine = CARD_DATE_LINE_REGEX.containsMatchIn(tail)
                    val isTailField = (isCardFieldLine(tail) && !(isTailDateLine && totalDatesInCurrent > 1)) || isNoiseSummaryLine(tail)
                    val isOnlyDateLine = totalDatesInCurrent == 1 && lineHasAnyDate(tail)
                    if (isTailField || isOnlyDateLine) break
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

    private fun isCardFieldLine(line: String): Boolean =
        LABELED_SHARES_REGEX.containsMatchIn(line) ||
            LABELED_PRICE_REGEX.containsMatchIn(line) ||
            LABELED_GROSS_AMOUNT_REGEX.containsMatchIn(line) ||
            CARD_CATEGORY_REGEX.containsMatchIn(line) ||
            LABELED_NET_AMOUNT_REGEX.containsMatchIn(line) ||
            CARD_DATE_LINE_REGEX.containsMatchIn(line)

    private fun lineHasAnyDate(line: String): Boolean =
        !isPageFractionLine(line) && (ANY_DATE_REGEX.containsMatchIn(line) || SHORT_MONTH_DAY_REGEX.containsMatchIn(line))

    private fun isPageFractionLine(line: String): Boolean =
        PAGE_FRACTION_LINE_REGEX.containsMatchIn(line)

    private fun isBrokerLine(line: String): Boolean =
        BROKER_TOKEN_REGEX.replace(line, "").trim().isEmpty()

    private fun parseSingleTradeCard(
        lines: List<String>,
        headerDate: LocalDate?,
        referenceToday: LocalDate,
        catalogBySymbol: Map<String, StockLookupEntry>,
        catalog: List<StockLookupEntry>,
        inheritedYear: Int? = null,
    ): RuleDraftItem? {
        val signedNetAmount = lines.firstNotNullOfOrNull { line ->
            if (SUMMARY_TOTAL_KEYWORDS.any { line.contains(it) }) return@firstNotNullOfOrNull null
            LABELED_NET_AMOUNT_REGEX.find(line)?.let { m -> parseSignedDecimal(m.groupValues[1]) }
        }
        val candidateLines = filterChromeAndNoiseLines(lines)
        val joined = candidateLines.joinToString("\n")
        val stockRes = resolveStockInLines(candidateLines, catalogBySymbol, catalog) ?: return null
        val symbol = stockRes.symbol
        val warnings = mutableListOf<String>()
        var forceUnselected = false

        val tradeTypeResult = findTradeTypeInCard(candidateLines, joined)
        var tradeType = tradeTypeResult.tradeType
        if (tradeTypeResult.hasConflict) {
            warnings += "區塊內出現多種買賣別或交易類別，請人工確認"
            forceUnselected = true
        }

        val distinctDates = linkedSetOf<LocalDate>()
        val distinctPrices = linkedSetOf<BigDecimal>()
        val distinctShares = linkedSetOf<BigDecimal>()
        var cardDate: LocalDate? = null
        var shares: BigDecimal? = null
        var price: BigDecimal? = null
        var grossAmount: BigDecimal? = null

        for (line in candidateLines) {
            CARD_DATE_LINE_REGEX.find(line)?.let { m ->
                parseFlexibleDate(m.groupValues[1])?.let {
                    distinctDates += it
                    if (cardDate == null) cardDate = it
                }
            }
            if (CARD_DATE_LINE_REGEX.find(line) == null) {
                ANY_DATE_REGEX.find(line)?.let { m ->
                    parseFlexibleDate(m.value)?.let {
                        distinctDates += it
                        if (cardDate == null) cardDate = it
                    }
                }
            }
            LABELED_SHARES_REGEX.find(line)?.let { m ->
                val raw = m.groupValues[1]
                val isLots = line.substring(m.range.first).contains('張')
                parseSharesOrLots(raw, isLots)?.let {
                    distinctShares += it
                    shares = it
                }
            }
            LABELED_PRICE_REGEX.find(line)?.let { m ->
                parseDecimal(m.groupValues[1])?.let {
                    distinctPrices += it
                    price = it
                }
            }
            LABELED_GROSS_AMOUNT_REGEX.find(line)?.let { m ->
                grossAmount = parseDecimal(m.groupValues[1]) ?: grossAmount
            }
        }

        if (cardDate == null) {
            for (line in candidateLines) {
                if (isPageFractionLine(line)) continue
                val m = SHORT_MONTH_DAY_REGEX.find(line) ?: continue
                val month = m.groupValues[1].toIntOrNull() ?: continue
                val day = m.groupValues[2].toIntOrNull() ?: continue
                val resolved = resolveShortMonthDay(
                    month = month,
                    day = day,
                    explicitYear = inheritedYear,
                    anchorDate = headerDate,
                    referenceToday = referenceToday,
                )
                if (resolved != null) {
                    cardDate = resolved.first
                    distinctDates += resolved.first
                    resolved.second?.let {
                        warnings += it
                        forceUnselected = true
                    }
                    break
                }
            }
        }

        // S1: 檢查同一段內是否有混筆衝突
        if (distinctDates.size > 1) {
            warnings += "區塊內出現多個不同日期，請人工確認"
            forceUnselected = true
        }
        if (distinctPrices.size > 1) {
            warnings += "區塊內出現多個不同價格，請人工確認"
            forceUnselected = true
        }
        if (distinctShares.size > 1) {
            warnings += "區塊內出現多個不同股數，請人工確認"
            forceUnselected = true
        }
        val distinctSymbols = findDistinctCatalogSymbols(candidateLines, catalogBySymbol)
        if (distinctSymbols.size > 1) {
            warnings += "區塊內出現多檔股票代號，請人工確認"
            forceUnselected = true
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
            !MARGIN_SHORT_WORD_REGEX.containsMatchIn(joined) &&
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
        if (validPrice > StockLookupEntry.MAX_PLAUSIBLE_PRICE) return null

        // S2: 檢查股數 × 成交價是否與成交金額吻合（不與融資券淨收付比較）
        if (grossAmount != null && grossAmount.signum() > 0) {
            val implied = validShares.multiply(validPrice)
            if (!isCloseRatio(implied, grossAmount, MAX_GROSS_DIFF_RATIO)) {
                warnings += "股數 × 成交價與成交金額不符，請人工確認"
                forceUnselected = true
            }
        }

        return RuleDraftItem(
            mapped = MappedLedgerDraftItem(
                draft = LedgerDraft.TradeDraft(
                    stockSymbol = symbol,
                    stockName = catalogBySymbol[symbol]?.name,
                    tradeType = resolvedTradeType,
                    shares = validShares,
                    price = validPrice,
                    date = cardDate ?: headerDate,
                ),
                needsLotCheck = resolvedTradeType == TradeType.SELL_CASH,
            ),
            warnings = warnings.distinct(),
            forceUnselected = forceUnselected,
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

    private fun extractAllFullDates(line: String): List<LocalDate> =
        ANY_DATE_REGEX.findAll(line).mapNotNull { parseFlexibleDate(it.value) }.toList()

    private fun pickAnchorDate(dates: List<LocalDate>, referenceToday: LocalDate): LocalDate {
        val notAfterToday = dates.filter { !it.isAfter(referenceToday) }
        return (if (notAfterToday.isNotEmpty()) notAfterToday else dates).maxOrNull()!!
    }

    private fun findHeaderDate(lines: List<String>, referenceToday: LocalDate): LocalDate? {
        for (line in lines) {
            if (SUMMARY_TOTAL_KEYWORDS.any { line.contains(it) }) continue
            CARD_DATE_LINE_REGEX.find(line)?.let { m ->
                parseFlexibleDate(m.groupValues[1])?.let { return it }
            }
            if (isNoiseSummaryLine(line)) continue
            if (DATE_RANGE_HEADER_REGEX.containsMatchIn(line)) {
                val dates = extractAllFullDates(line)
                if (dates.isNotEmpty()) return pickAnchorDate(dates, referenceToday)
            }
            val dates = extractAllFullDates(line)
            if (dates.isNotEmpty()) return pickAnchorDate(dates, referenceToday)
        }
        return null
    }

    private fun parseYearHeader(line: String): Int? {
        val m = YEAR_HEADER_LINE_REGEX.matchEntire(line) ?: return null
        val rawYear = m.groupValues[1].toIntOrNull() ?: return null
        val gregorianYear = if (rawYear in 1..250) rawYear + 1911 else rawYear
        return gregorianYear.takeIf { it in 1990..2100 }
    }

    private fun parseShortMonthDayParts(raw: String): Pair<Int, Int>? {
        val m = SHORT_MONTH_DAY_REGEX.matchEntire(raw.trim()) ?: return null
        val month = m.groupValues[1].toIntOrNull() ?: return null
        val day = m.groupValues[2].toIntOrNull() ?: return null
        return month to day
    }

    /**
     * R10 / S10: 沒寫年份的短日期，在不晚於今天的年份裡取最接近基準日的那一天；
     * 若再過不久就到（可能是未來幾天），加上提醒並取消預勾。
     */
    private fun resolveShortMonthDay(
        month: Int,
        day: Int,
        explicitYear: Int?,
        anchorDate: LocalDate?,
        referenceToday: LocalDate,
    ): Pair<LocalDate, String?>? {
        if (explicitYear != null) {
            val d = LedgerDateParser.dateOrNull(explicitYear, month, day) ?: return null
            return d to null
        }
        val anchor = anchorDate ?: referenceToday
        val candidateYears = linkedSetOf(anchor.year, anchor.year - 1, referenceToday.year, referenceToday.year - 1)
        val validNotAfterToday = candidateYears
            .mapNotNull { y -> LedgerDateParser.dateOrNull(y, month, day) }
            .filter { !it.isAfter(referenceToday) }
        val chosen = validNotAfterToday.minByOrNull { abs(ChronoUnit.DAYS.between(it, anchor)) } ?: return null
        val warning = if (LedgerDateParser.upcomingMonthDay(chosen, referenceToday) != null) {
            "截圖未寫年份，暫以 $chosen 處理，請確認是否正確"
        } else {
            null
        }
        return chosen to warning
    }

    private fun blankPattern(sb: StringBuilder, regex: Regex) {
        regex.findAll(sb.toString()).toList().forEach { m ->
            blankOut(sb, m.range.first, m.range.last + 1)
        }
    }

    private fun isPotentiallyUnrecognizedLine(
        line: String,
        catalogBySymbol: Map<String, StockLookupEntry>,
        catalog: List<StockLookupEntry>,
    ): Boolean {
        if (line.isBlank() || isNonTradeLine(line) || parseYearHeader(line) != null || parseTableHeader(line) != null) {
            return false
        }
        if (isBrokerLine(line)) return false
        if (TITLE_ONLY_LINE_REGEX.matches(line)) return false
        if (isPageFractionLine(line)) return false
        val withoutDates = ANY_DATE_REGEX.replace(line, " ")
        if (withoutDates.none(Char::isDigit)) return false
        val hasTradeHint = findTradeAction(line) != null || line.contains("買") || line.contains("賣") || line.contains("口口")
        val hasStockHint = resolveStockInLines(listOf(line), catalogBySymbol, catalog) != null
        val numCount = parseStrictNumbers(withoutDates).size
        return hasTradeHint || (hasStockHint && numCount >= 1) || numCount >= 2
    }

    private fun summarizeUnrecognizedSection(
        lines: List<String>,
        catalogBySymbol: Map<String, StockLookupEntry>,
        catalog: List<StockLookupEntry>,
    ): List<String> {
        val meaningful = lines.filter {
            !isNonTradeLine(it) &&
                parseYearHeader(it) == null &&
                parseTableHeader(it) == null &&
                !isBrokerLine(it) &&
                !TITLE_ONLY_LINE_REGEX.matches(it) &&
                !isPageFractionLine(it)
        }
        if (meaningful.isEmpty()) return emptyList()
        val hasSubstantiveContent = meaningful.any { isPotentiallyUnrecognizedLine(it, catalogBySymbol, catalog) }
        if (!hasSubstantiveContent) return emptyList()
        return listOf(meaningful.joinToString(" / ").take(120))
    }

    private fun isNoiseSummaryLine(line: String): Boolean =
        NOISE_LINE_KEYWORDS.any { line.contains(it) } ||
            line.all { it == '-' || it == '=' || it == ' ' }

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
        for ((regex, type) in ROW_TRADE_ACTION_REGEXES) {
            val match = regex.find(text)
            if (match != null) {
                return ActionMatch(match.range, type)
            }
        }
        return null
    }

    private data class CardTradeTypeResult(
        val tradeType: TradeType?,
        val hasConflict: Boolean = false,
    )

    private fun findTradeTypeInCard(lines: List<String>, fullText: String): CardTradeTypeResult {
        val categoryValues = lines.mapNotNull { line ->
            CARD_CATEGORY_REGEX.find(line)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        }
        val categoryTypes = categoryValues.mapNotNull { findTradeAction(it)?.tradeType }.toSet()
        if (categoryTypes.size > 1) {
            return CardTradeTypeResult(categoryTypes.first(), hasConflict = true)
        }
        if (categoryTypes.size == 1) {
            return CardTradeTypeResult(categoryTypes.single(), hasConflict = false)
        }

        // 先清除「融資金額 0」「融資利息 0」「買賣別」等欄位標籤，避免誤判融資或買賣方向
        val sanitizedFull = sanitizeForTradeType(fullText)
        val actionMatches = ROW_TRADE_ACTION_REGEXES.mapNotNull { (regex, type) ->
            regex.find(sanitizedFull)?.let { type }
        }.toSet()
        if (actionMatches.size > 1) {
            // 若「現股當沖」與「現沖」或子集同時命中，取具體類型
            val filtered = if (actionMatches.any { it == TradeType.DAY_TRADE_BUY_FIRST || it == TradeType.DAY_TRADE_SELL_FIRST }) {
                actionMatches.filter { it == TradeType.DAY_TRADE_BUY_FIRST || it == TradeType.DAY_TRADE_SELL_FIRST }.toSet()
            } else {
                actionMatches
            }
            if (filtered.size > 1) {
                return CardTradeTypeResult(filtered.first(), hasConflict = true)
            }
        }
        if (actionMatches.size == 1) {
            return CardTradeTypeResult(actionMatches.single(), hasConflict = false)
        }

        // R12 / I6: 交易別（現股/融資/融券/當沖）與買賣別分開寫時，先各自偵測再組合
        val hasSpot = SPOT_WORD_REGEX.containsMatchIn(sanitizedFull)
        val hasMargin = MARGIN_WORD_REGEX.containsMatchIn(sanitizedFull)
        val hasShort = SHORT_WORD_REGEX.containsMatchIn(sanitizedFull)
        val hasDayTrade = DAY_TRADE_WORD_REGEX.containsMatchIn(sanitizedFull)
        val categoryCount = listOf(hasSpot, hasMargin, hasShort, hasDayTrade).count { it }

        val categoryDirText = categoryValues.joinToString(" ")
        val dirHasSide = categoryDirText.contains("買進") || categoryDirText.contains("買入") ||
            categoryDirText.contains("回補") || categoryDirText.contains("賣出") || categoryDirText.contains("放空")
        val dirText = if (dirHasSide) categoryDirText else sanitizedFull
        val hasBuy = dirText.contains("買進") || dirText.contains("買入") || dirText.contains("回補")
        val hasSell = dirText.contains("賣出") || dirText.contains("放空")
        val hasConflict = categoryCount > 1 || (hasBuy && hasSell)

        val resolved = when {
            hasSpot && !hasMargin && !hasShort && !hasDayTrade && hasBuy -> TradeType.BUY_CASH
            hasSpot && !hasMargin && !hasShort && !hasDayTrade && hasSell -> TradeType.SELL_CASH
            hasMargin && hasBuy -> TradeType.BUY_MARGIN
            hasMargin && hasSell -> TradeType.SELL_MARGIN
            hasShort && hasSell -> TradeType.SELL_SHORT
            hasShort && hasBuy -> TradeType.BUY_SHORT
            hasDayTrade && hasBuy -> TradeType.DAY_TRADE_BUY_FIRST
            hasDayTrade && hasSell -> TradeType.DAY_TRADE_SELL_FIRST
            hasBuy -> TradeType.BUY_CASH
            hasSell -> TradeType.SELL_CASH
            else -> null
        }
        return CardTradeTypeResult(resolved, hasConflict = hasConflict)
    }

    private fun sanitizeForTradeType(text: String): String {
        var working = text
        working = BROKER_TOKEN_REGEX.replace(working, " ")
        working = CREDIT_FIELD_LABEL_REGEX.replace(working, " ")
        working = BUY_SELL_LABEL_WORD_REGEX.replace(working, " ")
        working = CAN_DAY_TRADE_FLAG_REGEX.replace(working, " ")
        return working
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

    /**
     * 共用 5 層股票辨識（R7、R8、S4、S5）：
     * 1. 代號與它的股名出現在同一行或相鄰行
     * 2. 00 開頭或帶英文字母、且存在於清單的代號
     * 3. 單行股名（精確／模糊／唯一截斷前綴）
     * 4. 跨行合併股名（至少 4 字且兩行都不含欄位標籤，避免「長榮／成交股數」誤撞「榮成」）
     * 5. 存在於清單的一般 4 碼代號
     */
    private fun resolveStockInLines(
        lines: List<String>,
        catalogBySymbol: Map<String, StockLookupEntry>,
        catalog: List<StockLookupEntry>,
    ): StockResolution? {
        if (lines.isEmpty() || catalog.isEmpty()) return null

        val sanitizedForCode = lines.map { sanitizeLineForCodeSearch(it) }
        val sanitizedForName = lines.map { sanitizeLineForNameSearch(it) }

        // 第 1 層：代號 + 對應股名在同一行或相鄰行
        for (i in lines.indices) {
            val codeMatches = STOCK_CODE_REGEX.findAll(sanitizedForCode[i]).toList()
            for (cm in codeMatches) {
                val sym = cm.value.uppercase()
                val entry = catalogBySymbol[sym] ?: continue
                val targetName = normalizeNameForMatch(entry.name)
                if (targetName.length < 2) continue
                val sameLineNorm = normalizeNameForMatch(sanitizedForName[i])
                val nextLineNorm = if (i + 1 < lines.size && !lineHasFieldLabel(lines[i + 1])) {
                    normalizeNameForMatch(sanitizedForName[i + 1])
                } else {
                    ""
                }
                val combined = sameLineNorm + nextLineNorm
                if (nameMatchesEntry(sameLineNorm, targetName) ||
                    (nextLineNorm.isNotEmpty() && nameMatchesEntry(combined, targetName)) ||
                    (targetName.length >= 4 && combined.contains(targetName.take(3))) ||
                    (targetName.length >= 2 && sameLineNorm.contains(targetName.take(2)) && isNameMatchPrefix(sameLineNorm, targetName))
                ) {
                    return StockResolution(sym, cm.range, i)
                }
            }
        }

        // 第 2 層：00 開頭或帶英文字母的代號（需在清單內，避免 00123 等序號）
        for (i in sanitizedForCode.indices) {
            for (cm in STOCK_CODE_REGEX.findAll(sanitizedForCode[i])) {
                val sym = cm.value.uppercase()
                if ((sym.startsWith("00") || sym.any(Char::isLetter)) && catalogBySymbol.containsKey(sym)) {
                    return StockResolution(sym, cm.range, i)
                }
            }
        }

        // 第 3 層：單行股名（精確 > 唯一截斷前綴 > 模糊）
        val singleLineHit = matchBestNameInWindows(
            windows = sanitizedForName.mapIndexed { idx, s -> idx to s }.filter { it.second.isNotEmpty() },
            catalog = catalog,
            minExactLen = 2,
            allowTruncatedPrefix = true,
        )
        if (singleLineHit != null) {
            val codeRange = findCodeRangeOnLine(sanitizedForCode[singleLineHit.lineIndex], singleLineHit.symbol)
            return StockResolution(singleLineHit.symbol, codeRange, singleLineHit.lineIndex)
        }

        // 第 4 層：跨行合併股名（兩行皆不可含欄位標籤，且股名 >= 4 字）
        val crossLineWindows = buildList {
            for (i in 0 until lines.lastIndex) {
                if (lineHasFieldLabel(lines[i]) || lineHasFieldLabel(lines[i + 1])) continue
                val a = sanitizedForName[i]
                val b = sanitizedForName[i + 1]
                if (a.isNotEmpty() && b.isNotEmpty()) {
                    add(i to (a + b))
                }
            }
        }
        val crossLineHit = matchBestNameInWindows(
            windows = crossLineWindows,
            catalog = catalog,
            minExactLen = 4,
            allowTruncatedPrefix = false,
        )
        if (crossLineHit != null) {
            val codeRange = findCodeRangeOnLine(sanitizedForCode[crossLineHit.lineIndex], crossLineHit.symbol)
            return StockResolution(crossLineHit.symbol, codeRange, crossLineHit.lineIndex)
        }

        // 第 5 層：清單裡有的一般 4 碼代號
        for (i in sanitizedForCode.indices) {
            for (cm in STOCK_CODE_REGEX.findAll(sanitizedForCode[i])) {
                val sym = cm.value.uppercase()
                if (catalogBySymbol.containsKey(sym)) {
                    return StockResolution(sym, cm.range, i)
                }
            }
        }

        return null
    }

    private fun findDistinctCatalogSymbols(
        lines: List<String>,
        catalogBySymbol: Map<String, StockLookupEntry>,
    ): Set<String> {
        val result = linkedSetOf<String>()
        for (line in lines) {
            val sanitized = sanitizeLineForCodeSearch(line)
            for (cm in STOCK_CODE_REGEX.findAll(sanitized)) {
                val sym = cm.value.uppercase()
                if (catalogBySymbol.containsKey(sym)) {
                    result += sym
                }
            }
        }
        return result
    }

    private fun findCodeRangeOnLine(sanitizedLine: String, symbol: String): IntRange? =
        STOCK_CODE_REGEX.findAll(sanitizedLine)
            .firstOrNull { it.value.equals(symbol, ignoreCase = true) }
            ?.range

    private fun nameMatchesEntry(window: String, targetName: String): Boolean {
        if (window.isEmpty()) return false
        if (window.contains(targetName)) return true
        return targetName.length >= 4 && bestFuzzyWindowScore(listOf(window), targetName) > 0.0
    }

    private fun isNameMatchPrefix(window: String, targetName: String): Boolean {
        if (targetName.length < 4) return false
        val minPrefix = 4
        for (len in minPrefix..targetName.length) {
            if (window.contains(targetName.substring(0, len))) return true
        }
        return false
    }

    private fun lineHasFieldLabel(line: String): Boolean =
        FIELD_LABEL_GUARD_REGEX.containsMatchIn(line)

    private fun sanitizeLineForCodeSearch(line: String): String {
        if (parseYearHeader(line) != null) return " ".repeat(line.length)
        val sb = StringBuilder(line)
        blankPattern(sb, ANY_DATE_REGEX)
        blankPattern(sb, SHORT_MONTH_DAY_REGEX)
        blankPattern(sb, TIME_TOKEN_REGEX)
        blankPattern(sb, ACCOUNT_PAIR_REGEX)
        blankPattern(sb, MASKED_ACCOUNT_REGEX)
        blankPattern(sb, BROKER_TOKEN_REGEX)
        blankPattern(sb, ALPHANUMERIC_ORDER_TOKEN_REGEX)
        blankPattern(sb, LETTER_ORDER_CODE_REGEX)
        blankPattern(sb, LABELED_ANY_NUMBER_FOR_CODE_REGEX)
        return sb.toString()
    }

    private fun sanitizeLineForNameSearch(line: String): String {
        var working = ANY_DATE_REGEX.replace(line, " ")
        working = SHORT_MONTH_DAY_REGEX.replace(working, " ")
        working = TIME_TOKEN_REGEX.replace(working, " ")
        working = BROKER_TOKEN_REGEX.replace(working, " ")
        working = LETTER_ORDER_CODE_REGEX.replace(working, " ")
        working = ALPHANUMERIC_ORDER_TOKEN_REGEX.replace(working, " ")
        working = STANDALONE_NUMBER_TOKEN_REGEX.replace(working, " ")
        for ((regex, _) in ROW_TRADE_ACTION_REGEXES) {
            working = regex.replace(working, " ")
        }
        working = NAME_NOISE_LABEL_REGEX.replace(working, " ")
        return normalizeNameForMatch(working)
    }

    private data class NameHit(val symbol: String, val lineIndex: Int)

    private fun matchBestNameInWindows(
        windows: List<Pair<Int, String>>,
        catalog: List<StockLookupEntry>,
        minExactLen: Int,
        allowTruncatedPrefix: Boolean,
    ): NameHit? {
        if (windows.isEmpty() || catalog.isEmpty()) return null

        data class ScoredEntry(
            val entry: StockLookupEntry,
            val lineIndex: Int,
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
            if (target.length < minExactLen) continue

            val exactWin = windows.firstOrNull { (_, hay) -> hay.contains(target) }
            if (exactWin != null) {
                scored += ScoredEntry(entry, exactWin.first, isExact = true, score = 1.0, nameLen = target.length)
                continue
            }

            if (target.length >= 4) {
                var bestScore = 0.0
                var bestLineIdx = -1
                for ((idx, hay) in windows) {
                    val s = bestFuzzyWindowScore(listOf(hay), target)
                    if (s > bestScore) {
                        bestScore = s
                        bestLineIdx = idx
                    }
                }
                if (bestScore > 0.0) {
                    scored += ScoredEntry(entry, bestLineIdx, isExact = false, score = bestScore, nameLen = target.length)
                }
            }
        }

        if (scored.isNotEmpty()) {
            val best = scored.sortedWith(
                compareByDescending<ScoredEntry> { it.effectiveRankScore }
                    .thenByDescending { it.isExact }
                    .thenByDescending { it.nameLen },
            ).first()
            return NameHit(best.entry.symbol.uppercase(), best.lineIndex)
        }

        // 唯一截斷前綴（例如「國泰永續高股」→ 00878、「元大高股…」→ 0056）
        if (allowTruncatedPrefix) {
            val byNormName = catalog.map { it to normalizeNameForMatch(it.name) }.filter { it.second.length >= 5 }
            for ((idx, hay) in windows) {
                if (hay.length < 4) continue
                val maxPrefixLen = minOf(hay.length, 10)
                for (len in maxPrefixLen downTo 4) {
                    val prefix = hay.substring(0, len)
                    val hits = byNormName.filter { (_, norm) -> norm.startsWith(prefix) }
                    if (hits.size == 1) {
                        return NameHit(hits.single().first.symbol.uppercase(), idx)
                    }
                }
            }
        }
        return null
    }

    private fun matchCatalogEntriesByText(
        lines: List<String>,
        catalog: List<StockLookupEntry>,
    ): List<StockLookupEntry> {
        val hit = resolveStockInLines(lines, catalog.associateBy { it.symbol.uppercase() }, catalog)
            ?: return emptyList()
        return listOfNotNull(catalog.firstOrNull { it.symbol.equals(hit.symbol, ignoreCase = true) })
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
            blankPattern(sb, ANY_DATE_REGEX)
            stripTrailingStockNameTokens(sb)
            val cleaned = CJK_ATTACHED_DIGIT_REGEX.replace(sb.toString(), " ")
            val nums = parseStrictNumbers(cleaned)
                .map { it.value }
                .filter { it.signum() > 0 }
            if (nums.isEmpty()) continue

            if (price != null && price.signum() > 0) {
                for (candidate in nums) {
                    val estimatedGross = candidate.multiply(price)
                    if (grossAmount != null && grossAmount.signum() > 0) {
                        if (isCloseRatio(estimatedGross, grossAmount, MAX_GROSS_DIFF_RATIO)) {
                            return candidate
                        }
                    } else {
                        val matchedSibling = nums.any { other ->
                            other.compareTo(candidate) != 0 &&
                                isCloseRatio(estimatedGross, other, MAX_NET_DIFF_RATIO)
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
            blankPattern(sb, ANY_DATE_REGEX)
            stripTrailingStockNameTokens(sb)
            val cleaned = CJK_ATTACHED_DIGIT_REGEX.replace(sb.toString(), " ")
            parseStrictNumbers(cleaned)
                .map { it.value }
                .filter { it.signum() > 0 }
                .forEach { add(it) }
        }
    }

    private fun parseStrictNumbers(text: String): List<ParsedNumber> =
        STRICT_DECIMAL_TOKEN_REGEX.findAll(text).mapNotNull { m ->
            val raw = m.groupValues[1]
            val value = raw.replace(",", "").toBigDecimalOrNull()?.stripTrailingZeros() ?: return@mapNotNull null
            ParsedNumber(
                value = value,
                hasDecimalPoint = raw.contains('.'),
                start = m.range.first,
                end = m.range.last + 1,
            )
        }.toList()

    private fun stripNameIgnoringSpaces(sb: StringBuilder, name: String) {
        if (name.length < 2) return
        val pattern = name.map { Regex.escape(it.toString()) }.joinToString("""\s*""")
        Regex(pattern, RegexOption.IGNORE_CASE).find(sb.toString())?.let { m ->
            blankOut(sb, m.range.first, m.range.last + 1)
        }
    }

    private fun stripAbbreviatedNameTokens(sb: StringBuilder, catalogName: String?) {
        if (catalogName == null) return
        val cleaned = sb.toString()
            .replace(Regex("""\S+\.{2,}|\S+…"""), " ")
        sb.clear().append(cleaned)
    }

    private fun stripTrailingStockNameTokens(sb: StringBuilder) {
        val updated = sb.toString()
            .replace(STOCK_NAME_YEAR_REGEX, " ")
            .replace(STOCK_NAME_50_REGEX, " ")
            .replace(STOCK_NAME_LEVER_NAME_REGEX, " ")
        sb.clear().append(updated)
    }

    private fun stripRowTrailingNoiseWithNetHint(rowText: String): Pair<String, BigDecimal?> {
        var cleaned = rowText
        var netHint: BigDecimal? = null
        // 先抓取有正負號的淨收付金額（例如 -2,115,903 或 +284,410）
        SIGNED_NET_AMOUNT_REGEX.find(cleaned)?.let { m ->
            netHint = parseSignedDecimal(m.value)
        }
        for (regex in ROW_TRAILING_NOISE_REGEXES) {
            cleaned = regex.replace(cleaned, " ")
        }
        return cleaned to netHint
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
        result = OCR_UNIT_FU_REGEX.replace(result, "$1股")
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

        private val CREDIT_TRADE_TYPES = setOf(
            TradeType.BUY_MARGIN,
            TradeType.SELL_MARGIN,
            TradeType.SELL_SHORT,
            TradeType.BUY_SHORT,
        )

        private val SIMPLIFIED_TO_TRADITIONAL_CHAR_MAP: Map<Char, Char> = mapOf(
            '臺' to '台',
            '劵' to '券',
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
            "融資責出" to "融資賣出",
            "融券責出" to "融券賣出",
            "現股責出" to "現股賣出",
            "現股員進" to "現股買進",
            "實進" to "買進",
            "現股責" to "現股賣",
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
            "責出" to "賣出",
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
        private val OCR_UNIT_FU_REGEX = Regex("""(\d)\s*服(?=$|[\s,，.])""")
        private val OCR_TRAILING_SUBTOTAL_TYPO_REGEX = Regex("""(?<=[\s\d])台計(?=$|\s)""")

        private val SUMMARY_TOTAL_KEYWORDS = listOf("合計", "總計", "小計")

        private val NOISE_LINE_KEYWORDS = listOf(
            "合計", "總計", "小計", "系統公告", "系統時間", "委託編號", "委託書號",
            "當沖淨損益", "實發金額", "應付金額", "淨收付", "帳號", "例行維護",
        )

        private val DIVIDEND_SLIP_HINTS = listOf(
            "收益分配", "發放通知書", "每單位配發", "除息交易日", "股利發放",
        )

        private val ROW_TRADE_ACTION_REGEXES: List<Pair<Regex, TradeType>> = listOf(
            Regex("""現股當沖\s*買進?|現沖\s*買進?""") to TradeType.DAY_TRADE_BUY_FIRST,
            Regex("""現股當沖\s*賣出?|現沖\s*賣出?""") to TradeType.DAY_TRADE_SELL_FIRST,
            Regex("""融資\s*買[進入]?|(?<![投薪工外增集宏融])資買""") to TradeType.BUY_MARGIN,
            Regex("""融資\s*賣出?|(?<![投薪工外增集宏融])資賣""") to TradeType.SELL_MARGIN,
            Regex("""融券\s*(?:賣出?|放空)|(?<![證債票融])券賣|放空""") to TradeType.SELL_SHORT,
            Regex("""融券\s*(?:回補|買[進入]?)|(?<![證債票融])券[買補]|回補""") to TradeType.BUY_SHORT,
            Regex("""現股\s*買[進入]?|現買""") to TradeType.BUY_CASH,
            Regex("""現股\s*賣出?|現賣""") to TradeType.SELL_CASH,
        )

        private val SPOT_WORD_REGEX = Regex("""現股(?!當沖)""")
        private val MARGIN_WORD_REGEX = Regex("""融資(?=[買賣])|融資(?![\u4E00-\u9FFF])(?!\s*[:：]?\s*[\d+-])""")
        private val SHORT_WORD_REGEX = Regex("""融券(?=[買賣回放])|融券(?![\u4E00-\u9FFF])(?!\s*[:：]?\s*[\d+-])""")
        private val DAY_TRADE_WORD_REGEX = Regex("""(?<!可)(?:現股當沖|當沖|現沖)""")
        private val MARGIN_SHORT_WORD_REGEX = Regex("""融資|融券""")
        private val CREDIT_FIELD_LABEL_REGEX = Regex("""(?:融資金額|融資利息|融券金額|融券保證金|融券|融資|自備款)[ \t]*[:：]?[ \t]*[+-]?[ \t]*\d[\d,.]*""")
        private val BUY_SELL_LABEL_WORD_REGEX = Regex("""買賣別|買賣""")
        private val CAN_DAY_TRADE_FLAG_REGEX = Regex("""可當沖\s*[:：]?\s*[是否YN]?""")

        private val OCR_O_CORRUPTION_REGEX = Regex("""[0-9Oo]+(?:,[0-9Oo]{3})*(?:\.[0-9Oo]+)?[A-Za-z]?""")
        private val ANY_DATE_REGEX = Regex("""(?<!\d)\d{3,4}[/.-]\d{1,2}[/.-]\d{1,2}(?!\d)""")
        private val DATE_PARTS_REGEX = Regex("""(\d{3,4})[/.-](\d{1,2})[/.-](\d{1,2})""")
        private val DATE_RANGE_HEADER_REGEX = Regex("""(?:查詢期間|查詢區間|期間|區間)""")
        private val YEAR_HEADER_LINE_REGEX = Regex("""^\s*(\d{3,4})\s*年(?:\s*[vV▾▼▽⌄›»＞])?\s*$""")
        private val SHORT_MONTH_DAY_REGEX = Regex("""(?<![\d/:.-])(0?[1-9]|1[0-2])[/-](0?[1-9]|[12]\d|3[01])(?![\d/:.-])""")
        private val PAGE_FRACTION_LINE_REGEX = Regex("""(?:明細|回報|對帳單)\s+\d+/\d+\s*$""")
        private val TIME_TOKEN_REGEX = Regex("""(?<!\d)\d{1,2}:\d{2}(?::\d{2})?(?!\d)""")
        private val LEADING_ROW_INDEX_REGEX = Regex("""^\s*\d{1,2}\s+(?=\S)""")
        private val ALPHANUMERIC_ORDER_TOKEN_REGEX = Regex("""(?<![A-Za-z0-9])[A-Za-z]+\d{2,}(?![A-Za-z0-9])""")
        private val CARD_STOCK_HEADER_REGEX = Regex("""^\s*(?:00\d{2,4}[A-Za-z]?|[1-9]\d{3}[A-Za-z]?)\s+(?:\d{3,4}[/-])?\d{1,2}[/-]\d{1,2}\s*$""")
        private val CARD_DATE_LINE_REGEX = Regex("""(?:成交日期|交易日期|成交日|日期)\s*[:：]?\s*(\d{3,4}[/-]\d{1,2}[/-]\d{1,2})""")
        private val CARD_CATEGORY_REGEX = Regex("""(?:交易類別|交易種類|交易別|類別|買賣別|買賣)\s*[:：]?\s*([^\n]+)""")
        private val BROKER_TOKEN_REGEX = Regex("""(?<!\S)(?!證券(?:代號|名稱|簡稱))\S*(?:證券|分公司)\S*""")

        private val STOCK_CODE_REGEX = Regex("""(?<![A-Za-z0-9.,])(00\d{2,4}[A-Za-z]?|[1-9]\d{3}[A-Za-z]?)(?![A-Za-z0-9.,])""")
        private val STRICT_DECIMAL_TOKEN_REGEX = Regex("""(?<![A-Za-z\d.,])(\d+(?:,\d{3})*(?:\.\d+)?)(?![A-Za-z\d]|[.,]\d)""")

        private val EXPLICIT_UNIT_SHARES_REGEX = Regex("""(\d+(?:,\d{3})*(?:\.\d+)?)\s*(?:張|股)""")
        private val LABELED_SHARES_REGEX = Regex("""(?:成交股數|累計成交|成交數量|股數|數量)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)\s*(?:張|股)?""")
        private val LABELED_PRICE_REGEX = Regex("""(?:成交價格|成交單價|成交價|均價|單價|價格)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")
        private val LABELED_GROSS_AMOUNT_REGEX = Regex("""(?:成交價金|成交金額|價金|(?<![\u4E00-\u9FFF])成本)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")
        private val LABELED_NET_AMOUNT_REGEX = Regex("""(?:淨收付金額|淨收付)\s*[:：]?\s*([+-]?\s*\d+(?:,\d{3})*(?:\.\d+)?)""")
        private val EXPLICIT_AT_OR_UNIT_PRICE_REGEX = Regex("""@\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")
        private val SIGNED_NET_AMOUNT_REGEX = Regex("""[+-]\s*\d+(?:,\d{3})*(?:\.\d+)?""")

        private val EX_DATE_REGEX = Regex("""(?:除息交易日|除權息日|除息日)\s*[:：]?\s*(\d{3,4}[/.-]\d{1,2}[/.-]\d{1,2}|\d{1,2}[/-]\d{1,2})""")
        private val PAY_DATE_REGEX = Regex("""(?:發放日期|發放日|入帳日)\s*[:：]?\s*(\d{3,4}[/.-]\d{1,2}[/.-]\d{1,2}|\d{1,2}[/-]\d{1,2})""")
        private val NON_EX_DATE_LABEL_REGEX = Regex("""發放日|通知日期|查詢日期|列印日期""")
        private val NON_EX_DATE_LABELED_REGEX = Regex("""(?:通知日期|查詢日期|列印日期|入帳日)\s*[:：]?\s*\d{3,4}[/.-]\d{1,2}[/.-]\d{1,2}""")
        private val CASH_DIV_PER_SHARE_REGEX = Regex("""(?:每單位配發金額|每股現金股利|每股配息|配發現金)\s*[:：]?\s*(\d+(?:\.\d+)?)""")
        private val STOCK_DIV_PER_SHARE_REGEX = Regex("""(?:每股股票股利|每股配股)\s*[:：]?\s*(\d+(?:\.\d+)?)""")
        private val HELD_SHARES_REGEX = Regex("""(?:持有股數|基準日股數|基準股數)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)\s*(?:張|股)?""")
        private val NHI_FEE_REGEX = Regex("""(?:二代健保補充保費|二代健保|健保費)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")
        private val REMITTANCE_FEE_REGEX = Regex("""(?:匯費)\s*[:：]?\s*(\d+(?:,\d{3})*(?:\.\d+)?)""")

        private val STOCK_NAME_YEAR_REGEX = Regex("""(?:美債|台灣|國泰|元大|富邦)\S*?\d+年\S*""")
        private val STOCK_NAME_50_REGEX = Regex("""(?:台灣|台|領袖|永續)\s*(?:50|30)\S*""")
        private val STOCK_NAME_LEVER_NAME_REGEX = Regex("""(?:正2|反1)""")
        private val STANDALONE_NUMBER_TOKEN_REGEX = Regex("""(?<![\u4E00-\u9FFFA-Za-z\d.])\d+(?:,\d{3})*(?:\.\d+)?(?![\u4E00-\u9FFFA-Za-z\d])""")
        private val CJK_ATTACHED_DIGIT_REGEX = Regex("""(?<=[\u4E00-\u9FFF])\d+""")
        private val ACCOUNT_PAIR_REGEX = Regex("""\b\d{4}\s+\d{5,}\b""")
        private val MASKED_ACCOUNT_REGEX = Regex("""帳號\s*[:：]?\s*\S+""")
        private val LETTER_ORDER_CODE_REGEX = Regex("""(?<![A-Za-z0-9])[A-Za-z]\d{4,}(?![A-Za-z0-9])""")
        private val STATUS_BAR_LINE_REGEX = Regex("""^\d{1,2}:\d{2}\s+.*(?:VPN|5G|4G|Wi-?Fi|%|\.\d{2})""", RegexOption.IGNORE_CASE)
        private val ACCOUNT_HEADER_LINE_REGEX = Regex("""(?:帳務\s+\d{4}\s+\d{5,}|\b\d{4}\s+\d{6,}\b|證券-.*分公司|分公司\s*\d{5,})""")
        private val BOTTOM_NAV_LINE_REGEX = Regex("""(?:自選.*報價.*下單|行情.*選股.*下單)""")
        private val UI_CHROME_LINE_REGEX = Regex("""(?:證券.*期權|對帳單.*交割款|幣別.*台幣|^[Q\s]*篩選|總覽.*台股.*海外|全部買賣別|對帳單明細.*匯出|^帳務$|^\s*全部\s+買進\s+賣出\s*$)""")
        private val TITLE_ONLY_LINE_REGEX = Regex("""^\s*(?:成交明細|成交回報|交易對帳單|已成交|信用交易明細|信用對帳查詢|當沖試算|截圖辨識文字|股利發放通知書|股利發放明細|收益分配發放通知書)\s*$""")

        private val FIELD_LABEL_GUARD_REGEX = Regex(
            """成交股數|成交價格|成交單價|成交價金|成交金額|成交價|均價|單價|價金|淨收付|買賣別|交易類別|交易種類|交易別|手續費|交易稅|證交稅|委託書號|委託編號|實發金額|應付金額|融資金額|融券|自備款|保證金|借券費|除息|發放日|通知日期|每股|每單位|持有股數|基準日|二代健保|匯費""",
        )
        private val LABELED_ANY_NUMBER_FOR_CODE_REGEX = Regex(
            """(?:成交股數|累計成交|成交數量|股數|數量|成交價格|成交單價|成交價|均價|單價|價格|成交價金|成交金額|價金|(?<![\u4E00-\u9FFF])成本|淨收付金額|淨收付|實發金額|應付金額|融資金額|融券金額|融資利息|自備款|實收退保證金|保證金|借券費|折扣後手續費|手續費|交易稅|證交稅|二代健保補充保費|二代健保|健保費|匯費|委託編號|委託書號|每股現金股利|每股股票股利|每股配息|每股配股|每單位配發金額|配發現金|持有股數|基準日股數|基準股數)\s*[:：]?\s*[+-]?\s*\d+(?:,\d{3})*(?:\.\d+)?(?:\s*(?:元|股|張))?""",
        )
        private val NAME_NOISE_LABEL_REGEX = Regex(
            """證券代號|證券名稱|證券簡稱|基金名稱|股票代號|通知日期|查詢日期|查詢期間|查詢區間|成交明細|成交回報|交易對帳單|信用交易明細|信用對帳查詢|當沖試算|截圖辨識文字|收益分配發放通知書|股利發放通知書|股利發放明細|成交股數|成交價格|成交單價|成交價金|成交金額|成交價|成交日期|交易日期|成交日|發放日期|發放日|除息交易日|除權息日|除息日|入帳日|買賣別|交易類別|交易種類|交易別|類別|手續費|交易稅|證交稅|融資金額|融資利息|融券|融資|自備款|實收退保證金|保證金|借券費|實發金額|應付金額|淨收付金額|淨收付|委託書號|委託編號|可當沖|幣別|台幣|盤中零股|盤後零股|零股|每股|每單位|持有股數|基準日股數|二代健保補充保費|二代健保|健保費|匯費|配發現金|現金股利|股票股利|成交|交易|通知|查詢|當沖""",
        )

        private val ROW_TRAILING_NOISE_REGEXES = listOf(
            Regex("""(?:實收退保證金|保證金|借券費|證交稅|交易稅|折扣後手續費|手續費)\s*[:：]?\s*[+-]?\s*\d+(?:,\d{3})*(?:\.\d+)?"""),
            Regex("""[+-]\s*\d+(?:,\d{3})*(?:\.\d+)?"""),
        )
    }
}
