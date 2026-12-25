package tw.com.investlife.ui.account.detail.tabs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HoldingReorderTest {

    private val order = listOf("0050", "2330", "2454")
    private val extents = mapOf("0050" to 100f, "2330" to 300f, "2454" to 100f)

    @Test
    fun `stays in place until half of the neighbour is crossed`() {
        assertNull(reorderStep(order, "0050", 150f, extents::get))
        assertNull(reorderStep(order, "0050", 0f, extents::get))
    }

    @Test
    fun `swaps by the real height of an expanded neighbour`() {
        assertEquals(
            ReorderStep(listOf("2330", "0050", "2454"), -140f),
            reorderStep(order, "0050", 160f, extents::get),
        )
        assertEquals(
            ReorderStep(listOf("0050", "2454", "2330"), 140f),
            reorderStep(order, "2454", -160f, extents::get),
        )
    }

    @Test
    fun `does not swap back right after a swap`() {
        val step = requireNotNull(reorderStep(order, "0050", 160f, extents::get))
        assertNull(reorderStep(step.order, "0050", step.offsetY, extents::get))
    }

    @Test
    fun `ignores list edges, unknown items and neighbours that are not laid out`() {
        assertNull(reorderStep(order, "0050", -500f, extents::get))
        assertNull(reorderStep(order, "2454", 500f, extents::get))
        assertNull(reorderStep(order, "9999", 500f, extents::get))
        assertNull(reorderStep(order, "0050", 500f) { null })
    }
}
