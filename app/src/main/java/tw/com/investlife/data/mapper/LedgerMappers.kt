package tw.com.investlife.data.mapper

import tw.com.investlife.data.local.entity.AccountEntity
import tw.com.investlife.data.local.entity.CashFlowEntity
import tw.com.investlife.data.local.entity.DailySnapshotEntity
import tw.com.investlife.data.local.entity.DividendEntity
import tw.com.investlife.data.local.entity.InventoryLotEntity
import tw.com.investlife.data.local.entity.StockQuoteCacheEntity
import tw.com.investlife.data.local.entity.StockSplitEntity
import tw.com.investlife.data.local.entity.TradeLotMatchEntity
import tw.com.investlife.data.local.entity.TransactionEntity
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.model.CashFlow
import tw.com.investlife.domain.model.DailySnapshot
import tw.com.investlife.domain.model.Dividend
import tw.com.investlife.domain.model.InventoryLot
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
)

fun CashFlow.toEntity(): CashFlowEntity = CashFlowEntity(
    id = id,
    accountId = accountId,
    type = type,
    amount = amount,
    date = date,
    note = note,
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
)

fun DailySnapshot.toEntity(): DailySnapshotEntity = DailySnapshotEntity(
    date = date,
    accountId = accountId,
    totalMarketValue = totalMarketValue,
    totalCost = totalCost,
    cashBalance = cashBalance,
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
)
