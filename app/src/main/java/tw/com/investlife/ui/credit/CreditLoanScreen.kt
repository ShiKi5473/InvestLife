package tw.com.investlife.ui.credit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import tw.com.investlife.R
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.usecase.PrepaymentSimulation
import tw.com.investlife.ui.components.EmptyStateCard
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.RecordRowGap
import tw.com.investlife.ui.components.SHORT_PRIVACY_MASK
import tw.com.investlife.ui.components.ShowAllButton
import tw.com.investlife.ui.components.formatFinancial
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.math.BigDecimal
import java.time.format.DateTimeFormatter

private data class LoanEditorTarget(
    val loan: CreditLoan?,
    val tiers: List<CreditLoanRateTier>,
)

private data class PaymentEditorTarget(
    val card: CreditLoanCardUiModel,
    val editingPayment: CreditLoanPayment?,
)

private const val COLLAPSED_PAYMENT_COUNT = 3

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreditLoanScreen(
    uiState: CreditLoanUiState,
    onNavigateBack: () -> Unit,
    onSaveLoan: (CreditLoan, List<CreditLoanRateTier>, () -> Unit) -> Unit,
    onDeleteLoan: (Long) -> Unit,
    onSavePayment: (CreditLoanPayment, () -> Unit) -> Unit,
    onDeletePayment: (Long) -> Unit,
    onClearError: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenRecurring: () -> Unit = {},
    onSimulatePrepayment: (CreditLoanCardUiModel, BigDecimal) -> PrepaymentSimulation? = { _, _ -> null },
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }

    var editorTarget by remember { mutableStateOf<LoanEditorTarget?>(null) }
    var paymentTarget by remember { mutableStateOf<PaymentEditorTarget?>(null) }
    var planLoanId by rememberSaveable { mutableStateOf<Long?>(null) }
    var simulationLoanId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleteConfirmPayment by remember { mutableStateOf<CreditLoanPayment?>(null) }
    var expandedPaymentId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showAllLoanIds by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    var deleteConfirmLoan by remember { mutableStateOf<CreditLoan?>(null) }

    LaunchedEffect(uiState.errorMessage) {
        val message = uiState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onClearError()
    }

    deleteConfirmLoan?.let { loan ->
        AlertDialog(
            onDismissRequest = { deleteConfirmLoan = null },
            title = { Text(stringResource(R.string.credit_loan_delete_loan_desc)) },
            text = {
                Text(stringResource(R.string.credit_loan_delete_loan_confirm, loan.name, loan.bank))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteLoan(loan.id)
                        deleteConfirmLoan = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmLoan = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    editorTarget?.let { target ->
        CreditLoanEditorSheet(
            initialLoan = target.loan,
            initialTiers = target.tiers,
            accounts = uiState.accounts,
            onDismiss = { editorTarget = null },
            onSave = { loan, tiers ->
                onSaveLoan(loan, tiers) { editorTarget = null }
            },
        )
    }

    paymentTarget?.let { target ->
        CreditLoanPaymentSheet(
            card = target.card,
            isPrivacyMode = uiState.isPrivacyMode,
            editingPayment = target.editingPayment,
            onDismiss = { paymentTarget = null },
            onSave = { payment ->
                onSavePayment(payment) { paymentTarget = null }
            },
        )
    }

    deleteConfirmPayment?.let { payment ->
        AlertDialog(
            onDismissRequest = { deleteConfirmPayment = null },
            title = { Text(stringResource(R.string.credit_loan_delete_payment_desc)) },
            text = {
                Text(
                    stringResource(
                        R.string.credit_loan_delete_payment_confirm,
                        payment.paidDate.format(dateFormatter),
                        if (uiState.isPrivacyMode) SHORT_PRIVACY_MASK else payment.totalCashOutflow.formatFinancial(),
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeletePayment(payment.id)
                        deleteConfirmPayment = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmPayment = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    uiState.loans.firstOrNull { it.loan.id == planLoanId }?.let { card ->
        CreditLoanPlanSheet(
            card = card,
            isPrivacyMode = uiState.isPrivacyMode,
            onDismiss = { planLoanId = null },
        )
    }

    uiState.loans.firstOrNull { it.loan.id == simulationLoanId }?.let { card ->
        PrepaymentSimulationSheet(
            card = card,
            isPrivacyMode = uiState.isPrivacyMode,
            onSimulate = { amount -> onSimulatePrepayment(card, amount) },
            onDismiss = { simulationLoanId = null },
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            InvestLifeTopAppBar(
                title = stringResource(R.string.credit_loan_screen_title),
                onNavigateBack = onNavigateBack,
                actions = {
                    IconButton(onClick = onOpenRecurring) {
                        Icon(
                            imageVector = Icons.Rounded.Repeat,
                            contentDescription = stringResource(R.string.recurring_shortcut_button),
                            tint = colors.textSecondary,
                        )
                    }
                    IconButton(onClick = { editorTarget = LoanEditorTarget(loan = null, tiers = emptyList()) }) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.credit_loan_add_button),
                            tint = colors.brandAccent,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        val sectionGap = spacing.elementSpacing - RecordRowGap
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = spacing.elementSpacing,
                bottom = spacing.screenHorizontal,
            ),
            verticalArrangement = Arrangement.spacedBy(RecordRowGap),
        ) {
            if (uiState.isLoading) {
                item(key = "credit_loading") {
                    LoadingStateCard(message = stringResource(R.string.common_loading))
                }
            } else if (uiState.loans.isEmpty()) {
                item(key = "credit_empty") {
                    EmptyStateCard(
                        title = stringResource(R.string.credit_loan_empty_title),
                        description = stringResource(R.string.credit_loan_empty_subtitle),
                        icon = Icons.Rounded.AccountBalanceWallet,
                        actionLabel = stringResource(R.string.credit_loan_add_button),
                        onAction = {
                            editorTarget = LoanEditorTarget(loan = null, tiers = emptyList())
                        },
                    )
                }
            } else {
                if (uiState.loans.size > 1) {
                    item(key = "credit_summary") {
                        MetricCard(
                            title = stringResource(R.string.credit_loan_total_outstanding_label),
                            modifier = Modifier.padding(bottom = sectionGap),
                            featured = true,
                        ) {
                            PrivacyMaskableText(
                                amount = uiState.totalOutstanding,
                                style = InvestLifeTheme.financialTypography.primaryAsset,
                                isMasked = uiState.isPrivacyMode,
                                prefix = "NT$ ",
                            )
                        }
                    }
                }
                uiState.loans.forEach { card ->
                    val loanId = card.loan.id
                    item(key = "loan_$loanId", contentType = "LoanCard") {
                        CreditLoanCard(
                            card = card,
                            isPrivacyMode = uiState.isPrivacyMode,
                            onEditLoan = { editorTarget = LoanEditorTarget(card.loan, card.rateTiers) },
                            onDeleteLoan = { deleteConfirmLoan = card.loan },
                            onViewPlan = { planLoanId = loanId },
                            onSimulatePrepayment = { simulationLoanId = loanId },
                            onAddPayment = { paymentTarget = PaymentEditorTarget(card, editingPayment = null) },
                            modifier = Modifier.padding(bottom = sectionGap),
                        )
                    }
                    val showAll = loanId in showAllLoanIds
                    val visiblePayments = if (showAll) card.payments else card.payments.take(COLLAPSED_PAYMENT_COUNT)
                    itemsIndexed(
                        items = visiblePayments,
                        key = { _, payment -> "payment_${payment.id}" },
                        contentType = { _, _ -> "Payment" },
                    ) { index, payment ->
                        val isExpanded = expandedPaymentId == payment.id
                        CreditLoanPaymentRow(
                            payment = payment,
                            index = index,
                            count = visiblePayments.size,
                            isExpanded = isExpanded,
                            isPrivacyMode = uiState.isPrivacyMode,
                            dateText = payment.paidDate.format(dateFormatter),
                            onClick = { expandedPaymentId = if (isExpanded) null else payment.id },
                            onEdit = { paymentTarget = PaymentEditorTarget(card, editingPayment = payment) },
                            onDelete = { deleteConfirmPayment = payment },
                        )
                    }
                    item(key = "payments_footer_$loanId", contentType = "PaymentsFooter") {
                        Column(modifier = Modifier.padding(bottom = sectionGap)) {
                            if (card.payments.size > COLLAPSED_PAYMENT_COUNT) {
                                ShowAllButton(showAll, card.payments.size) {
                                    showAllLoanIds = if (showAll) showAllLoanIds - loanId else showAllLoanIds + loanId
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
