package tw.com.investlife.ui.account.detail.tabs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `slot outside the viewport is rejected`() {
        val moved = listOf("2330", "0050", "2454")
        assertFalse(isSlotVisible(moved, "0050", 0f, 0f..300f, extents::get))
        assertTrue(isSlotVisible(moved, "0050", 0f, 0f..301f, extents::get))
        // 往上換到被捲掉大半的高卡片前面
        assertFalse(isSlotVisible(order, "0050", -100f, 0f..600f, extents::get))
        assertTrue(isSlotVisible(order, "0050", -99f, 0f..600f, extents::get))
        assertFalse(isSlotVisible(order, "0050", 0f, 0f..600f) { null })
    }

    @Test
    fun `scrolls towards the edge the card is held at`() {
        val viewport = 0f..1000f
        assertEquals(0f, edgeScrollStep(300f, 500f, viewport, edge = 100f, maxStep = 10f), 0f)
        assertEquals(5f, edgeScrollStep(750f, 950f, viewport, edge = 100f, maxStep = 10f), 0.001f)
        assertEquals(10f, edgeScrollStep(1100f, 1300f, viewport, edge = 100f, maxStep = 10f), 0.001f)
        assertEquals(-10f, edgeScrollStep(-50f, 150f, viewport, edge = 100f, maxStep = 10f), 0.001f)
        assertEquals(0f, edgeScrollStep(-50f, 1100f, viewport, edge = 100f, maxStep = 10f), 0f)
    }
}
