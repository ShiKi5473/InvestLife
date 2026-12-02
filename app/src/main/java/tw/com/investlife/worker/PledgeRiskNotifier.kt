package tw.com.investlife.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import tw.com.investlife.R
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.domain.model.PledgeRiskLevel
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.PledgeRepository
import tw.com.investlife.domain.repository.StockQuoteRepository
import tw.com.investlife.domain.repository.StockSplitRepository
import tw.com.investlife.domain.usecase.CalculatePledgeStatusUseCase
import tw.com.investlife.util.runSuspendCatching
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 盤後報價同步完成後，檢查所有進行中之質押借款維持率與即將到期日並發送風險警示通知。
 */
@Singleton
class PledgeRiskNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val accountRepository: AccountRepository,
    private val pledgeRepository: PledgeRepository,
    private val stockQuoteRepository: StockQuoteRepository,
    private val stockSplitRepository: StockSplitRepository,
    private val calculatePledgeStatusUseCase: CalculatePledgeStatusUseCase,
) {
    suspend fun checkAndNotify(asOfDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE)) {
        runSuspendCatching {
            val activeLoans = pledgeRepository.getAllLoans()
                .filter { it.status == PledgeLoanStatus.ACTIVE }
            if (activeLoans.isEmpty()) return@runSuspendCatching

            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPermission) return@runSuspendCatching

            val notificationManager = NotificationManagerCompat.from(context)
            if (!notificationManager.areNotificationsEnabled()) return@runSuspendCatching

            ensureNotificationChannel()

            val accountsById = accountRepository.getAllAccounts().associateBy { it.id }
            val collateralsByLoan = pledgeRepository.getAllCollaterals().groupBy { it.loanId }
            val eventsByLoan = pledgeRepository.getAllEvents().groupBy { it.loanId }
            val collateralSymbols = activeLoans
                .flatMap { collateralsByLoan[it.id].orEmpty() }
                .map { it.stockSymbol.trim().uppercase() }
                .filter { it.isNotEmpty() }
                .distinct()
            val quotesBySymbol = stockQuoteRepository.getBySymbols(collateralSymbols)
                .associateBy { it.symbol.trim().uppercase() }
            val splits = stockSplitRepository.observeAllSplits().first()

            for (loan in activeLoans) {
                val summary = calculatePledgeStatusUseCase(
                    loan = loan,
                    collaterals = collateralsByLoan[loan.id].orEmpty(),
                    events = eventsByLoan[loan.id].orEmpty(),
                    quotesBySymbol = quotesBySymbol,
                    allSplits = splits,
                    asOfDate = asOfDate,
                )
                val accountName = accountsById[loan.accountId]?.name ?: "帳戶"
                val ratioText = summary.maintenanceRatioPercent?.toPlainString() ?: "--"
                val missingQuoteSuffix = if (summary.missingQuoteSymbols.isNotEmpty()) {
                    "（${context.getString(R.string.pledge_missing_quotes_subtitle, summary.missingQuoteSymbols.joinToString("、"))}）"
                } else {
                    ""
                }

                when (summary.riskLevel) {
                    PledgeRiskLevel.CALL -> postNotification(
                        notificationId = BASE_RATIO_NOTIFICATION_ID + loan.id.toInt(),
                        title = "質押追繳警示：$accountName · ${loan.lender}",
                        body = "目前擔保維持率 $ratioText%，已低於追繳線 ${loan.callRatio.toPlainString()}%，請儘速補繳擔保品或償還本金。$missingQuoteSuffix",
                    )

                    PledgeRiskLevel.WARNING -> postNotification(
                        notificationId = BASE_RATIO_NOTIFICATION_ID + loan.id.toInt(),
                        title = "質押警戒預警：$accountName · ${loan.lender}",
                        body = "目前擔保維持率 $ratioText%，已低於警戒線 ${loan.warningRatio.toPlainString()}%，請留意後續波動。$missingQuoteSuffix",
                    )

                    PledgeRiskLevel.SAFE -> Unit
                }

                val days = summary.daysToMaturity
                if (days != null && days <= 7L) {
                    val overdueDays = -days
                    postNotification(
                        notificationId = BASE_MATURITY_NOTIFICATION_ID + loan.id.toInt(),
                        title = if (days < 0L) {
                            "質押借款已逾期：$accountName · ${loan.lender}"
                        } else {
                            "質押借款即將到期：$accountName · ${loan.lender}"
                        },
                        body = if (days < 0L) {
                            "已於 ${loan.maturityDate} 到期（已逾期 $overdueDays 天），未償本金 NT$ ${summary.outstandingPrincipal.toPlainString()}。"
                        } else {
                            "將於 ${loan.maturityDate}（剩餘 $days 天）到期，未償本金 NT$ ${summary.outstandingPrincipal.toPlainString()}。"
                        },
                    )
                }
            }
        }
    }

    private fun ensureNotificationChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "質押維持率與到期提醒",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "於擔保維持率低於警戒／追繳線或借款到期前 7 天發送通知"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun postNotification(notificationId: Int, title: String, body: String) {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }

    companion object {
        const val CHANNEL_ID = "investlife_pledge_channel"
        private const val BASE_RATIO_NOTIFICATION_ID = 20_000
        private const val BASE_MATURITY_NOTIFICATION_ID = 30_000
    }
}
