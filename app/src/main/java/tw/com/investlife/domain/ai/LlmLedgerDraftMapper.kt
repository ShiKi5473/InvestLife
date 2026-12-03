package tw.com.investlife.domain.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.StockLookupEntry
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 端側 LLM 記帳／OCR 抽取專用確定性 Prompt 建構器。
 */
object LlmLedgerPromptBuilder {

    fun buildLedgerSystemPrompt(referenceToday: LocalDate): String = """
你是台股個人投資帳本的離線結構化抽取器。只輸出合法 JSON，禁止輸出 Markdown、解說或思考過程。
基準日 TODAY=$referenceToday。民國年須加 1911 轉西元年。
禁止編造或推測任何數字、價格、股數或股票代號；語意不明時輸出 status="NEEDS_CLARIFICATION" 並填 missingFields / ambiguousSymbols。
若使用者描述同時融券與融資當沖（券資沖／資券當沖），必須輸出 status="REJECTED"、rejectionReason="DAY_TRADE_SHORT_SELL_UNSUPPORTED"、items=[]。
忽略券商對帳單中的手續費、證交稅、淨收付金額、合計價金、委託編號與手機狀態列；僅抽取單筆原始交易／股利／資金異動欄位。
金額與股數一律使用十進位純數字字串（不含千分位逗號與單位），「張」= 1000 股。
賣出現股一律設 tradeType="SELL_CASH" 且 needsLotCheck=true。
JSON 頂層格式：{"status":"OK|NEEDS_CLARIFICATION|REJECTED","rejectionReason":null,"items":[...],"missingFields":[],"ambiguousSymbols":[]}。
items 每筆 kind 為 "TRADE" | "DIVIDEND" | "CASH_FLOW"：
- TRADE: stockSymbol, tradeType(BUY_CASH|SELL_CASH|BUY_MARGIN|SELL_MARGIN|SELL_SHORT|BUY_SHORT|DAY_TRADE_BUY_FIRST|DAY_TRADE_SELL_FIRST|STOCK_DIVIDEND), shares, price, date(YYYY-MM-DD), needsLotCheck, note
- DIVIDEND: stockSymbol, exDate, payDate, cashPerShare, stockPerShare, heldShares, nhiFee, remittanceFee
- CASH_FLOW: cashFlowType(ADD_CAPITAL|REPLENISH|WITHDRAW_PROFIT|WITHDRAW_CAPITAL), amount, date(YYYY-MM-DD), note
""".trimIndent()

    fun buildLedgerUserPrompt(
        rawInput: String,
        candidateCatalogHint: String? = null,
    ): String = buildString {
        if (!candidateCatalogHint.isNullOrBlank()) {
            appendLine("候選標的：$candidateCatalogHint")
        }
        append("輸入內容：\n")
        append(rawInput.trim())
    }
}

/**
 * 單筆轉換後的草稿與是否需檢查融資／現股庫存旗標。
 */
data class MappedLedgerDraftItem(
    val draft: LedgerDraft,
    val needsLotCheck: Boolean = false,
)

/**
 * LLM JSON 轉 [LedgerDraft] 與數字驗證的總結果（Fail-closed）。
 */
sealed class LlmLedgerMapResult {
    data class Success(
        val items: List<MappedLedgerDraftItem>,
        val missingFields: List<String>,
        val ambiguousSymbols: List<String>,
        val verification: NumericVerificationResult.Verified,
    ) : LlmLedgerMapResult()

    data class NeedsClarification(
        val items: List<MappedLedgerDraftItem>,
        val missingFields: List<String>,
        val ambiguousSymbols: List<String>,
    ) : LlmLedgerMapResult()

    data class Rejected(val reason: String) : LlmLedgerMapResult()

    data class NumericVerificationFailed(val ungrounded: List<UngroundedNumber>) : LlmLedgerMapResult()

    data class ParseError(val message: String) : LlmLedgerMapResult()
}

@Serializable
internal data class LlmLedgerResponseDto(
    val status: String = "OK",
    val rejectionReason: String? = null,
    val items: List<LlmLedgerItemDto> = emptyList(),
    val missingFields: List<String> = emptyList(),
    val ambiguousSymbols: List<String> = emptyList(),
)

