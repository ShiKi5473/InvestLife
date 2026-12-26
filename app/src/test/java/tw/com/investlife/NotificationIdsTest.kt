package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.worker.NotificationIds

class NotificationIdsTest {

    @Test
    fun differentKindsOfNotifications_neverShareAnId() {
        val recordIds = listOf(1L, 2L, 7L, 500L, 9_999L)
        val dueDays = (20_800L..20_830L).toList()
        val ids = listOf(
            NotificationIds.EX_DIVIDEND_TODAY,
            NotificationIds.EX_DIVIDEND_NEXT_TRADING_DAY,
            NotificationIds.DIVIDEND_PAY_TODAY,
        ) + recordIds.flatMap { id ->
            listOf(NotificationIds.pledgeRatio(id), NotificationIds.pledgeMaturity(id), NotificationIds.marginRatio(id)) +
                dueDays.map { NotificationIds.recurring(id, it) }
        }

        assertEquals(ids.size, ids.toSet().size)
    }
}
