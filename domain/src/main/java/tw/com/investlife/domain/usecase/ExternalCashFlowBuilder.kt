package tw.com.investlife.domain.usecase

import tw.com.investlife.domain.math.DatedCashFlow
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CashFlowType
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanFundSource
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.PledgeLoanEventType
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 單筆外部現金流（[investorSignedAmount] 沿用 XirrCalculator 慣例：投資人投入為負、領回為正）。
 */
data class AccountExternalFlow(
    val accountId: Long,
    val date: LocalDate,
    val investorSignedAmount: BigDecimal,
) {
    /** 投資組合視角的淨流入（投入／增加投資為正、領回為負），供 TWR 計算使用。 */
    val portfolioInflowAmount: BigDecimal
        get() = investorSignedAmount.negate()

    fun toDatedCashFlow(): DatedCashFlow =
        DatedCashFlow(date = date, amount = investorSignedAmount)
}

/**
 * 統一產生 XIRR 與 TWR 使用的外部現金流清單：
 * - 期初本金（投入）
 * - 四種資金異動（ADD_CAPITAL／REPLENISH 為投入，WITHDRAW_CAPITAL／WITHDRAW_PROFIT 為領回）
 * - 不入帳戶現金（`affectsAccountCash == false`）的質押撥款 DRAW（視為領回）與還本 REPAY（視為投入）
 * - INTEREST 與 FEE 兩邊皆不計入
 */
object ExternalCashFlowBuilder {

    fun buildForAccount(
        account: Account,
        cashFlows: List<CashFlow>,
        pledgeEvents: List<PledgeLoanEvent>,
        accountLoanIds: Set<Long>? = null,
        creditLoans: List<CreditLoan> = emptyList(),
        creditPayments: List<CreditLoanPayment> = emptyList(),
    ): List<AccountExternalFlow> = buildList {
        if (account.initialCapital.signum() != 0) {
            add(
                AccountExternalFlow(
                    accountId = account.id,
                    date = account.initialDate,
                    investorSignedAmount = account.initialCapital.negate(),
                ),
            )
        }
        for (cf in cashFlows) {
            val signed = when (cf.type) {
                CashFlowType.ADD_CAPITAL, CashFlowType.REPLENISH -> cf.amount.negate()
                CashFlowType.WITHDRAW_CAPITAL, CashFlowType.WITHDRAW_PROFIT -> cf.amount
            }
            add(
                AccountExternalFlow(
                    accountId = account.id,
                    date = cf.date,
                    investorSignedAmount = signed,
                ),
            )
        }
        for (event in pledgeEvents) {
            if (event.affectsAccountCash) continue
            if (accountLoanIds != null && event.loanId !in accountLoanIds) continue
            val signed = when (event.type) {
                PledgeLoanEventType.DRAW -> event.amount
                PledgeLoanEventType.REPAY -> event.amount.negate()
                PledgeLoanEventType.INTEREST, PledgeLoanEventType.FEE -> null
            }
            if (signed != null) {
                add(
                    AccountExternalFlow(
                        accountId = account.id,
                        date = event.date,
                        investorSignedAmount = signed,
                    ),
                )
            }
        }
        val depositedCreditLoanIds = creditLoans
            .asSequence()
            .filter { it.depositAccountId == account.id }
            .map { it.id }
            .toSet()
        for (payment in creditPayments) {
            if (payment.loanId !in depositedCreditLoanIds) continue
            if (payment.fundSource != CreditLoanFundSource.EXTERNAL_FUNDS) continue
            if (payment.principal.signum() <= 0) continue
            add(
                AccountExternalFlow(
                    accountId = account.id,
                    date = payment.paidDate,
                    investorSignedAmount = payment.principal.negate(),
                ),
            )
        }
    }
}