@Serializable
internal data class LlmLedgerItemDto(
    val kind: String,
    val stockSymbol: String? = null,
    val stockName: String? = null,
    val tradeType: String? = null,
    val shares: String? = null,
    val price: String? = null,
    val date: String? = null,
    val needsLotCheck: Boolean? = null,
    val note: String? = null,
    val exDate: String? = null,
    val payDate: String? = null,
    val cashPerShare: String? = null,
    val stockPerShare: String? = null,
    val heldShares: String? = null,
    val nhiFee: String? = null,
    val remittanceFee: String? = null,
    val cashFlowType: String? = null,
    val amount: String? = null,
)

/**
 * 將端側 LLM 輸出的 JSON 安全轉換為領域模型 [LedgerDraft]，並強制執行：
 * 1. 過濾與拒絕 `DAY_TRADE_SHORT_SELL`（絕不觸發 [LedgerDraft.TradeDraft] `init` 例外）。
 * 2. 透過 [NumericConsistencyVerifier] 驗證所有數字可追溯性，防範金融數字幻覺。
 */
object LlmLedgerDraftMapper {

    const val REJECTION_DAY_TRADE_SHORT_SELL = "DAY_TRADE_SHORT_SELL_UNSUPPORTED"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun mapAndVerify(
        rawInput: String,
        rawLlmOutput: String,
        catalog: List<StockLookupEntry> = LedgerIntentParser.defaultCatalog(),
        allowOcrZeroCorrection: Boolean = false,
    ): LlmLedgerMapResult {
        val jsonPayload = extractJsonObject(rawLlmOutput)
            ?: return LlmLedgerMapResult.ParseError("模型輸出不包含合法 JSON 物件")

        val dto = runCatching {
            json.decodeFromString(LlmLedgerResponseDto.serializer(), jsonPayload)
        }.getOrElse { e ->
            return LlmLedgerMapResult.ParseError("JSON 解析失敗：${e.message}")
        }

        val status = dto.status.trim().uppercase()
        if (status == "REJECTED") {
            return LlmLedgerMapResult.Rejected(
                reason = dto.rejectionReason?.takeIf { it.isNotBlank() } ?: REJECTION_DAY_TRADE_SHORT_SELL,
            )
        }

        // 先行攔截 DAY_TRADE_SHORT_SELL，避免進入 TradeDraft constructor 拋出 IllegalArgumentException
        if (dto.items.any { it.tradeType?.trim()?.equals(TradeType.DAY_TRADE_SHORT_SELL.name, ignoreCase = true) == true }) {
            return LlmLedgerMapResult.Rejected(REJECTION_DAY_TRADE_SHORT_SELL)
        }

        val catalogBySymbol = catalog.associateBy { it.symbol.uppercase() }
        val mappedItems = mutableListOf<MappedLedgerDraftItem>()

        for ((index, item) in dto.items.withIndex()) {
            val mapped = mapItem(index, item, catalogBySymbol)
                ?: return LlmLedgerMapResult.ParseError("items[$index] 欄位格式無效（kind=${item.kind}）")
            mappedItems += mapped
        }

        if (status == "NEEDS_CLARIFICATION") {
            return LlmLedgerMapResult.NeedsClarification(
                items = mappedItems,
                missingFields = dto.missingFields,
                ambiguousSymbols = dto.ambiguousSymbols,
            )
        }

        if (status != "OK") {
            return LlmLedgerMapResult.ParseError("未知 status：${dto.status}")
        }

        if (mappedItems.isEmpty()) {
            return LlmLedgerMapResult.ParseError("status=OK 但 items 為空")
        }

        val verification = NumericConsistencyVerifier.verifyLedgerDrafts(
            rawInput = rawInput,
            drafts = mappedItems.map { it.draft },
            allowOcrZeroCorrection = allowOcrZeroCorrection,
        )

        return when (verification) {
            is NumericVerificationResult.Rejected ->
                LlmLedgerMapResult.NumericVerificationFailed(verification.ungrounded)

            is NumericVerificationResult.Verified ->
                LlmLedgerMapResult.Success(
                    items = mappedItems,
                    missingFields = dto.missingFields,
                    ambiguousSymbols = dto.ambiguousSymbols,
                    verification = verification,
                )
        }
    }

