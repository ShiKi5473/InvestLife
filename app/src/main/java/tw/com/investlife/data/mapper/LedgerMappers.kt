package tw.com.investlife.data.mapper

import tw.com.investlife.data.local.entity.AccountEntity
import tw.com.investlife.data.local.entity.CashFlowEntity
import tw.com.investlife.data.local.entity.CreditLoanEntity
import tw.com.investlife.data.local.entity.CreditLoanPaymentEntity
import tw.com.investlife.data.local.entity.CreditLoanRateTierEntity
import tw.com.investlife.data.local.entity.DailySnapshotEntity
import tw.com.investlife.data.local.entity.DividendEntity
import tw.com.investlife.data.local.entity.InventoryLotEntity
import tw.com.investlife.data.local.entity.PledgeCollateralEntity
import tw.com.investlife.data.local.entity.PledgeLoanEntity
import tw.com.investlife.data.local.entity.PledgeLoanEventEntity
import tw.com.investlife.data.local.entity.RecurringOccurrenceEntity
import tw.com.investlife.data.local.entity.RecurringScheduleEntity
import tw.com.investlife.data.local.entity.StockQuoteCacheEntity
import tw.com.investlife.data.local.entity.StockSplitEntity
import tw.com.investlife.data.local.entity.TradeLotMatchEntity
import tw.com.investlife.data.local.entity.TransactionEntity
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.CreditLoan
import tw.com.investlife.domain.model.CreditLoanPayment
import tw.com.investlife.domain.model.CreditLoanRateTier
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.model.PledgeCollateral
import tw.com.investlife.domain.model.PledgeLoan
import tw.com.investlife.domain.model.PledgeLoanEvent
import tw.com.investlife.domain.model.RecurringOccurrence
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.StockQuote
import tw.com.investlife.domain.model.StockSplit
import tw.com.investlife.domain.model.TradeLotMatch
import tw.com.investlife.domain.model.Transaction

fun AccountEntity.toDomain(): Account = Account(
    id = id,
    name = name,
    note = note,
    initialCapital = initialCapital,
    initialDate = initialDate,
    feeDiscount = feeDiscount,
    minFeeRegular = minFeeRegular,
    minFeeOddLot = minFeeOddLot,
    marginRate = marginRate,
    shortRate = shortRate,
    shortFeeRate = shortFeeRate,
    marginLoanRatio = marginLoanRatio,
    shortDepositRatio = shortDepositRatio,
    includeInSummary = includeInSummary,
    sortOrder = sortOrder,
)

fun Account.toEntity(): AccountEntity = AccountEntity(
    id = id,
    name = name,
    note = note,
    initialCapital = initialCapital,
    initialDate = initialDate,
    feeDiscount = feeDiscount,
    minFeeRegular = minFeeRegular,
    minFeeOddLot = minFeeOddLot,
    marginRate = marginRate,
    shortRate = shortRate,
    shortFeeRate = shortFeeRate,
    marginLoanRatio = marginLoanRatio,
    shortDepositRatio = shortDepositRatio,
    includeInSummary = includeInSummary,
    sortOrder = sortOrder,
)

fun CashFlowEntity.toDomain(): CashFlow = CashFlow(
    id = id,
    accountId = accountId,
    type = type,
    amount = amount,
    date = date,
    note = note,
    groupId = groupId,
)

fun CashFlow.toEntity(): CashFlowEntity = CashFlowEntity(
    id = id,
    accountId = accountId,
    type = type,
    amount = amount,
    date = date,
    note = note,
    groupId = groupId,
)

fun TransactionEntity.toDomain(): Transaction = Transaction(
    id = id,
    accountId = accountId,
    stockSymbol = stockSymbol,
    stockName = stockName,
    tradeType = tradeType,
    shares = shares,
    price = price,
    fee = fee,
    tax = tax,
    netAmount = netAmount,
    date = date,
    note = note,
    realizedPnl = realizedPnl,
    matchedCostBasis = matchedCostBasis,
    borrowFee = borrowFee,
    interest = interest,
    leverageAmount = leverageAmount,
    isManualLotSelection = isManualLotSelection,
)

