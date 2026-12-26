package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.model.LedgerDraft
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.ocr.StatementImportCandidate
import tw.com.investlife.domain.ocr.StatementImportParseOutcome
import tw.com.investlife.domain.ocr.StatementParseSource
import tw.com.investlife.ui.account.detail.StatementImportUiState
import java.math.BigDecimal
import java.time.LocalDate

class StatementImportUiStateTest {

    private fun candidate(id: String, symbol: String, duplicate: Boolean = false, selected: Boolean = true) =
        StatementImportCandidate(
            id = id,
            draft = LedgerDraft.TradeDraft(
                stockSymbol = symbol,
                tradeType = TradeType.BUY_CASH,
                shares = BigDecimal("1000"),
                price = BigDecimal("50"),
                date = LocalDate.of(2026, 12, 1),
            ),
            isSuspectedDuplicate = duplicate,
            selected = selected,
        )

    private fun state(vararg candidates: StatementImportCandidate) = StatementImportUiState(
        outcome = StatementImportParseOutcome(
            rawOcrText = "x",
            source = StatementParseSource.RULE_BASED,
            candidates = candidates.toList(),
        ),
    )

    private fun StatementImportUiState.selectedIds() =
        outcome!!.candidates.filter { it.selected }.map { it.id }

    @Test
    fun recordedCandidate_isUnselected_andCannotBeSelectedAgain() {
        val recorded = state(candidate("a", "2330"), candidate("b", "2317")).withCandidateRecorded("a")

        assertEquals(listOf("b"), recorded.selectedIds())
        assertTrue("a" in recorded.recordedCandidateIds)
        assertEquals(listOf("b"), recorded.withCandidateToggled("a").selectedIds())
        assertEquals(emptyList<String>(), recorded.withCandidateToggled("b").selectedIds())
    }

    @Test
    fun itemRecordedAfterScan_isUnselectedAndExplained() {
        val rechecked = state(candidate("a", "2330"), candidate("b", "2317"))
            .withNewDuplicatesUnselected { draft ->
                "已存在".takeIf { (draft as LedgerDraft.TradeDraft).stockSymbol == "2330" }
            }!!

        assertEquals(listOf("b"), rechecked.selectedIds())
        val flagged = rechecked.outcome!!.candidates.first { it.id == "a" }
        assertTrue(flagged.isSuspectedDuplicate)
        assertEquals("已存在", flagged.duplicateHint)
        assertTrue(rechecked.errorMessage!!.contains("1 筆"))
        assertFalse(rechecked.outcome!!.candidates.first { it.id == "b" }.isSuspectedDuplicate)
    }

    @Test
    fun duplicatesTheUserSelectedOnPurpose_orDidNotSelect_doNotBlockImport() {
        val state = state(
            candidate("known", "2330", duplicate = true),
            candidate("unselected", "2317", selected = false),
        )

        assertNull(state.withNewDuplicatesUnselected { "已存在" })
    }
}