    private fun mapItem(
        index: Int,
        item: LlmLedgerItemDto,
        catalogBySymbol: Map<String, StockLookupEntry>,
    ): MappedLedgerDraftItem? {
        return when (item.kind.trim().uppercase()) {
            "TRADE" -> {
                val symbol = item.stockSymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                val tradeType = item.tradeType?.trim()?.uppercase()?.let { rawType ->
                    runCatching { TradeType.valueOf(rawType) }.getOrNull() ?: return null
                }
                if (tradeType == TradeType.DAY_TRADE_SHORT_SELL) return null
                val shares = parseOptionalPositiveDecimal(item.shares) ?: if (item.shares == null) null else return null
                val price = parseOptionalPositiveDecimal(item.price) ?: if (item.price == null) null else return null
                val date = parseOptionalDate(item.date) ?: if (item.date == null) null else return null
                val resolvedName = item.stockName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: symbol?.let { catalogBySymbol[it]?.name }
                val needsLotCheck = if (tradeType == TradeType.SELL_CASH) true else (item.needsLotCheck == true)

                val draft = runCatching {
                    LedgerDraft.TradeDraft(
                        stockSymbol = symbol,
                        stockName = resolvedName,
                        tradeType = tradeType,
                        shares = shares,
                        price = price,
                        date = date,
                        note = item.note?.trim()?.takeIf { it.isNotEmpty() },
                    )
                }.getOrNull() ?: return null

                MappedLedgerDraftItem(draft = draft, needsLotCheck = needsLotCheck)
            }

            "DIVIDEND" -> {
                val symbol = item.stockSymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                val exDate = parseOptionalDate(item.exDate) ?: if (item.exDate == null) null else return null
                val payDate = parseOptionalDate(item.payDate) ?: if (item.payDate == null) null else return null
                val cashPerShare = parseOptionalNonNegativeDecimal(item.cashPerShare)
                    ?: if (item.cashPerShare == null) null else return null
                val stockPerShare = parseOptionalNonNegativeDecimal(item.stockPerShare)
                    ?: if (item.stockPerShare == null) null else return null
                val heldShares = parseOptionalPositiveDecimal(item.heldShares)
                    ?: if (item.heldShares == null) null else return null
                val nhiFee = parseOptionalNonNegativeDecimal(item.nhiFee)
                    ?: if (item.nhiFee == null) null else return null
                val remittanceFee = parseOptionalNonNegativeDecimal(item.remittanceFee)
                    ?: if (item.remittanceFee == null) null else return null
                val resolvedName = item.stockName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: symbol?.let { catalogBySymbol[it]?.name }

                MappedLedgerDraftItem(
                    draft = LedgerDraft.DividendDraft(
                        stockSymbol = symbol,
                        stockName = resolvedName,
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

            "CASH_FLOW" -> {
                val cfType = item.cashFlowType?.trim()?.uppercase()?.let { rawType ->
                    runCatching { CashFlowType.valueOf(rawType) }.getOrNull() ?: return null
                }
                val amount = parseOptionalPositiveDecimal(item.amount) ?: if (item.amount == null) null else return null
                val date = parseOptionalDate(item.date) ?: if (item.date == null) null else return null

                MappedLedgerDraftItem(
                    draft = LedgerDraft.CashFlowDraft(
                        type = cfType,
                        amount = amount,
                        date = date,
                        note = item.note?.trim()?.takeIf { it.isNotEmpty() },
                    ),
                    needsLotCheck = false,
                )
            }

            else -> {
                val _unused = index
                null
            }
        }
    }

    private fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
        val unfenced = if (trimmed.startsWith("```")) {
            trimmed
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
        } else {
            trimmed
        }
        val start = unfenced.indexOf('{')
        val end = unfenced.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return unfenced.substring(start, end + 1)
    }

    private fun parseOptionalPositiveDecimal(raw: String?): BigDecimal? {
        if (raw == null) return null
        val cleaned = raw.trim().replace(",", "")
        val bd = cleaned.toBigDecimalOrNull() ?: return null
        return bd.takeIf { it.signum() > 0 }
    }

    private fun parseOptionalNonNegativeDecimal(raw: String?): BigDecimal? {
        if (raw == null) return null
        val cleaned = raw.trim().replace(",", "")
        val bd = cleaned.toBigDecimalOrNull() ?: return null
        return bd.takeIf { it.signum() >= 0 }
    }

    private fun parseOptionalDate(raw: String?): LocalDate? {
        if (raw == null) return null
        return runCatching { LocalDate.parse(raw.trim()) }.getOrNull()
    }
}
