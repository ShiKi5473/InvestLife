package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import tw.com.investlife.R
import tw.com.investlife.ui.account.detail.InventoryHoldingUiModel
import kotlin.math.abs

internal fun holdingItemKey(symbol: String) = "holding_$symbol"

/** 一次換位的結果：新順序，以及換位後手指相對於卡片新位置的位移。 */
internal data class ReorderStep(val order: List<String>, val offsetY: Float)

/**
 * 拖曳中的卡片越過相鄰卡片一半時換位，否則回傳 null。
 * [extentOf] 是相鄰卡片實際佔用的高度（含間距）；展開的卡片較高，不能用固定值。
 */
internal fun reorderStep(
    order: List<String>,
    dragged: String,
    offsetY: Float,
    extentOf: (String) -> Float?,
): ReorderStep? {
    val index = order.indexOf(dragged)
    if (index < 0 || offsetY == 0f) return null
    val direction = if (offsetY > 0f) 1 else -1
    val neighbor = order.getOrNull(index + direction) ?: return null
    val extent = extentOf(neighbor) ?: return null
    if (abs(offsetY) <= extent / 2) return null
    val moved = order.toMutableList().apply {
        removeAt(index)
        add(index + direction, dragged)
    }
    return ReorderStep(moved, offsetY - direction * extent)
}

/** 庫存長按拖曳排序。拖曳期間只改本機順序，放手後才一次寫回；報價更新不會打斷拖曳。 */
@Stable
internal class HoldingReorderState(
    private val listState: LazyListState,
    private val itemSpacingPx: Float,
    private val haptic: HapticFeedback,
    private val onPersist: (List<String>) -> Unit,
) {
    var draggingSymbol by mutableStateOf<String?>(null)
        private set
    var dragOffsetY by mutableFloatStateOf(0f)
        private set
    private var localOrder by mutableStateOf<List<String>?>(null)
    private var sourceOrder: List<String> = emptyList()

    fun arrange(holdings: List<InventoryHoldingUiModel>): List<InventoryHoldingUiModel> {
        val order = localOrder ?: return holdings
        val rank = order.withIndex().associate { it.value to it.index }
        return holdings.sortedBy { rank[it.stockSymbol] ?: Int.MAX_VALUE }
    }

    fun onHoldingsChanged(symbols: List<String>) {
        sourceOrder = symbols
        if (draggingSymbol == null) localOrder = null
    }

    fun start(symbol: String) {
        draggingSymbol = symbol
        dragOffsetY = 0f
        localOrder = localOrder ?: sourceOrder
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun drag(deltaY: Float) {
        val symbol = draggingSymbol ?: return
        dragOffsetY += deltaY
        while (true) {
            val step = reorderStep(localOrder ?: return, symbol, dragOffsetY, ::extentOf) ?: return
            keepScrollPosition()
            localOrder = step.order
            dragOffsetY = step.offsetY
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun end() {
        draggingSymbol = null
        dragOffsetY = 0f
        val order = localOrder ?: return
        if (order == sourceOrder) localOrder = null else onPersist(order)
    }

    fun cancel() {
        draggingSymbol = null
        dragOffsetY = 0f
        localOrder = null
    }

    /** 供報讀軟體使用者不拖曳也能調整順序。 */
    fun moveBy(symbol: String, direction: Int): Boolean {
        val order = localOrder ?: sourceOrder
        val index = order.indexOf(symbol)
        val target = index + direction
        if (index < 0 || target !in order.indices) return false
        val moved = order.toMutableList().apply { add(target, removeAt(index)) }
        localOrder = moved
        onPersist(moved)
        return true
    }

    private fun extentOf(symbol: String): Float? =
        listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.key == holdingItemKey(symbol) }
            ?.let { it.size + itemSpacingPx }

    /** LazyColumn 會跟著第一個可見項目捲動；換位時固定目前位置，避免整個清單跳動。 */
    private fun keepScrollPosition() {
        listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
    }
}

@Composable
internal fun rememberHoldingReorderState(
    listState: LazyListState,
    itemSpacing: Dp,
    onPersist: (List<String>) -> Unit,
): HoldingReorderState {
    val haptic = LocalHapticFeedback.current
    val itemSpacingPx = with(LocalDensity.current) { itemSpacing.toPx() }
    val currentOnPersist by rememberUpdatedState(onPersist)
    return remember(listState, itemSpacingPx, haptic) {
        HoldingReorderState(listState, itemSpacingPx, haptic) { currentOnPersist(it) }
    }
}

internal fun Modifier.reorderable(state: HoldingReorderState, symbol: String): Modifier = composed {
    val moveUp = stringResource(R.string.inventory_move_up)
    val moveDown = stringResource(R.string.inventory_move_down)
    val isDragging = state.draggingSymbol == symbol
    zIndex(if (isDragging) 1f else 0f)
        .graphicsLayer {
            translationY = if (isDragging) state.dragOffsetY else 0f
            scaleX = if (isDragging) 1.02f else 1f
            scaleY = if (isDragging) 1.02f else 1f
        }
        .semantics {
            customActions = listOf(
                CustomAccessibilityAction(moveUp) { state.moveBy(symbol, -1) },
                CustomAccessibilityAction(moveDown) { state.moveBy(symbol, 1) },
            )
        }
        .pointerInput(state, symbol) {
            detectDragGesturesAfterLongPress(
                onDragStart = { state.start(symbol) },
                onDrag = { change, amount ->
                    change.consume()
                    state.drag(amount.y)
                },
                onDragEnd = state::end,
                onDragCancel = state::cancel,
            )
        }
}
