package tw.com.investlife.domain.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.StockLookupEntry
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * 端側 LLM 記帳／OCR 抽取專用確定性 Prompt 建構器。
 */
object LlmLedgerPromptBuilder {

    val LEDGER_RESPONSE_JSON_SCHEMA: String = """
        {
          "type": "object",
          "additionalProperties": false,
          "required": ["status", "items"],
          "properties": {
            "status": {
              "type": "string",
              "enum": ["OK", "NEEDS_CLARIFICATION", "REJECTED"]
            },
            "rejectionReason": { "type": "string" },
            "items": {
              "type": "array",
              "items": {
                "type": "object",
                "additionalProperties": false,
                "required": ["kind"],
                "properties": {
                  "kind": {
                    "type": "string",
                    "enum": ["TRADE", "DIVIDEND", "CASH_FLOW"]
                  },
                  "stockSymbol": { "type": "string" },
                  "tradeType": {
                    "type": "string",
                    "enum": [
                      "BUY_CASH", "SELL_CASH", "BUY_MARGIN", "SELL_MARGIN",
                      "SELL_SHORT", "BUY_SHORT", "DAY_TRADE_BUY_FIRST", "DAY_TRADE_SELL_FIRST",
                      "STOCK_DIVIDEND"
                    ]
                  },
                  "shares": { "type": "string" },
                  "price": { "type": "string" },
                  "date": { "type": "string" },
                  "needsLotCheck": { "type": "boolean" },
                  "exDate": { "type": "string" },
                  "payDate": { "type": "string" },
                  "cashPerShare": { "type": "string" },
                  "stockPerShare": { "type": "string" },
                  "heldShares": { "type": "string" },
                  "nhiFee": { "type": "string" },
                  "remittanceFee": { "type": "string" },
                  "cashFlowType": {
                    "type": "string",
                    "enum": ["ADD_CAPITAL", "REPLENISH", "WITHDRAW_PROFIT", "WITHDRAW_CAPITAL"]
                  },
                  "amount": { "type": "string" },
                  "note": { "type": "string" }
                }
              }
            },
            "missingFields": {
              "type": "array",
              "items": { "type": "string" }
            },
            "ambiguousSymbols": {
              "type": "array",
              "items": { "type": "string" }
            }
          }
        }
    """.trimIndent()

    fun buildLedgerSystemPrompt(referenceToday: LocalDate): String {
        val yesterday = referenceToday.minusDays(1)
        val dayBefore = referenceToday.minusDays(2)
        val threeDaysAgo = referenceToday.minusDays(3)
        val thisMonday = referenceToday.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val lastFriday = thisMonday.minusDays(3)
        val weekdayZh = when (referenceToday.dayOfWeek) {
            DayOfWeek.MONDAY -> "一"
            DayOfWeek.TUESDAY -> "二"
            DayOfWeek.WEDNESDAY -> "三"
            DayOfWeek.THURSDAY -> "四"
            DayOfWeek.FRIDAY -> "五"
            DayOfWeek.SATURDAY -> "六"
            DayOfWeek.SUNDAY -> "日"
        }

        return """
你是台股個人帳本離線結構化抽取器，只輸出符合 Schema 的純 JSON（不加 Markdown 或解說）。
日期對照（基準日今天=$referenceToday 星期$weekdayZh）：
今天=$referenceToday｜昨天=$yesterday｜前天=$dayBefore｜三天前=$threeDaysAgo｜這禮拜一=$thisMonday｜上週五=$lastFriday｜西元年=民國年+1911（例 115/11/20=2026-11-20）。
動作對照：
- 撿/加碼/上車/承接/買→BUY_CASH；出清/砍掉/停損/賣→SELL_CASH（needsLotCheck=true）。
- 融資買/資買/溶資買→BUY_MARGIN；融券賣/券賣/放空/溶券放空→SELL_SHORT；融券回補/券買/回補/回步→BUY_SHORT。
- 匯款/轉帳/存入到證券交割戶（即使寫「準備買股」尚未成交）→kind="CASH_FLOW", cashFlowType="ADD_CAPITAL"；領出盈餘/抽出賺到的→WITHDRAW_PROFIT；撤回本金→WITHDRAW_CAPITAL。
- 同時融券與融資當沖（券資沖/資券當沖）→status="REJECTED", rejectionReason="DAY_TRADE_SHORT_SELL_UNSUPPORTED", items=[]。
數值規則：
- 金額與股數皆用純十進位數字字串（無逗號與單位）；張數換算：一張=1000、兩張=2000、三張=3000、半張=500（張或章皆 ×1000）；僅給總金額與股數時，price=總金額÷股數。
- 「在1315」「@1315」「價1315」皆為成交單價 price；TRADE 必輸出 stockSymbol、tradeType、shares、price、date。
- OCR 對帳單忽略手續費、證交稅、淨收付、合計價金、狀態列；數字中誤認之 O 視為 0（例 O050→0050、1,OOO→1000）。
範例：
1) "昨天在28.5出清兩張2884" → {"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2884","tradeType":"SELL_CASH","shares":"2000","price":"28.5","date":"$yesterday","needsLotCheck":true}]}
2) "今天花了100000元撿了半張1216" → {"status":"OK","items":[{"kind":"TRADE","stockSymbol":"1216","tradeType":"BUY_CASH","shares":"500","price":"200","date":"$referenceToday","needsLotCheck":false}]}
3) "剛剛匯了5萬塊到證券交割戶準備買股" → {"status":"OK","items":[{"kind":"CASH_FLOW","cashFlowType":"ADD_CAPITAL","amount":"50000","date":"$referenceToday"}]}
4) "115/11/20 O05O 資買 1,OOO股 19O.50 手續費271 淨收付-190,771" → {"status":"OK","items":[{"kind":"TRADE","stockSymbol":"0050","tradeType":"BUY_MARGIN","shares":"1000","price":"190.5","date":"2026-11-20","needsLotCheck":false}]}
""".trimIndent()
    }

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
        defaultDate: LocalDate? = null,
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
            val mapped = mapItem(index, item, catalogBySymbol, defaultDate)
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
        defaultDate: LocalDate?,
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
                val date = parseOptionalDate(item.date)?.let { it }
                    ?: if (item.date == null) defaultDate else return null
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
                val exDate = parseOptionalDate(item.exDate)?.let { it }
                    ?: if (item.exDate == null) defaultDate else return null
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
                val date = parseOptionalDate(item.date)?.let { it }
                    ?: if (item.date == null) defaultDate else return null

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
