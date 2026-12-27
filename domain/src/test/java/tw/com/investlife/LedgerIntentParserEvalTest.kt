package tw.com.investlife

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.input.LedgerIntentParser
import tw.com.investlife.domain.input.ParseResult
import tw.com.investlife.domain.model.LedgerDraft
import java.math.BigDecimal
import java.time.LocalDate

class LedgerIntentParserEvalTest {

    @Serializable
    private data class ExpectedParseSpec(
        val kind: String,
        val stockSymbol: String? = null,
        val tradeType: String? = null,
        val shares: String? = null,
        val price: String? = null,
        val date: String? = null,
        val cashPerShare: String? = null,
        val stockPerShare: String? = null,
        val heldShares: String? = null,
        val cashFlowType: String? = null,
        val amount: String? = null,
        val needsLotCheck: Boolean = false,
        val missingFields: List<String> = emptyList(),
        val ambiguousSymbols: List<String> = emptyList(),
        val rejected: Boolean = false,
    )

    private data class EvalRow(
        val id: String,
        val input: String,
        val expected: ExpectedParseSpec,
    )

    private val json = Json {
        ignoreUnknownKeys = true
    }

    private val referenceToday = LocalDate.of(2026, 12, 2)

    @Test
    fun evalDataset_100Sentences_accuracyAtLeast95Percent() {
        val rows = loadTsv("/ledger_eval_zh_tw.tsv")
        assertEquals("評估集應固定為 100 句", 100, rows.size)

        val failures = mutableListOf<String>()
        for (row in rows) {
            val actual = LedgerIntentParser.parse(
                input = row.input,
                catalog = LedgerIntentParser.defaultCatalog(),
                today = referenceToday,
            )
            val mismatch = findMismatch(row.expected, actual)
            if (mismatch != null) {
                failures.add("[${row.id}] 「${row.input}」 -> $mismatch")
            }
        }

        val passed = rows.size - failures.size
        val accuracy = passed.toDouble() / rows.size.toDouble()
        println("P8-1a Eval Result: $passed / ${rows.size} (${String.format("%.1f", accuracy * 100)}%)")
        if (failures.isNotEmpty()) {
            println("Failed cases:\n${failures.joinToString("\n")}")
        }

        assertTrue(
            "預期評估集正確率 >= 95%，實際為 $passed/${rows.size}：\n${failures.joinToString("\n")}",
            accuracy >= 0.95,
        )
    }

