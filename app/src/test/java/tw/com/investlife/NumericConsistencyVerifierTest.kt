package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.ai.NumericConsistencyVerifier
import tw.com.investlife.domain.ai.NumericTraceReason
import tw.com.investlife.domain.ai.NumericVerificationResult
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import java.math.BigDecimal
import java.time.LocalDate

class NumericConsistencyVerifierTest {

    @Test
    fun verifyLedgerDrafts_exactAndLotConversion_succeeds() {
        val draft = LedgerDraft.TradeDraft(
            stockSymbol = "2330",
            tradeType = TradeType.BUY_CASH,
            shares = BigDecimal("500"),
            price = BigDecimal("1045"),
            date = LocalDate.of(2026, 12, 2),
        )
        val result = NumericConsistencyVerifier.verifyLedgerDrafts(
            rawInput = "今天早盤逢低撿了半張台積電，價格1045",
            drafts = listOf(draft),
        )
        assertTrue(result is NumericVerificationResult.Verified)
        val verified = result as NumericVerificationResult.Verified
        assertEquals(
            NumericTraceReason.LOT_TO_SHARES_X1000,
            verified.traces.first { it.fieldName == "shares" }.reason,
        )
        assertEquals(
            NumericTraceReason.EXACT_MATCH,
            verified.traces.first { it.fieldName == "price" }.reason,
        )
    }

    @Test
    fun verifyLedgerDrafts_spokenChineseAndLotTypo_succeeds() {
        val draft = LedgerDraft.TradeDraft(
            stockSymbol = "2603",
            tradeType = TradeType.SELL_SHORT,
            shares = BigDecimal("2000"),
            price = BigDecimal("210"),
            date = LocalDate.of(2026, 11, 30),
        )
        val result = NumericConsistencyVerifier.verifyLedgerDrafts(
            rawInput = "前天溶券放空常榮兩章成交價二一零",
            drafts = listOf(draft),
        )
        assertTrue(result is NumericVerificationResult.Verified)
    }

    @Test
    fun verifyLedgerDrafts_derivedUnitPriceFromTotal_marksUserReview() {
        val draft = LedgerDraft.TradeDraft(
            stockSymbol = "2330",
            tradeType = TradeType.BUY_CASH,
            shares = BigDecimal("500"),
            price = BigDecimal("1050"),
            date = LocalDate.of(2026, 12, 2),
        )
        val result = NumericConsistencyVerifier.verifyLedgerDrafts(
            rawInput = "今天花了525000元承接500股台積電",
            drafts = listOf(draft),
        )
        assertTrue(result is NumericVerificationResult.Verified)
        val verified = result as NumericVerificationResult.Verified
        val priceTrace = verified.traces.first { it.fieldName == "price" }
        assertEquals(NumericTraceReason.DERIVED_PRICE_TOTAL_DIV_SHARES, priceTrace.reason)
        assertTrue(priceTrace.requiresUserReview)
        assertTrue(verified.warnings.isNotEmpty())
    }

    @Test
    fun verifyLedgerDrafts_ocrZeroCorrection_gatedByFlag() {
        val draft = LedgerDraft.TradeDraft(
            stockSymbol = "00631L",
            tradeType = TradeType.BUY_CASH,
            shares = BigDecimal("1000"),
            price = BigDecimal("235.5"),
            date = LocalDate.of(2026, 11, 27),
        )
        val input = "日期: 115/11/27\nO0631L 元大台灣5O正2\n買進 現股 1,OOO股 成交價 235.5O"

        val rejectedWithoutFlag = NumericConsistencyVerifier.verifyLedgerDrafts(
            rawInput = input,
            drafts = listOf(draft),
            allowOcrZeroCorrection = false,
        )
        assertTrue(rejectedWithoutFlag is NumericVerificationResult.Rejected)

        val verifiedWithFlag = NumericConsistencyVerifier.verifyLedgerDrafts(
            rawInput = input,
            drafts = listOf(draft),
            allowOcrZeroCorrection = true,
        )
        assertTrue(verifiedWithFlag is NumericVerificationResult.Verified)
        assertTrue((verifiedWithFlag as NumericVerificationResult.Verified).traces.any {
            it.reason == NumericTraceReason.OCR_ZERO_NORMALIZED && it.requiresUserReview
        })
    }

    @Test
    fun verifyLedgerDrafts_hallucinatedPrice_failsClosed() {
        val draft = LedgerDraft.TradeDraft(
            stockSymbol = "2330",
            tradeType = TradeType.BUY_CASH,
            shares = BigDecimal("1000"),
            price = BigDecimal("999"),
            date = LocalDate.of(2026, 12, 2),
        )
        val result = NumericConsistencyVerifier.verifyLedgerDrafts(
            rawInput = "今天買了一張台積電價格1050",
            drafts = listOf(draft),
        )
        assertTrue(result is NumericVerificationResult.Rejected)
        val rejected = result as NumericVerificationResult.Rejected
        assertEquals(1, rejected.ungrounded.size)
        assertEquals("price", rejected.ungrounded.first().fieldName)
        assertEquals(0, BigDecimal("999").compareTo(rejected.ungrounded.first().value))
    }

    @Test
    fun verifyLedgerDrafts_cashFlowChineseTenThousand_succeeds() {
        val draft = LedgerDraft.CashFlowDraft(
            type = CashFlowType.ADD_CAPITAL,
            amount = BigDecimal("80000"),
            date = LocalDate.of(2026, 12, 2),
        )
        val result = NumericConsistencyVerifier.verifyLedgerDrafts(
            rawInput = "剛剛從薪轉戶匯了8萬塊到證券交割戶準備買股",
            drafts = listOf(draft),
        )
        assertTrue(result is NumericVerificationResult.Verified)
    }

    @Test
    fun verifyFactsNarrative_allowsExactAndRoundingTolerance_rejectsFabricatedNumbers() {
        val factsNumbers = setOf(
            BigDecimal("72.00"),
            BigDecimal("142.54"),
            BigDecimal("130"),
            BigDecimal("8.77"),
            BigDecimal("1.95"),
        )
        val validNarrative = """
            1. 槓桿比率為 72%，實質曝險 1.95 倍。
            2. 質押維持率為 142.5%（追繳線 130%），再跌 8.77% 將觸及追繳。
        """.trimIndent()
        assertTrue(
            NumericConsistencyVerifier.verifyFactsNarrative(
                factsNumbers = factsNumbers,
                narrativeText = validNarrative,
            ) is NumericVerificationResult.Verified,
        )

        val hallucinatedNarrative = "目前槓桿比率為 72%，建議現金留存至少 500000 元。"
        val rejected = NumericConsistencyVerifier.verifyFactsNarrative(
            factsNumbers = factsNumbers,
            narrativeText = hallucinatedNarrative,
        )
        assertTrue(rejected is NumericVerificationResult.Rejected)
        assertEquals(0, BigDecimal("500000").compareTo((rejected as NumericVerificationResult.Rejected).ungrounded.first().value))
    }
}
