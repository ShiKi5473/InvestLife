package tw.com.investlife.domain.repository

import java.time.LocalDate

/** 檢查質押與融資融券的維持率，風險過高時通知使用者 */
interface PledgeRiskNotificationDispatcher {
    suspend fun checkAndNotify(asOfDate: LocalDate)
}