fun Transaction.toEntity(): TransactionEntity = TransactionEntity(
    id = id,
    accountId = accountId,
    stockSymbol = stockSymbol,
    stockName = stockName,
    tradeType = tradeType,
    shares = shares,
    price = price,
    fee = fee,
    tax = tax,
    netAmount = netAmount,
    date = date,
    note = note,
    realizedPnl = realizedPnl,
    matchedCostBasis = matchedCostBasis,
    borrowFee = borrowFee,
    interest = interest,
    leverageAmount = leverageAmount,
    isManualLotSelection = isManualLotSelection,
)

fun InventoryLotEntity.toDomain(): InventoryLot = InventoryLot(
    id = id,
    accountId = accountId,
    stockSymbol = stockSymbol,
    buyTxId = buyTxId,
    originalShares = originalShares,
    remainingShares = remainingShares,
    unitCost = unitCost,
    buyDate = buyDate,
    customSortOrder = customSortOrder,
)

fun InventoryLot.toEntity(): InventoryLotEntity = InventoryLotEntity(
    id = id,
    accountId = accountId,
    stockSymbol = stockSymbol,
    buyTxId = buyTxId,
    originalShares = originalShares,
    remainingShares = remainingShares,
    unitCost = unitCost,
    buyDate = buyDate,
    customSortOrder = customSortOrder,
)

fun TradeLotMatchEntity.toDomain(): TradeLotMatch = TradeLotMatch(
    id = id,
    closeTxId = closeTxId,
    openTxId = openTxId,
    lotId = lotId,
    accountId = accountId,
    stockSymbol = stockSymbol,
    stockName = stockName,
    matchedShares = matchedShares,
    openDate = openDate,
    openUnitCost = openUnitCost,
    closeDate = closeDate,
    closePrice = closePrice,
    allocatedCostBasis = allocatedCostBasis,
    allocatedNetProceeds = allocatedNetProceeds,
    allocatedFee = allocatedFee,
    allocatedTax = allocatedTax,
    realizedPnl = realizedPnl,
)

fun TradeLotMatch.toEntity(): TradeLotMatchEntity = TradeLotMatchEntity(
    id = id,
    closeTxId = closeTxId,
    openTxId = openTxId,
    lotId = lotId,
    accountId = accountId,
    stockSymbol = stockSymbol,
    stockName = stockName,
    matchedShares = matchedShares,
    openDate = openDate,
    openUnitCost = openUnitCost,
    closeDate = closeDate,
    closePrice = closePrice,
    allocatedCostBasis = allocatedCostBasis,
    allocatedNetProceeds = allocatedNetProceeds,
    allocatedFee = allocatedFee,
    allocatedTax = allocatedTax,
    realizedPnl = realizedPnl,
)

fun DividendEntity.toDomain(): Dividend = Dividend(
    id = id,
    accountId = accountId,
    stockSymbol = stockSymbol,
    stockName = stockName,
    exDate = exDate,
    payDate = payDate,
    cashPerShare = cashPerShare,
    stockPerShare = stockPerShare,
    heldShares = heldShares,
    nhiFee = nhiFee,
    remittanceFee = remittanceFee,
    netCash = netCash,
    stockDividendTxId = stockDividendTxId,
)

fun Dividend.toEntity(): DividendEntity = DividendEntity(
    id = id,
    accountId = accountId,
    stockSymbol = stockSymbol,
    stockName = stockName,
    exDate = exDate,
    payDate = payDate,
    cashPerShare = cashPerShare,
    stockPerShare = stockPerShare,
    heldShares = heldShares,
    nhiFee = nhiFee,
    remittanceFee = remittanceFee,
    netCash = netCash,
    stockDividendTxId = stockDividendTxId,
)

fun StockSplitEntity.toDomain(): StockSplit = StockSplit(
    id = id,
    stockSymbol = stockSymbol,
    effectiveDate = effectiveDate,
    numerator = numerator,
    denominator = denominator,
)

