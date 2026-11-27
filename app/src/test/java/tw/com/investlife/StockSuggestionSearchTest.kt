package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.com.investlife.domain.model.TwStockCatalog
import tw.com.investlife.domain.model.TwStockSeed

class StockSuggestionSearchTest {

    private data class Candidate(
        val symbol: String,
        val name: String,
        val held: Boolean = false,
        val recent: Boolean = false,
    )

    private val sampleItems = listOf(
        Candidate("0050", "元大台灣50"),
        Candidate("006208", "富邦台50"),
        Candidate("00631L", "元大台灣50正2", held = true),
        Candidate("00670L", "富邦NASDAQ正2", held = true),
        Candidate("00675L", "富邦臺灣加權正2", recent = true),
        Candidate("00685L", "群益臺灣加權正2", held = true),
        Candidate("2330", "台積電"),
        Candidate("2337", "旺宏"),
        Candidate("2338", "光罩"),
    )

    @Test
    fun `blank query returns empty list`() {
        val result = TwStockCatalog.search(
            query = "   ",
            items = sampleItems,
            symbolOf = { it.symbol },
            nameOf = { it.name },
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun `partial prefix ranks exact match then held prefix before others`() {
        val by233 = TwStockCatalog.search(
            query = "233",
            items = sampleItems,
            symbolOf = { it.symbol },
            nameOf = { it.name },
        )
        assertEquals(listOf("2330", "2337", "2338"), by233.map { it.symbol })

        val by006 = TwStockCatalog.search(
            query = "006",
            items = sampleItems,
            symbolOf = { it.symbol },
            nameOf = { it.name },
            isHeld = { it.held },
            isRecent = { it.recent },
        )
        // Held 006* symbols rank first, then recent 00675L, then unheld 006208
        assertEquals(
            listOf("00631L", "00670L", "00685L", "00675L", "006208"),
            by006.map { it.symbol },
        )
    }

    @Test
    fun `substring symbol query matches leveraged ETFs like 685`() {
        val result = TwStockCatalog.search(
            query = "685",
            items = sampleItems,
            symbolOf = { it.symbol },
            nameOf = { it.name },
            isHeld = { it.held },
        )
        assertEquals(listOf("00685L"), result.map { it.symbol })
    }

    @Test
    fun `chinese name query matches prefix and contains`() {
        val byPrefix = TwStockCatalog.search(
            query = "台積",
            items = sampleItems,
            symbolOf = { it.symbol },
            nameOf = { it.name },
        )
        assertEquals(listOf("2330"), byPrefix.map { it.symbol })

        val byLeveraged = TwStockCatalog.search(
            query = "正2",
            items = sampleItems,
            symbolOf = { it.symbol },
            nameOf = { it.name },
            isHeld = { it.held },
            isRecent = { it.recent },
        )
        assertEquals(
            listOf("00631L", "00670L", "00685L", "00675L"),
            byLeveraged.map { it.symbol },
        )
    }

    @Test
    fun `built-in seeds contain core ETFs and blue chips without duplicates`() {
        val symbols = TwStockCatalog.seeds.map(TwStockSeed::symbol)
        assertEquals(symbols.distinct().size, symbols.size)
        assertTrue("2330" in symbols)
        assertTrue("0050" in symbols)
        assertTrue("00631L" in symbols)
        assertTrue("00685L" in symbols)
    }
}
