package tw.com.investlife.ui.tools.calculator

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.FeeRoundingMode
import tw.com.investlife.domain.model.TaiwanTickSize
import tw.com.investlife.domain.model.TradeType
import tw.com.investlife.domain.repository.AccountRepository
import tw.com.investlife.domain.repository.UserPreferencesRepository
import tw.com.investlife.domain.usecase.CalculateTradeCostUseCase
import tw.com.investlife.domain.usecase.StockSymbolClassifier
import tw.com.investlife.domain.usecase.TradeCostBreakdown
import tw.com.investlife.util.toDecimalInputOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import javax.inject.Inject

@Immutable
data class ProfitCalculatorUiState(
    val accounts: List<Account> = emptyList(),
    val selectedAccountId: Long? = null,
    val symbolInput: String = "2330",
    val sharesInput: String = "1000",
    val buyPriceInput: String = "100",
    val sellPriceInput: String = "110",
    val discountInput: String = "0.28",
    val feeRoundingMode: FeeRoundingMode = FeeRoundingMode.FLOOR,
    val sharesValid: Boolean = true,
    val buyValid: Boolean = true,
    val sellValid: Boolean = true,
    val discountValid: Boolean = true,
    val buyCost: TradeCostBreakdown? = null,
    val sellCost: TradeCostBreakdown? = null,
    /** 條件不完整時為 null，不以 0 表示。 */
    val netPnl: BigDecimal? = null,
    val returnRatePercent: BigDecimal? = null,
    val breakevenPrice: BigDecimal? = null,
) {
    val selectedAccount: Account?
        get() = accounts.firstOrNull { it.id == selectedAccountId }

    // 清空重填的過程不算錯誤
    val showsSharesError: Boolean get() = !sharesValid && sharesInput.isNotBlank()
    val showsBuyError: Boolean get() = !buyValid && buyPriceInput.isNotBlank()
    val showsSellError: Boolean get() = !sellValid && sellPriceInput.isNotBlank()
}

private data class CalculatorInputSnapshot(
    val selectedAccountId: Long?,
    val symbolInput: String,
    val sharesInput: String,
    val buyPriceInput: String,
    val sellPriceInput: String,
    val discountInput: String,
)