    @Test
    fun regressionDataset_15Sentences_passes100Percent() {
        val rows = loadTsv("/ledger_regression_zh_tw.tsv")
        assertEquals("日常回歸集應固定為 15 句", 15, rows.size)

        val failures = mutableListOf<String>()
        for (row in rows) {
            val actual = LedgerIntentParser.parse(
                input = row.input,
                catalog = LedgerIntentParser.defaultCatalog(),
                today = referenceToday,
            )
            val mismatch = findMismatch(row.expected, actual)
            if (mismatch != null) {
                failures.add("[${row.id}] 「${row.input}」 -> $mismatch")
            }
        }

        val passed = rows.size - failures.size
        println("P8-1a Regression Result: $passed / ${rows.size}")
        assertTrue(
            "日常回歸集應 100% 通過，失敗項目：\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    private fun loadTsv(resourcePath: String): List<EvalRow> {
        val stream = requireNotNull(javaClass.getResourceAsStream(resourcePath)) {
            "找不到測試資源檔 $resourcePath"
        }
        val lines = stream.bufferedReader(Charsets.UTF_8).use { it.readLines() }
            .filter { it.isNotBlank() }
        require(lines.size > 1) { "資源檔 $resourcePath 沒有資料列" }
        return lines.drop(1).map { line ->
            val cols = line.split('\t')
            require(cols.size == 3) { "TSV 格式錯誤：$line" }
            EvalRow(
                id = cols[0].trim(),
                input = cols[1],
                expected = json.decodeFromString(ExpectedParseSpec.serializer(), cols[2].trim()),
            )
        }
    }

    private fun findMismatch(expected: ExpectedParseSpec, actual: ParseResult): String? {
        val actualKind = when {
            actual.rejectionMessage != null -> "REJECTED"
            actual.draft is LedgerDraft.TradeDraft -> "TRADE"
            actual.draft is LedgerDraft.DividendDraft -> "DIVIDEND"
            actual.draft is LedgerDraft.CashFlowDraft -> "CASH_FLOW"
            else -> "NONE"
        }
        if (actualKind != expected.kind) {
            return "kind expected=${expected.kind} actual=$actualKind (missing=${actual.missingFields}, rej=${actual.rejectionMessage})"
        }
        if ((actual.rejectionMessage != null) != expected.rejected) {
            return "rejected expected=${expected.rejected} actual=${actual.rejectionMessage != null}"
        }
        if (expected.kind == "REJECTED") {
            return null
        }

        val actualMissing = actual.missingFields.map { it.name }.toSet()
        val expectedMissing = expected.missingFields.toSet()
        if (actualMissing != expectedMissing) {
            return "missingFields expected=$expectedMissing actual=$actualMissing"
        }

        val actualAmbiguous = actual.ambiguities.flatMap { it.candidates }.map { it.symbol }
        if (actualAmbiguous != expected.ambiguousSymbols) {
            return "ambiguousSymbols expected=${expected.ambiguousSymbols} actual=$actualAmbiguous"
        }

        when (val d = actual.draft) {
            is LedgerDraft.TradeDraft -> {
                if (d.stockSymbol != expected.stockSymbol) {
                    return "stockSymbol expected=${expected.stockSymbol} actual=${d.stockSymbol}"
                }
                if (d.tradeType?.name != expected.tradeType) {
                    return "tradeType expected=${expected.tradeType} actual=${d.tradeType?.name}"
                }
                if (!decimalEquals(expected.shares, d.shares)) {
                    return "shares expected=${expected.shares} actual=${d.shares?.toPlainString()}"
                }
                if (!decimalEquals(expected.price, d.price)) {
                    return "price expected=${expected.price} actual=${d.price?.toPlainString()}"
                }
                if (d.date?.toString() != expected.date) {
                    return "date expected=${expected.date} actual=${d.date}"
                }
                if (actual.needsLotCheck != expected.needsLotCheck) {
                    return "needsLotCheck expected=${expected.needsLotCheck} actual=${actual.needsLotCheck}"
                }
            }

            is LedgerDraft.DividendDraft -> {
                if (d.stockSymbol != expected.stockSymbol) {
                    return "stockSymbol expected=${expected.stockSymbol} actual=${d.stockSymbol}"
                }
                if (!decimalEquals(expected.cashPerShare, d.cashPerShare)) {
                    return "cashPerShare expected=${expected.cashPerShare} actual=${d.cashPerShare?.toPlainString()}"
                }
                if (!decimalEquals(expected.stockPerShare, d.stockPerShare)) {
                    return "stockPerShare expected=${expected.stockPerShare} actual=${d.stockPerShare?.toPlainString()}"
                }
                if (!decimalEquals(expected.heldShares, d.heldShares)) {
                    return "heldShares expected=${expected.heldShares} actual=${d.heldShares?.toPlainString()}"
                }
                if (d.exDate?.toString() != expected.date) {
                    return "exDate expected=${expected.date} actual=${d.exDate}"
                }
            }

            is LedgerDraft.CashFlowDraft -> {
                if (d.type?.name != expected.cashFlowType) {
                    return "cashFlowType expected=${expected.cashFlowType} actual=${d.type?.name}"
                }
                if (!decimalEquals(expected.amount, d.amount)) {
                    return "amount expected=${expected.amount} actual=${d.amount?.toPlainString()}"
                }
                if (d.date?.toString() != expected.date) {
                    return "date expected=${expected.date} actual=${d.date}"
                }
            }

            null -> {
                if (expected.kind != "NONE") {
                    return "draft is null but expected kind=${expected.kind}"
                }
            }
        }
        return null
    }

    private fun decimalEquals(expectedStr: String?, actual: BigDecimal?): Boolean {
        if (expectedStr == null && actual == null) return true
        if (expectedStr == null || actual == null) return false
        val expected = BigDecimal(expectedStr)
        return expected.compareTo(actual) == 0
    }
}
