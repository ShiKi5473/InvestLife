package tw.com.investlife.security

import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector

/**
 * 上鎖期間隱藏 Activity 主視窗以外的視窗（表單、對話框、選單），解鎖後原樣恢復。
 * 這些視窗疊在主視窗之上，只遮蔽主視窗蓋不住它們。
 */
class SecondaryWindowHider {
    private val hiddenViews = mutableListOf<View>()

    /** 可重複呼叫，以隱藏上鎖後才出現的視窗 */
    fun hide() {
        WindowInspector.getGlobalWindowViews()
            .filter { it.visibility == View.VISIBLE && !it.isActivityMainWindow() }
            .forEach {
                it.visibility = View.INVISIBLE
                hiddenViews += it
            }
    }

    fun restore() {
        hiddenViews.forEach { it.visibility = View.VISIBLE }
        hiddenViews.clear()
    }

    /** 只有 Activity 的主視窗使用此類型；同一程序若有多個 Activity，也不能隱藏彼此的主視窗 */
    private fun View.isActivityMainWindow(): Boolean =
        (layoutParams as? WindowManager.LayoutParams)?.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION
}