fun StockSplit.toEntity(): StockSplitEntity = StockSplitEntity(
    id = id,
    stockSymbol = stockSymbol,
    effectiveDate = effectiveDate,
    numerator = numerator,
    denominator = denominator,
)

fun DailySnapshotEntity.toDomain(): DailySnapshot = DailySnapshot(
    date = date,
    accountId = accountId,
    totalMarketValue = totalMarketValue,
    totalCost = totalCost,
    cashBalance = cashBalance,
    netAssetValue = netAssetValue,
    totalLiabilities = totalLiabilities,
    isEstimated = isEstimated,
)

fun DailySnapshot.toEntity(): DailySnapshotEntity = DailySnapshotEntity(
    date = date,
    accountId = accountId,
    totalMarketValue = totalMarketValue,
    totalCost = totalCost,
    cashBalance = cashBalance,
    netAssetValue = netAssetValue,
    totalLiabilities = totalLiabilities,
    isEstimated = isEstimated,
)

fun StockQuoteCacheEntity.toDomain(): StockQuote = StockQuote(
    symbol = symbol,
    name = name,
    market = market,
    lastPrice = lastPrice,
    previousClose = previousClose,
    changeAmount = changeAmount,
    changePercent = changePercent,
    dividendYieldPercent = dividendYieldPercent,
    updatedAtEpochMillis = updatedAtEpochMillis,
    quoteDate = quoteDate,
)

fun StockQuote.toEntity(): StockQuoteCacheEntity = StockQuoteCacheEntity(
    symbol = symbol,
    name = name,
    market = market,
    lastPrice = lastPrice,
    previousClose = previousClose,
    changeAmount = changeAmount,
    changePercent = changePercent,
    dividendYieldPercent = dividendYieldPercent,
    updatedAtEpochMillis = updatedAtEpochMillis,
    quoteDate = quoteDate,
)

fun PledgeLoanEntity.toDomain(): PledgeLoan = PledgeLoan(
    id = id,
    accountId = accountId,
    lender = lender,
    loanType = loanType,
    annualRate = annualRate,
    warningRatio = warningRatio,
    callRatio = callRatio,
    startDate = startDate,
    maturityDate = maturityDate,
    status = status,
    note = note,
)

fun PledgeLoan.toEntity(): PledgeLoanEntity = PledgeLoanEntity(
    id = id,
    accountId = accountId,
    lender = lender,
    loanType = loanType,
    annualRate = annualRate,
    warningRatio = warningRatio,
    callRatio = callRatio,
    startDate = startDate,
    maturityDate = maturityDate,
    status = status,
    note = note,
)

fun PledgeCollateralEntity.toDomain(): PledgeCollateral = PledgeCollateral(
    id = id,
    loanId = loanId,
    stockSymbol = stockSymbol,
    stockName = stockName,
    shares = shares,
    source = source,
    sourceAccountId = sourceAccountId,
    pledgedDate = pledgedDate,
    releasedDate = releasedDate,
)

fun PledgeCollateral.toEntity(): PledgeCollateralEntity = PledgeCollateralEntity(
    id = id,
    loanId = loanId,
    stockSymbol = stockSymbol,
    stockName = stockName,
    shares = shares,
    source = source,
    sourceAccountId = sourceAccountId,
    pledgedDate = pledgedDate,
    releasedDate = releasedDate,
)

fun PledgeLoanEventEntity.toDomain(): PledgeLoanEvent = PledgeLoanEvent(
    id = id,
    loanId = loanId,
    type = type,
    amount = amount,
    date = date,
    note = note,
    affectsAccountCash = affectsAccountCash,
)

fun PledgeLoanEvent.toEntity(): PledgeLoanEventEntity = PledgeLoanEventEntity(
    id = id,
    loanId = loanId,
    type = type,
    amount = amount,
    date = date,
    note = note,
    affectsAccountCash = affectsAccountCash,
)

