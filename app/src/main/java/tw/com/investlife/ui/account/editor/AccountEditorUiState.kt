package tw.com.investlife.ui.account.editor

import androidx.compose.runtime.Immutable
import tw.com.investlife.worker.WorkScheduler
import java.time.LocalDate

@Immutable
data class AccountEditorUiState(
    val accountId: Long = -1L,
    val isEditMode: Boolean = false,
    val isLoading: Boolean = false,
    val name: String = "",
    val nameError: String? = null,
    val note: String = "",
    val initialCapitalInput: String = "0",
    val initialCapitalError: String? = null,
    val initialDate: LocalDate = LocalDate.now(WorkScheduler.TAIPEI_ZONE),
    val includeInSummary: Boolean = true,
    val feeDiscountInput: String = "0.28",
    val feeDiscountError: String? = null,
    val minFeeRegularInput: String = "20",
    val minFeeRegularError: String? = null,
    val minFeeOddLotInput: String = "1",
    val minFeeOddLotError: String? = null,
    val marginRatePercentInput: String = "6.25",
    val marginRateError: String? = null,
    val shortRatePercentInput: String = "0.20",
    val shortRateError: String? = null,
    val shortFeeRatePercentInput: String = "0.08",
    val shortFeeRateError: String? = null,
    val marginLoanRatioPercentInput: String = "60",
    val marginLoanRatioError: String? = null,
    val shortDepositRatioPercentInput: String = "90",
    val shortDepositRatioError: String? = null,
    val canSave: Boolean = false,
    val isDirty: Boolean = false,
    val notFound: Boolean = false,
    val loadFailed: Boolean = false,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val errorMessage: String? = null,
)
