package tw.com.investlife.ui.account.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.NoOpSnapshotInvalidator
import tw.com.investlife.domain.repository.SnapshotInvalidator
import tw.com.investlife.ui.navigation.AppDestination
import tw.com.investlife.util.launchCatching
import tw.com.investlife.util.toDecimalInputOrNull
import tw.com.investlife.util.toUserMessage
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class AccountEditorViewModel private constructor(
    private val targetAccountId: Long,
    private val accountRepository: AccountRepository,
    private val snapshotInvalidator: SnapshotInvalidator,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        accountRepository: AccountRepository,
        snapshotInvalidator: SnapshotInvalidator,
    ) : this(
        targetAccountId = savedStateHandle.toRoute<AppDestination.AccountEditor>().accountId,
        accountRepository = accountRepository,
        snapshotInvalidator = snapshotInvalidator,
    )

    internal constructor(
        accountIdForTest: Long,
        accountRepository: AccountRepository,
        snapshotInvalidator: SnapshotInvalidator = NoOpSnapshotInvalidator,
        isTest: Boolean = true,
    ) : this(
        targetAccountId = accountIdForTest,
        accountRepository = accountRepository,
        snapshotInvalidator = snapshotInvalidator,
    )

    private val _uiState = MutableStateFlow(
        AccountEditorUiState(
            accountId = targetAccountId,
            isEditMode = targetAccountId > 0L,
            isLoading = targetAccountId > 0L,
        ),
    )
    val uiState: StateFlow<AccountEditorUiState> = _uiState.asStateFlow()

    private var existingSortOrder: Int = 0
    private var initialSnapshot: EditorFormSnapshot = snapshotOf(_uiState.value)

    init {
        if (targetAccountId > 0L) {
            loadAccount()
        }
    }

    fun retryLoad() {
        if (targetAccountId > 0L) {
            loadAccount()
        }
    }

    private fun loadAccount() {
        _uiState.update { it.copy(isLoading = true, loadFailed = false, notFound = false, canSave = false) }
        viewModelScope.launchCatching(
            onError = { e ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        loadFailed = true,
                        canSave = false,
                        errorMessage = e.toUserMessage("載入帳戶資料失敗"),
                    )
                }
            },
        ) {
            val account = accountRepository.getAccountById(targetAccountId)
            if (account != null) {
                existingSortOrder = account.sortOrder
                _uiState.update { current ->
                    val loaded = current.copy(
                        isLoading = false,
                        notFound = false,
                        loadFailed = false,
                        name = account.name,
                        note = account.note,
                        initialCapitalInput = account.initialCapital.stripTrailingZeros().toPlainString(),
                        initialDate = account.initialDate,
                        includeInSummary = account.includeInSummary,
                        feeDiscountInput = account.feeDiscount.stripTrailingZeros().toPlainString(),
                        minFeeRegularInput = account.minFeeRegular.stripTrailingZeros().toPlainString(),
                        minFeeOddLotInput = account.minFeeOddLot.stripTrailingZeros().toPlainString(),
                        marginRatePercentInput = account.marginRate.multiply(FinancialConstants.HUNDRED)
                            .stripTrailingZeros().toPlainString(),
                        shortRatePercentInput = account.shortRate.multiply(FinancialConstants.HUNDRED)
                            .stripTrailingZeros().toPlainString(),
                        shortFeeRatePercentInput = account.shortFeeRate.multiply(FinancialConstants.HUNDRED)
                            .stripTrailingZeros().toPlainString(),
                        marginLoanRatioPercentInput = account.marginLoanRatio.multiply(FinancialConstants.HUNDRED)
                            .stripTrailingZeros().toPlainString(),
                        shortDepositRatioPercentInput = account.shortDepositRatio.multiply(FinancialConstants.HUNDRED)
                            .stripTrailingZeros().toPlainString(),
                    )
                    initialSnapshot = snapshotOf(loaded)
                    validateState(loaded).copy(isDirty = false)
                }
            } else {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        notFound = true,
                        loadFailed = false,
                        canSave = false,
                    )
                }
            }
        }
    }

    fun onNameChange(value: String) = updateAndValidate { it.copy(name = value) }
    fun onNoteChange(value: String) = updateAndValidate { it.copy(note = value) }
    fun onInitialCapitalChange(value: String) = updateAndValidate { it.copy(initialCapitalInput = value) }
    fun onInitialDateChange(date: LocalDate) = updateAndValidate { it.copy(initialDate = date) }
    fun onIncludeInSummaryChange(include: Boolean) = updateAndValidate { it.copy(includeInSummary = include) }
    fun onFeeDiscountChange(value: String) = updateAndValidate { it.copy(feeDiscountInput = value) }
    fun onMinFeeRegularChange(value: String) = updateAndValidate { it.copy(minFeeRegularInput = value) }
    fun onMinFeeOddLotChange(value: String) = updateAndValidate { it.copy(minFeeOddLotInput = value) }
    fun onMarginRateChange(value: String) = updateAndValidate { it.copy(marginRatePercentInput = value) }
    fun onShortRateChange(value: String) = updateAndValidate { it.copy(shortRatePercentInput = value) }
    fun onShortFeeRateChange(value: String) = updateAndValidate { it.copy(shortFeeRatePercentInput = value) }
    fun onMarginLoanRatioChange(value: String) = updateAndValidate { it.copy(marginLoanRatioPercentInput = value) }
    fun onShortDepositRatioChange(value: String) = updateAndValidate { it.copy(shortDepositRatioPercentInput = value) }

    fun saveAccount() {
        val current = validateState(_uiState.value)
        if (current.isSaving || !current.canSave) {
            _uiState.value = current
            return
        }
        _uiState.update { it.copy(isSaving = true) }

        launchCatching("儲存帳戶失敗") {
            val account = Account(
                id = if (current.isEditMode) current.accountId else 0L,
                name = current.name.trim(),
                note = current.note.trim(),
                initialCapital = parseDecimal(current.initialCapitalInput)!!,
                initialDate = current.initialDate,
                feeDiscount = parseDecimal(current.feeDiscountInput)!!,
                minFeeRegular = parseDecimal(current.minFeeRegularInput)!!,
                minFeeOddLot = parseDecimal(current.minFeeOddLotInput)!!,
                marginRate = parseDecimal(current.marginRatePercentInput)!!
                    .divide(FinancialConstants.HUNDRED, 6, RoundingMode.HALF_UP),
                shortRate = parseDecimal(current.shortRatePercentInput)!!
                    .divide(FinancialConstants.HUNDRED, 6, RoundingMode.HALF_UP),
                shortFeeRate = parseDecimal(current.shortFeeRatePercentInput)!!
                    .divide(FinancialConstants.HUNDRED, 6, RoundingMode.HALF_UP),
                marginLoanRatio = parseDecimal(current.marginLoanRatioPercentInput)!!
                    .divide(FinancialConstants.HUNDRED, 6, RoundingMode.HALF_UP),
                shortDepositRatio = parseDecimal(current.shortDepositRatioPercentInput)!!
                    .divide(FinancialConstants.HUNDRED, 6, RoundingMode.HALF_UP),
                includeInSummary = current.includeInSummary,
                sortOrder = existingSortOrder,
            )
            val existingAccount = if (current.isEditMode) {
                accountRepository.getAccountById(current.accountId)
            } else {
                null
            }
            if (existingAccount != null) {
                val dateOrCapitalChanged = existingAccount.initialDate != account.initialDate ||
                    existingAccount.initialCapital.compareTo(account.initialCapital) != 0
                if (dateOrCapitalChanged) {
                    snapshotInvalidator.markDirty(minOf(existingAccount.initialDate, account.initialDate))
                }
            } else if (!current.isEditMode) {
                snapshotInvalidator.markDirty(account.initialDate)
            }
            accountRepository.upsertAccount(account)
            initialSnapshot = snapshotOf(current)
            _uiState.update { it.copy(isSaving = false, isSaved = true, isDirty = false) }
        }
    }

    fun clearErrorMessage() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun launchCatching(
        fallbackMessage: String,
        block: suspend () -> Unit,
    ) {
        viewModelScope.launchCatching(
            onError = { e ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isSaving = false,
                        errorMessage = e.toUserMessage(fallbackMessage),
                    )
                }
            },
        ) {
            block()
        }
    }

    private fun updateAndValidate(transform: (AccountEditorUiState) -> AccountEditorUiState) {
        _uiState.update { current ->
            val validated = validateState(transform(current))
            validated.copy(isDirty = snapshotOf(validated) != initialSnapshot)
        }
    }

    private fun snapshotOf(state: AccountEditorUiState): EditorFormSnapshot = EditorFormSnapshot(
        name = state.name,
        note = state.note,
        initialCapitalInput = state.initialCapitalInput,
        initialDate = state.initialDate,
        includeInSummary = state.includeInSummary,
        feeDiscountInput = state.feeDiscountInput,
        minFeeRegularInput = state.minFeeRegularInput,
        minFeeOddLotInput = state.minFeeOddLotInput,
        marginRatePercentInput = state.marginRatePercentInput,
        shortRatePercentInput = state.shortRatePercentInput,
        shortFeeRatePercentInput = state.shortFeeRatePercentInput,
        marginLoanRatioPercentInput = state.marginLoanRatioPercentInput,
        shortDepositRatioPercentInput = state.shortDepositRatioPercentInput,
    )

    private data class EditorFormSnapshot(
        val name: String,
        val note: String,
        val initialCapitalInput: String,
        val initialDate: LocalDate,
        val includeInSummary: Boolean,
        val feeDiscountInput: String,
        val minFeeRegularInput: String,
        val minFeeOddLotInput: String,
        val marginRatePercentInput: String,
        val shortRatePercentInput: String,
        val shortFeeRatePercentInput: String,
        val marginLoanRatioPercentInput: String,
        val shortDepositRatioPercentInput: String,
    )

    private fun validateState(state: AccountEditorUiState): AccountEditorUiState {
        val nameError = if (state.name.isBlank()) "請輸入帳戶名稱" else null

        val capital = parseDecimal(state.initialCapitalInput)
        val capitalError = when {
            capital == null -> "請輸入有效的數字金額"
            capital < BigDecimal.ZERO -> "初始本金不可小於 0"
            else -> null
        }

        val discount = parseDecimal(state.feeDiscountInput)
        val discountError = when {
            discount == null -> "請輸入有效折數（例如 0.28）"
            discount <= BigDecimal.ZERO || discount > BigDecimal.ONE -> "折數需介於 0.01 ～ 1.00"
            else -> null
        }

        val minReg = parseDecimal(state.minFeeRegularInput)
        val minRegError = when {
            minReg == null -> "請輸入有效金額"
            minReg < BigDecimal.ZERO -> "低消不可小於 0"
            else -> null
        }

        val minOdd = parseDecimal(state.minFeeOddLotInput)
        val minOddError = when {
            minOdd == null -> "請輸入有效金額"
            minOdd < BigDecimal.ZERO -> "低消不可小於 0"
            else -> null
        }

        val margin = parseDecimal(state.marginRatePercentInput)
        val marginError = validateRatePercent(margin)

        val shortRate = parseDecimal(state.shortRatePercentInput)
        val shortRateError = validateRatePercent(shortRate)

        val shortFee = parseDecimal(state.shortFeeRatePercentInput)
        val shortFeeError = validateRatePercent(shortFee)

        val marginLoanRatio = parseDecimal(state.marginLoanRatioPercentInput)
        val marginLoanRatioError = validateRatePercent(marginLoanRatio)

        val shortDepositRatio = parseDecimal(state.shortDepositRatioPercentInput)
        val shortDepositRatioError = when {
            shortDepositRatio == null -> "請輸入有效百分比"
            shortDepositRatio < BigDecimal.ZERO || shortDepositRatio > BigDecimal("200") ->
                "比率須介於 0% ～ 200%"
            else -> null
        }

        val canSave = !state.notFound &&
            !state.loadFailed &&
            !state.isLoading &&
            listOf(
                nameError,
                capitalError,
                discountError,
                minRegError,
                minOddError,
                marginError,
                shortRateError,
                shortFeeError,
                marginLoanRatioError,
                shortDepositRatioError,
            ).all { it == null }

        return state.copy(
            nameError = nameError,
            initialCapitalError = capitalError,
            feeDiscountError = discountError,
            minFeeRegularError = minRegError,
            minFeeOddLotError = minOddError,
            marginRateError = marginError,
            shortRateError = shortRateError,
            shortFeeRateError = shortFeeError,
            marginLoanRatioError = marginLoanRatioError,
            shortDepositRatioError = shortDepositRatioError,
            canSave = canSave,
        )
    }

    private fun validateRatePercent(value: BigDecimal?): String? = when {
        value == null -> "請輸入有效百分比"
        value < BigDecimal.ZERO || value > FinancialConstants.HUNDRED -> "比率須介於 0% ～ 100%"
        else -> null
    }

    private fun parseDecimal(raw: String): BigDecimal? = raw.toDecimalInputOrNull()
}
