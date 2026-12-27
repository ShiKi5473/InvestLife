package tw.com.investlife.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import tw.com.investlife.R
import java.math.BigDecimal
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** 通知頻道；[id] 已存在於使用者裝置上，不可更改 */
enum class AppNotificationChannel(
    val id: String,
    @param:StringRes val nameRes: Int,
    @param:StringRes val descriptionRes: Int,
    val importance: Int,
) {
    DIVIDEND(
        id = "investlife_dividend_channel",
        nameRes = R.string.dividend_notify_channel_name,
        descriptionRes = R.string.dividend_notify_channel_desc,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
    ),
    MAINTENANCE_RISK(
        id = "investlife_pledge_channel",
        nameRes = R.string.pledge_notify_channel_name,
        descriptionRes = R.string.pledge_notify_channel_desc,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    RECURRING(
        id = "investlife_recurring_channel",
        nameRes = R.string.recurring_notify_channel_name,
        descriptionRes = R.string.recurring_notify_channel_desc,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
    ),
}

internal fun BigDecimal.toNotificationAmount(): String = String.format(Locale.US, "%,.0f", this)

/**
 * 通知 ID 的分配。同一個 ID 的新通知會取代舊的，因此各類通知的範圍不可重疊。
 */
object NotificationIds {
    const val EX_DIVIDEND_TODAY = 1001
    const val EX_DIVIDEND_NEXT_TRADING_DAY = 1002
    const val DIVIDEND_PAY_TODAY = 1003

    private const val RANGE_SIZE = 10_000
    private const val PLEDGE_RATIO_BASE = 20_000
    private const val PLEDGE_MATURITY_BASE = 30_000
    private const val MARGIN_RATIO_BASE = 40_000
    private const val RECURRING_BASE = 1_000_000
    private const val RECURRING_DAYS_PER_SCHEDULE = 1_000

    fun pledgeRatio(loanId: Long): Int = PLEDGE_RATIO_BASE + offset(loanId)

    fun pledgeMaturity(loanId: Long): Int = PLEDGE_MATURITY_BASE + offset(loanId)

    fun marginRatio(accountId: Long): Int = MARGIN_RATIO_BASE + offset(accountId)

    /** 同一排程不同期別各自保留一則，重複處理同一期則取代 */
    fun recurring(scheduleId: Long, dueEpochDay: Long): Int =
        RECURRING_BASE + offset(scheduleId) * RECURRING_DAYS_PER_SCHEDULE +
            Math.floorMod(dueEpochDay, RECURRING_DAYS_PER_SCHEDULE)

    private fun offset(id: Long): Int = Math.floorMod(id, RANGE_SIZE)
}

/** 發送本地通知；未授權時略過，點擊後開啟 App。 */
@Singleton
class NotificationPoster @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    /** 未授予通知權限時同樣回傳 false */
    fun canPost(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun post(channel: AppNotificationChannel, notificationId: Int, title: String, body: String) {
        // 權限檢查直接寫在這裡，Lint 才能確認 notify 之前已檢查
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        // 重複建立同一頻道只會更新名稱與說明，不影響使用者的設定
        manager.createNotificationChannel(
            NotificationChannel(channel.id, context.getString(channel.nameRes), channel.importance).apply {
                description = context.getString(channel.descriptionRes)
            },
        )
        val notification = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        manager.notify(notificationId, notification)
    }

    /** 與從桌面開啟相同：App 已在背景時回到原本的畫面，不會重新開始 */
    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        // 只取元件名稱：直接用 getLaunchIntentForPackage 會多帶 package，系統會視為不同的意圖而再開一個畫面
        Intent.makeMainActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)?.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )
}