@HiltViewModel
class ProfitCalculatorViewModel @Inject constructor(
    accountRepository: AccountRepository,
    userPreferencesRepository: UserPreferencesRepository,
    private val costCalculator: CalculateTradeCostUseCase,
) : ViewModel() {

    private val selectedAccountId = MutableStateFlow<Long?>(null)
    private val symbolInput = MutableStateFlow("2330")
    private val sharesInput = MutableStateFlow("1000")
    private val buyPriceInput = MutableStateFlow("100")
    private val sellPriceInput = MutableStateFlow("110")
    private val discountInput = MutableStateFlow("0.28")

    private val inputFlow = combine(
        selectedAccountId,
        symbolInput,
        sharesInput,
        buyPriceInput,
        sellPriceInput,
    ) { accountId, symbol, shares, buy, sell ->
        CalculatorInputSnapshot(
            selectedAccountId = accountId,
            symbolInput = symbol,
            sharesInput = shares,
            buyPriceInput = buy,
            sellPriceInput = sell,
            discountInput = "",
        )
    }.combine(discountInput) { partial, discount ->
        partial.copy(discountInput = discount)
    }

    val uiState: StateFlow<ProfitCalculatorUiState> = combine(
        accountRepository.observeAccounts(),
        userPreferencesRepository.preferencesFlow,
        inputFlow,
    ) { accounts, prefs, input ->
        val selectedAccount = accounts.firstOrNull { it.id == input.selectedAccountId }
        val effectiveSelectedId = selectedAccount?.id

        val shares = input.sharesInput.toDecimalInputOrNull()
        val buyPrice = input.buyPriceInput.toDecimalInputOrNull()
        val sellPrice = input.sellPriceInput.toDecimalInputOrNull()
        val discount = input.discountInput.toDecimalInputOrNull()

        val sharesValid = shares != null &&
            shares > BigDecimal.ZERO &&
            shares.stripTrailingZeros().scale() <= 0
        val buyValid = buyPrice != null && buyPrice > BigDecimal.ZERO
        val sellValid = sellPrice != null && sellPrice > BigDecimal.ZERO
        val discountValid = selectedAccount != null ||
            (discount != null && discount > BigDecimal.ZERO && discount <= BigDecimal.ONE)

        val buyCost = if (sharesValid && buyValid && discountValid) {
            if (selectedAccount != null) {
                costCalculator(
                    account = selectedAccount,
                    stockSymbol = input.symbolInput,
                    tradeType = TradeType.BUY_CASH,
                    shares = shares!!,
                    price = buyPrice!!,
                    feeRoundingMode = prefs.feeRoundingMode,
                )
            } else {
                costCalculator(
                    shares = shares!!,
                    price = buyPrice!!,
                    tradeType = TradeType.BUY_CASH,
                    feeDiscount = discount!!,
                    feeRoundingMode = prefs.feeRoundingMode,
                    stockSymbol = input.symbolInput,
                )
            }
        } else {
            null
        }

        val sellCost = if (sharesValid && sellValid && discountValid) {
            if (selectedAccount != null) {
                costCalculator(
                    account = selectedAccount,
                    stockSymbol = input.symbolInput,
                    tradeType = TradeType.SELL_CASH,
                    shares = shares!!,
                    price = sellPrice!!,
                    feeRoundingMode = prefs.feeRoundingMode,
                )
            } else {
                costCalculator(
                    shares = shares!!,
                    price = sellPrice!!,
                    tradeType = TradeType.SELL_CASH,
                    feeDiscount = discount!!,
                    feeRoundingMode = prefs.feeRoundingMode,
                    stockSymbol = input.symbolInput,
                )
            }
        } else {
            null
        }

        val netPnl = if (buyCost != null && sellCost != null) {
            sellCost.netAmount.subtract(buyCost.netAmount)
        } else {
            null
        }

        val returnRatePercent = if (buyCost != null && netPnl != null && buyCost.netAmount.signum() > 0) {
            netPnl.multiply(BigDecimal("100"))
                .divide(buyCost.netAmount, 2, RoundingMode.HALF_UP)
        } else {
            null
        }

        val breakevenPrice = if (buyCost != null && shares != null && buyPrice != null) {
            val isEtf = StockSymbolClassifier.isEtf(input.symbolInput)
            TaiwanTickSize.calculateBreakevenPrice(
                buyPrice = buyPrice,
                isEtf = isEtf,
            ) { candidateSellPrice ->
                val candidateSell = if (selectedAccount != null) {
                    costCalculator(
                        account = selectedAccount,
                        stockSymbol = input.symbolInput,
                        tradeType = TradeType.SELL_CASH,
                        shares = shares,
                        price = candidateSellPrice,
                        feeRoundingMode = prefs.feeRoundingMode,
                    )
                } else {
                    costCalculator(
                        shares = shares,
                        price = candidateSellPrice,
                        tradeType = TradeType.SELL_CASH,
                        feeDiscount = discount!!,
                        feeRoundingMode = prefs.feeRoundingMode,
                        stockSymbol = input.symbolInput,
                    )
                }
                candidateSell.netAmount.subtract(buyCost.netAmount)
            }
        } else {
            null
        }

        ProfitCalculatorUiState(
            accounts = accounts,
            selectedAccountId = effectiveSelectedId,
            symbolInput = input.symbolInput,
            sharesInput = input.sharesInput,
            buyPriceInput = input.buyPriceInput,
            sellPriceInput = input.sellPriceInput,
            discountInput = input.discountInput,
            feeRoundingMode = prefs.feeRoundingMode,
            sharesValid = sharesValid,
            buyValid = buyValid,
            sellValid = sellValid,
            discountValid = discountValid,
            buyCost = buyCost,
            sellCost = sellCost,
            netPnl = netPnl,
            returnRatePercent = returnRatePercent,
            breakevenPrice = breakevenPrice,
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = ProfitCalculatorUiState(),
        )

    fun selectAccount(accountId: Long?) {
        selectedAccountId.value = accountId
    }

    fun onSymbolChange(value: String) {
        symbolInput.value = value.uppercase()
    }

    fun onSharesChange(value: String) {
        sharesInput.value = value
    }

    fun onBuyPriceChange(value: String) {
        buyPriceInput.value = value
    }

    fun onSellPriceChange(value: String) {
        sellPriceInput.value = value
    }

    fun onDiscountChange(value: String) {
        discountInput.value = value
    }
}