fun CreditLoanEntity.toDomain(): CreditLoan = CreditLoan(
    id = id,
    name = name,
    bank = bank,
    principal = principal,
    originationFee = originationFee,
    feeDeductedFromProceeds = feeDeductedFromProceeds,
    startDate = startDate,
    termMonths = termMonths,
    paymentDay = paymentDay,
    amortization = amortization,
    prepaymentMode = prepaymentMode,
    gracePeriodMonths = gracePeriodMonths,
    lockInEndDate = lockInEndDate,
    depositAccountId = depositAccountId,
    status = status,
    note = note,
)

fun CreditLoan.toEntity(): CreditLoanEntity = CreditLoanEntity(
    id = id,
    name = name,
    bank = bank,
    principal = principal,
    originationFee = originationFee,
    feeDeductedFromProceeds = feeDeductedFromProceeds,
    startDate = startDate,
    termMonths = termMonths,
    paymentDay = paymentDay,
    amortization = amortization,
    prepaymentMode = prepaymentMode,
    gracePeriodMonths = gracePeriodMonths,
    lockInEndDate = lockInEndDate,
    depositAccountId = depositAccountId,
    status = status,
    note = note,
)

fun CreditLoanRateTierEntity.toDomain(): CreditLoanRateTier = CreditLoanRateTier(
    loanId = loanId,
    fromPeriod = fromPeriod,
    annualRate = annualRate,
)

fun CreditLoanRateTier.toEntity(): CreditLoanRateTierEntity = CreditLoanRateTierEntity(
    loanId = loanId,
    fromPeriod = fromPeriod,
    annualRate = annualRate,
)

fun CreditLoanPaymentEntity.toDomain(): CreditLoanPayment = CreditLoanPayment(
    id = id,
    loanId = loanId,
    periodNo = periodNo,
    paidDate = paidDate,
    principal = principal,
    interest = interest,
    penalty = penalty,
    fee = fee,
    fundSource = fundSource,
    note = note,
)

fun CreditLoanPayment.toEntity(): CreditLoanPaymentEntity = CreditLoanPaymentEntity(
    id = id,
    loanId = loanId,
    periodNo = periodNo,
    paidDate = paidDate,
    principal = principal,
    interest = interest,
    penalty = penalty,
    fee = fee,
    fundSource = fundSource,
    note = note,
)

fun RecurringScheduleEntity.toDomain(): RecurringSchedule = RecurringSchedule(
    id = id,
    scheduleType = scheduleType,
    targetId = targetId,
    stockSymbol = stockSymbol,
    amount = amount,
    shares = shares,
    fundSource = fundSource,
    frequencyType = frequencyType,
    daysSpec = daysSpec,
    holidayPolicy = holidayPolicy,
    executionMode = executionMode,
    startDate = startDate,
    endDate = endDate,
    isEnabled = isEnabled,
    lastProcessedDate = lastProcessedDate,
    note = note,
)

fun RecurringSchedule.toEntity(): RecurringScheduleEntity = RecurringScheduleEntity(
    id = id,
    scheduleType = scheduleType,
    targetId = targetId,
    stockSymbol = stockSymbol,
    amount = amount,
    shares = shares,
    fundSource = fundSource,
    frequencyType = frequencyType,
    daysSpec = daysSpec,
    holidayPolicy = holidayPolicy,
    executionMode = executionMode,
    startDate = startDate,
    endDate = endDate,
    isEnabled = isEnabled,
    lastProcessedDate = lastProcessedDate,
    note = note,
)

fun RecurringOccurrenceEntity.toDomain(): RecurringOccurrence = RecurringOccurrence(
    scheduleId = scheduleId,
    dueDate = dueDate,
    scheduledFor = scheduledFor,
    status = status,
    resultRefId = resultRefId,
    calendarConfirmed = calendarConfirmed,
    createdAt = createdAt,
)

fun RecurringOccurrence.toEntity(): RecurringOccurrenceEntity = RecurringOccurrenceEntity(
    scheduleId = scheduleId,
    dueDate = dueDate,
    scheduledFor = scheduledFor,
    status = status,
    resultRefId = resultRefId,
    calendarConfirmed = calendarConfirmed,
    createdAt = createdAt,
)
