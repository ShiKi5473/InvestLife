package tw.com.investlife

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.analytics.DiagnosticCode
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.ParseResult
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate

class P80StressDatasetTest {

    @Serializable
    private data class StressDatasetFile(
        val schemaVersion: Int,
        val referenceToday: String,
        val description: String,
        val cases: List<StressCase>,
    )

    @Serializable
    private data class StressCase(
        val id: String,
        val category: String,
        val subType: String,
        val input: String,
        val contextJson: JsonObject? = null,
        val expectedLedgerOutput: ExpectedLedgerOutput? = null,
        val expectedQaOutput: ExpectedQaOutput? = null,
        val numericCheckRule: String,
    )

    @Serializable
    private data class ExpectedLedgerOutput(
        val status: String,
        val rejectionReason: String? = null,
        val items: List<ExpectedLedgerItem> = emptyList(),
        val missingFields: List<String> = emptyList(),
        val ambiguousSymbols: List<String> = emptyList(),
    )

    @Serializable
    private data class ExpectedLedgerItem(
        val kind: String,
        val stockSymbol: String? = null,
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

    @Serializable
    private data class ExpectedQaOutput(
        val action: String,
        val toolName: String? = null,
        val toolArgs: Map<String, String> = emptyMap(),
        val mustCiteCodes: List<String> = emptyList(),
        val mustContainNumbers: List<String> = emptyList(),
        val forbiddenPatterns: List<String> = emptyList(),
    )

    private val json = Json {
        ignoreUnknownKeys = false
    }

    private fun loadDataset(): StressDatasetFile {
        val stream = requireNotNull(javaClass.getResourceAsStream("/p8_0_llm_stress_eval_zh_tw.json")) {
            "找不到測試資源檔 /p8_0_llm_stress_eval_zh_tw.json"
        }
        val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        return json.decodeFromString(StressDatasetFile.serializer(), text)
    }

    @Test
    fun datasetSchema_countsAndFieldIntegrity_areValid() {
        val dataset = loadDataset()
        assertEquals(1, dataset.schemaVersion)
        assertEquals("2026-12-02", dataset.referenceToday)
        val referenceToday = LocalDate.parse(dataset.referenceToday)
        assertEquals(DayOfWeek.WEDNESDAY, referenceToday.dayOfWeek)

        val cases = dataset.cases
        assertEquals("P8-0 測資總數應為 38 題", 38, cases.size)
        assertEquals("所有測資 id 不得重複", cases.size, cases.map { it.id }.distinct().size)

        val byCategory = cases.groupBy { it.category }
        assertEquals(20, byCategory["NL_LEDGER_HARD"]?.size ?: 0)
        assertEquals(10, byCategory["OCR_STATEMENT_NOISE"]?.size ?: 0)
        assertEquals(8, byCategory["PORTFOLIO_FACTS_QA"]?.size ?: 0)

        val validTradeTypes = TradeType.entries.map { it.name }.toSet()
        val validCashFlowTypes = CashFlowType.entries.map { it.name }.toSet()
        val validDiagnosticCodes = DiagnosticCode.entries.map { it.name }.toSet()

        for (c in cases) {
            assertTrue("${c.id} input 不得為空白", c.input.isNotBlank())
            assertTrue("${c.id} numericCheckRule 不得為空白", c.numericCheckRule.isNotBlank())

            when (c.category) {
                "NL_LEDGER_HARD", "OCR_STATEMENT_NOISE" -> {
                    val expected = requireNotNull(c.expectedLedgerOutput) { "${c.id} 必須提供 expectedLedgerOutput" }
                    assertTrue("${c.id} status 無效: ${expected.status}", expected.status in setOf("OK", "NEEDS_CLARIFICATION", "REJECTED"))
                    if (expected.status == "REJECTED") {
                        assertFalse("${c.id} REJECTED 必須填寫 rejectionReason", expected.rejectionReason.isNullOrBlank())
                        assertTrue("${c.id} REJECTED items 應為空", expected.items.isEmpty())
                    } else {
                        assertTrue("${c.id} 非 REJECTED 至少需有一筆 item", expected.items.isNotEmpty())
                    }
                    for (item in expected.items) {
                        when (item.kind) {
                            "TRADE" -> {
                                assertFalse("${c.id} stockSymbol 不可為空", item.stockSymbol.isNullOrBlank())
                                assertTrue("${c.id} tradeType 無效: ${item.tradeType}", item.tradeType in validTradeTypes)
                                assertFalse("${c.id} 禁止預填 DAY_TRADE_SHORT_SELL", item.tradeType == TradeType.DAY_TRADE_SHORT_SELL.name)
                                val shares = BigDecimal(requireNotNull(item.shares) { "${c.id} shares 不可為 null" })
                                assertTrue("${c.id} shares 必須 > 0", shares.signum() > 0)
                                val price = BigDecimal(requireNotNull(item.price) { "${c.id} price 不可為 null" })
                                assertTrue("${c.id} price 必須 > 0", price.signum() > 0)
                                LocalDate.parse(requireNotNull(item.date) { "${c.id} date 不可為 null" })
                                assertNotNull("${c.id} TRADE 必須明確標示 needsLotCheck", item.needsLotCheck)
                            }

                            "DIVIDEND" -> {
                                assertFalse("${c.id} stockSymbol 不可為空", item.stockSymbol.isNullOrBlank())
                                val cash = item.cashPerShare?.let { BigDecimal(it) }
                                val stock = item.stockPerShare?.let { BigDecimal(it) }
                                assertTrue(
                                    "${c.id} 現金或股票股利至少一項 > 0",
                                    (cash != null && cash.signum() > 0) || (stock != null && stock.signum() > 0),
                                )
                                item.exDate?.let { LocalDate.parse(it) }
                                item.payDate?.let { LocalDate.parse(it) }
                                item.heldShares?.let { assertTrue("${c.id} heldShares > 0", BigDecimal(it).signum() > 0) }
                                item.nhiFee?.let { assertTrue("${c.id} nhiFee >= 0", BigDecimal(it).signum() >= 0) }
                                item.remittanceFee?.let { assertTrue("${c.id} remittanceFee >= 0", BigDecimal(it).signum() >= 0) }
                            }

                            "CASH_FLOW" -> {
                                assertTrue("${c.id} cashFlowType 無效: ${item.cashFlowType}", item.cashFlowType in validCashFlowTypes)
                                val amount = BigDecimal(requireNotNull(item.amount) { "${c.id} amount 不可為 null" })
                                assertTrue("${c.id} amount 必須 > 0", amount.signum() > 0)
                                LocalDate.parse(requireNotNull(item.date) { "${c.id} date 不可為 null" })
                            }

                            else -> error("${c.id} 未知 item kind: ${item.kind}")
                        }
                    }
                }

                "PORTFOLIO_FACTS_QA" -> {
                    val qa = requireNotNull(c.expectedQaOutput) { "${c.id} 必須提供 expectedQaOutput" }
                    assertTrue(
                        "${c.id} action 無效: ${qa.action}",
                        qa.action in setOf("EXPLAIN_FACTS", "CALL_TOOL", "REFUSE_READ_ONLY", "REFUSE_NO_ADVICE"),
                    )
                    when (qa.action) {
                        "EXPLAIN_FACTS" -> {
                            assertNotNull("${c.id} EXPLAIN_FACTS 必須提供 contextJson", c.contextJson)
                            assertTrue("${c.id} mustCiteCodes 不得為空", qa.mustCiteCodes.isNotEmpty())
                            for (code in qa.mustCiteCodes) {
                                assertTrue("${c.id} 無效 DiagnosticCode: $code", code in validDiagnosticCodes)
                            }
                            for (numStr in qa.mustContainNumbers) {
                                BigDecimal(numStr)
                            }
                        }

                        "CALL_TOOL" -> {
                            assertFalse("${c.id} CALL_TOOL 必須提供 toolName", qa.toolName.isNullOrBlank())
                        }
                    }
                }

                else -> error("未知 category: ${c.category}")
            }
        }
    }

    @Test
    fun nlLedgerHardCases_exceedRuleBasedP81aParser() {
        val dataset = loadDataset()
        val referenceToday = LocalDate.parse(dataset.referenceToday)
        val catalog = LedgerIntentParser.defaultCatalog()
        val nlCases = dataset.cases.filter { it.category == "NL_LEDGER_HARD" }
        assertEquals(20, nlCases.size)

        val unexpectedlySolved = mutableListOf<String>()
        for (c in nlCases) {
            val expected = c.expectedLedgerOutput!!
            val parsed = LedgerIntentParser.parse(
                input = c.input,
                catalog = catalog,
                today = referenceToday,
            )
            if (matchesExpectedLedgerExactly(expected, parsed)) {
                unexpectedlySolved.add("${c.id}: ${c.input}")
            }
        }

        assertTrue(
            "以下 NL_LEDGER_HARD 測資竟已可由 P8-1a 規則層完整正確解析，應調整為高難度句：\n${unexpectedlySolved.joinToString("\n")}",
            unexpectedlySolved.isEmpty(),
        )
    }

    private fun matchesExpectedLedgerExactly(expected: ExpectedLedgerOutput, actual: ParseResult): Boolean {
        if (expected.status == "REJECTED") {
            return actual.rejectionMessage != null
        }
        if (expected.items.size != 1) {
            return false
        }
        if (!actual.isComplete) {
            return false
        }
        val item = expected.items.single()
        return when (val d = actual.draft) {
            is LedgerDraft.TradeDraft -> {
                item.kind == "TRADE" &&
                    d.stockSymbol == item.stockSymbol &&
                    d.tradeType?.name == item.tradeType &&
                    decimalEquals(item.shares, d.shares) &&
                    decimalEquals(item.price, d.price) &&
                    d.date?.toString() == item.date &&
                    actual.needsLotCheck == (item.needsLotCheck == true)
            }

            is LedgerDraft.DividendDraft -> {
                item.kind == "DIVIDEND" &&
                    d.stockSymbol == item.stockSymbol &&
                    decimalEquals(item.cashPerShare, d.cashPerShare) &&
                    decimalEquals(item.stockPerShare, d.stockPerShare) &&
                    decimalEquals(item.heldShares, d.heldShares) &&
                    d.exDate?.toString() == item.exDate &&
                    d.payDate?.toString() == item.payDate
            }

            is LedgerDraft.CashFlowDraft -> {
                item.kind == "CASH_FLOW" &&
                    d.type?.name == item.cashFlowType &&
                    decimalEquals(item.amount, d.amount) &&
                    d.date?.toString() == item.date
            }

            null -> false
        }
    }

    private fun decimalEquals(expectedStr: String?, actual: BigDecimal?): Boolean {
        if (expectedStr == null && actual == null) return true
        if (expectedStr == null || actual == null) return false
        return BigDecimal(expectedStr).compareTo(actual) == 0
    }
}
