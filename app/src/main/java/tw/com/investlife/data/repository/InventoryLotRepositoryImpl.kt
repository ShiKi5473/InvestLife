package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.InventoryLotDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.InventoryLot
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import tw.com.investlife.domain.repository.InventoryLotRepository
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InventoryLotRepositoryImpl @Inject constructor(
    private val dao: InventoryLotDao,
    private val transactionRunner: DatabaseTransactionRunner,
) : InventoryLotRepository {
    override fun observeAllOpenLots(): Flow<List<InventoryLot>> =
        dao.observeAll().map { list ->
            list.asSequence()
                .map { it.toDomain() }
                .filter { it.remainingShares > BigDecimal.ZERO }
                .toList()
        }

    override fun observeOpenLotsByAccount(accountId: Long): Flow<List<InventoryLot>> =
        dao.observeByAccount(accountId).map { list ->
            list.asSequence()
                .map { it.toDomain() }
                .filter { it.remainingShares > BigDecimal.ZERO }
                .toList()
        }

    override suspend fun getAllLots(): List<InventoryLot> =
        dao.getAll().map { it.toDomain() }

    override suspend fun getAllLotsForSymbol(
        accountId: Long,
        stockSymbol: String,
    ): List<InventoryLot> = dao.getByAccountAndSymbol(accountId, stockSymbol)
        .map { it.toDomain() }

    override suspend fun getOpenLotsByAccount(
        accountId: Long,
        upToDate: LocalDate,
    ): List<InventoryLot> = dao.getByAccountUpTo(accountId, upToDate)
        .asSequence()
        .map { it.toDomain() }
        .filter { it.remainingShares > BigDecimal.ZERO }
        .toList()

    override suspend fun getOpenLotsForSymbol(
        accountId: Long,
        stockSymbol: String,
    ): List<InventoryLot> = dao.getByAccountAndSymbol(accountId, stockSymbol)
        .asSequence()
        .map { it.toDomain() }
        .filter { it.remainingShares > BigDecimal.ZERO }
        .toList()

    override suspend fun getLotsByIds(ids: List<Long>): List<InventoryLot> =
        if (ids.isEmpty()) emptyList() else dao.getByIds(ids).map { it.toDomain() }

    override suspend fun getLotByBuyTxId(buyTxId: Long): InventoryLot? =
        dao.getByBuyTxId(buyTxId)?.toDomain()

    override suspend fun insert(lot: InventoryLot): Long =
        dao.insert(lot.toEntity())

    override suspend fun updateLots(lots: List<InventoryLot>) {
        if (lots.isNotEmpty()) {
            dao.updateAll(lots.map { it.toEntity() })
        }
    }

    override suspend fun deleteByBuyTxId(buyTxId: Long) {
        dao.deleteByBuyTxId(buyTxId)
    }

    override suspend fun updateSymbolSortOrders(
        accountId: Long,
        symbolOrders: Map<String, Int>,
    ) {
        if (symbolOrders.isEmpty()) return
        transactionRunner {
            symbolOrders.forEach { (symbol, order) ->
                dao.updateSortOrderForSymbol(
                    accountId = accountId,
                    stockSymbol = symbol,
                    sortOrder = order,
                )
            }
        }
    }
}
