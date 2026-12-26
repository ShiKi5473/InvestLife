package tw.com.investlife.ui.account.detail.tabs

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.unit.dp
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

/**
 * 換位後卡片若完全落在可視範圍外，LazyColumn 會回收它並中斷拖曳，因此這種換位要略過。
 * [firstOffset] 是第一張可見卡片的位置；沒有排版的卡片 [extentOf] 回傳 null，不佔高度。
 */
internal fun isSlotVisible(
    order: List<String>,
    dragged: String,
    firstOffset: Float,
    viewport: ClosedFloatingPointRange<Float>,
    extentOf: (String) -> Float?,
): Boolean {
    val extent = extentOf(dragged) ?: return false
    val top = firstOffset + order.takeWhile { it != dragged }.sumOf { (extentOf(it) ?: 0f).toDouble() }.toFloat()
    return top < viewport.endInclusive && top + extent > viewport.start
}

/** 卡片拖到清單上下緣 [edge] 以內時每個畫格要捲動的距離（往下為正），越靠近邊緣越快。 */
internal fun edgeScrollStep(
    top: Float,
    bottom: Float,
    viewport: ClosedFloatingPointRange<Float>,
    edge: Float,
    maxStep: Float,
): Float {
    val beyondTop = (viewport.start + edge - top).coerceIn(0f, edge)
    val beyondBottom = (bottom - (viewport.endInclusive - edge)).coerceIn(0f, edge)
    return when {
        beyondTop > 0f && beyondBottom > 0f -> 0f
        else -> (beyondBottom - beyondTop) / edge * maxStep
    }
}

/** 庫存長按拖曳排序。拖曳期間只改本機順序，放手後才一次寫回；報價更新不會打斷拖曳。 */
@Stable
internal class HoldingReorderState(
    private val listState: LazyListState,
    private val itemSpacingPx: Float,
    private val scrollEdgePx: Float,
    private val haptic: HapticFeedback,
    private val onPersist: (List<String>) -> Unit,
) {
    var draggingSymbol by mutableStateOf<String?>(null)
        private set
    var dragOffsetY by mutableFloatStateOf(0f)
        private set
    private var localOrder by mutableStateOf<List<String>?>(null)
    private var sourceOrder: List<String> = emptyList()
    private var totalDragY = 0f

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
        if (draggingSymbol != null) return
        draggingSymbol = symbol
        dragOffsetY = 0f
        totalDragY = 0f
        localOrder = localOrder ?: sourceOrder
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun drag(deltaY: Float) {
        dragOffsetY += deltaY
        totalDragY += deltaY
        settle()
    }

    /** 每個畫格呼叫一次：卡片停在上下緣時帶著清單捲動，畫面外的位置才拖得到。 */
    suspend fun autoScroll() {
        val item = layoutOf(draggingSymbol ?: return) ?: return
        val top = item.offset + dragOffsetY
        val step = edgeScrollStep(top, top + item.size, viewport(), scrollEdgePx, maxStep = scrollEdgePx / 6)
        // 長按當下就在邊緣的卡片，要往該方向移動後才開始捲動
        if (step * totalDragY <= 0f) return
        dragOffsetY += listState.scrollBy(step)
        settle()
    }

    private fun settle() {
        val symbol = draggingSymbol ?: return
        while (true) {
            val step = reorderStep(localOrder ?: return, symbol, dragOffsetY, ::extentOf) ?: return
            val firstOffset = listState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.key in holdingKeys(step.order) }?.offset?.toFloat() ?: return
            if (!isSlotVisible(step.order, symbol, firstOffset, viewport(), ::extentOf)) return
            keepScrollPosition()
            localOrder = step.order
            dragOffsetY = step.offsetY
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun end(symbol: String) {
        if (draggingSymbol != symbol) return
        draggingSymbol = null
        dragOffsetY = 0f
        val order = localOrder ?: return
        if (order == sourceOrder) localOrder = null else onPersist(order)
    }

    /** 只有拖曳中的卡片能取消；其他卡片捲出畫面被回收時也會觸發取消。 */
    fun cancel(symbol: String) {
        if (draggingSymbol != symbol) return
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

    private fun holdingKeys(symbols: List<String>): Set<String> = symbols.mapTo(HashSet(), ::holdingItemKey)

    private fun layoutOf(symbol: String): LazyListItemInfo? =
        listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == holdingItemKey(symbol) }

    private fun extentOf(symbol: String): Float? = layoutOf(symbol)?.let { it.size + itemSpacingPx }

    private fun viewport(): ClosedFloatingPointRange<Float> =
        with(listState.layoutInfo) { viewportStartOffset.toFloat()..viewportEndOffset.toFloat() }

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
    val density = LocalDensity.current
    val itemSpacingPx = with(density) { itemSpacing.toPx() }
    val scrollEdgePx = with(density) { 72.dp.toPx() }
    val currentOnPersist by rememberUpdatedState(onPersist)
    val state = remember(listState, itemSpacingPx, haptic) {
        HoldingReorderState(listState, itemSpacingPx, scrollEdgePx, haptic) { currentOnPersist(it) }
    }
    LaunchedEffect(state, state.draggingSymbol) {
        while (state.draggingSymbol != null) {
            withFrameNanos {}
            state.autoScroll()
        }
    }
    return state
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
                    if (state.draggingSymbol == symbol) state.drag(amount.y)
                },
                onDragEnd = { state.end(symbol) },
                onDragCancel = { state.cancel(symbol) },
            )
        }
}
