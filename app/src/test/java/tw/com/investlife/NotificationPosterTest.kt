package tw.com.investlife

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import tw.com.investlife.worker.AppNotificationChannel
import tw.com.investlife.worker.NotificationPoster

@RunWith(AndroidJUnit4::class)
class NotificationPosterTest {

    /** 意圖要和從桌面開啟時相同，否則 App 已在背景時會再開一個畫面 */
    @Test
    fun tappingNotification_opensAppLikeTheLauncherDoes() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        NotificationPoster(app).post(AppNotificationChannel.DIVIDEND, notificationId = 1, title = "標題", body = "內容")

        val notification = app.getSystemService(NotificationManager::class.java).activeNotifications.single().notification
        val intent = shadowOf(notification.contentIntent).savedIntent
        assertEquals(".MainActivity", intent.component?.shortClassName)
        assertEquals(Intent.ACTION_MAIN, intent.action)
        assertEquals(setOf(Intent.CATEGORY_LAUNCHER), intent.categories)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, intent.flags)
        assertNull(intent.`package`)
    }
}
