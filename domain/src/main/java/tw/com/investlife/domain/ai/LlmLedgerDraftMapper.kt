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
        val thisMonday = referenceToday.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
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
只輸出純JSON(不加Markdown):{"status":"OK|REJECTED","items":[...]}。
日期(今=$referenceToday 星期$weekdayZh): 昨=$yesterday, 前=$dayBefore, 這禮拜一=$thisMonday, 西元=民國+1911。
TRADE欄位:kind,stockSymbol,tradeType(BUY_CASH|SELL_CASH|BUY_MARGIN|SELL_MARGIN|SELL_SHORT|BUY_SHORT|DAY_TRADE_BUY_FIRST|DAY_TRADE_SELL_FIRST),shares,price,date。
CASH_FLOW欄位:kind,cashFlowType(ADD_CAPITAL|WITHDRAW_PROFIT|WITHDRAW_CAPITAL|REPLENISH),amount,date。
規則: 撿/加碼/承接→BUY_CASH; 出清/砍→SELL_CASH; 溶資/資買→BUY_MARGIN; 溶券/放空→SELL_SHORT; 回步→BUY_SHORT; 匯交割戶準備買股→CASH_FLOW(ADD_CAPITAL); 券資沖→status="REJECTED",items=[]。
數值: 純數字字串無逗號; 一張=1000, 兩張/兩章=2000, 半張=500; 在1315=price; 僅總價與股數則price=總價÷股數; 忽略費稅淨收付; OCR數字O→0。
例1:"昨天在28.5出清兩張2884"→{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"2884","tradeType":"SELL_CASH","shares":"2000","price":"28.5","date":"$yesterday"}]}
例2:"115/11/20匯5萬進交割戶準備買股"→{"status":"OK","items":[{"kind":"CASH_FLOW","cashFlowType":"ADD_CAPITAL","amount":"50000","date":"2026-11-20"}]}
""".trimIndent()
    }

    fun buildStatementOcrSystemPrompt(referenceToday: LocalDate): String {
        return """
只輸出純JSON(不加Markdown):{"status":"OK|NEEDS_CLARIFICATION|REJECTED","items":[...]}。
你是台灣券商成交單/股利通知書OCR解析器(今=$referenceToday)。僅當明確出現「資券當沖/券資沖/融資券當沖」時才回傳status="REJECTED"；一般券商對帳單、成交單、股利通知絕不可回傳REJECTED，若缺欄位請回傳status="NEEDS_CLARIFICATION"並填入已知欄位。
TRADE欄位:kind="TRADE",stockSymbol,tradeType(BUY_CASH|SELL_CASH|BUY_MARGIN|SELL_MARGIN|SELL_SHORT|BUY_SHORT|DAY_TRADE_BUY_FIRST|DAY_TRADE_SELL_FIRST),shares,price,date(YYYY-MM-DD)。
DIVIDEND欄位:kind="DIVIDEND",stockSymbol,exDate,payDate,cashPerShare,stockPerShare,heldShares,nhiFee,remittanceFee。
買賣別對照: 現買/現股買進/現股買入→BUY_CASH; 現賣/現股賣出→SELL_CASH; 資買/融資買進→BUY_MARGIN; 資賣/融資賣出→SELL_MARGIN; 券賣/融券賣出→SELL_SHORT; 券買/融券回補→BUY_SHORT; 現沖買→DAY_TRADE_BUY_FIRST; 現沖賣→DAY_TRADE_SELL_FIRST。
日期規則: 西元年=民國年+1911；若上方有年標題(如2026年)搭配MM/DD(如12/02)，組成2026-12-02。
數值與雜訊規則: 純數字字串無逗號；一張=1000股；忽略App選單/手續費/交易稅/委託書號/無單價且無成本之折疊殘餘卡片；淨收付為負通常為買進；若單價標籤失真可由成本÷股數推算price；常見OCR錯字O→0、成交服數=成交股數、成交償/債=成交價、現賈=現買。
例:"2026年\n00685L 12/02\n群益台灣加權正2\n成交股數 1,000\n淨收付金額 -8,983\n買賣別 現買\n成交價 8.98\n成本 8,980"→{"status":"OK","items":[{"kind":"TRADE","stockSymbol":"00685L","tradeType":"BUY_CASH","shares":"1000","price":"8.98","date":"2026-12-02"}]}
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
        }.getOrElse {
            // 例外訊息會夾帶模型輸出，也就是使用者輸入的內容，不顯示
            return LlmLedgerMapResult.ParseError("模型回覆的格式不正確")
        }

        val status = dto.status.trim().uppercase()
        if (status == "REJECTED") {
            val explicitReason = dto.rejectionReason?.trim()?.takeIf { it.isNotBlank() }
            if (explicitReason != null) {
                return LlmLedgerMapResult.Rejected(reason = explicitReason)
            }
            val hasDayTradeShortCue = rawInput.contains("資券") ||
                rawInput.contains("券資") ||
                rawInput.contains("融券") ||
                rawInput.contains("放空") ||
                (rawInput.contains("當沖") && rawInput.contains("融資"))
            return if (hasDayTradeShortCue) {
                LlmLedgerMapResult.Rejected(reason = REJECTION_DAY_TRADE_SHORT_SELL)
            } else {
                LlmLedgerMapResult.ParseError("端側 AI 無法辨識此截圖／文字內容")
            }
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
