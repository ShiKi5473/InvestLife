package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.InventoryLot
import java.time.LocalDate

interface InventoryLotRepository {
    fun observeAllOpenLots(): Flow<List<InventoryLot>>
    fun observeOpenLotsByAccount(accountId: Long): Flow<List<InventoryLot>>
    suspend fun getAllLots(): List<InventoryLot>
    suspend fun getAllLotsForSymbol(accountId: Long, stockSymbol: String): List<InventoryLot>
    suspend fun getOpenLotsByAccount(accountId: Long, upToDate: LocalDate): List<InventoryLot>
    suspend fun getOpenLotsForSymbol(accountId: Long, stockSymbol: String): List<InventoryLot>
    suspend fun getLotsByIds(ids: List<Long>): List<InventoryLot>
    suspend fun getLotByBuyTxId(buyTxId: Long): InventoryLot?
    suspend fun insert(lot: InventoryLot): Long
    suspend fun updateLots(lots: List<InventoryLot>)
    suspend fun deleteByBuyTxId(buyTxId: Long)
    suspend fun updateSymbolSortOrders(accountId: Long, symbolOrders: Map<String, Int>)
}
