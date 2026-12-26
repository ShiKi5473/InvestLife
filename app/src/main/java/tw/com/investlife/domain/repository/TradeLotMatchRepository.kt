package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.TradeLotMatch

interface TradeLotMatchRepository {
    fun observeAll(): Flow<List<TradeLotMatch>>
    fun observeByAccount(accountId: Long): Flow<List<TradeLotMatch>>
    suspend fun getByAccount(accountId: Long): List<TradeLotMatch>
    suspend fun insertAll(matches: List<TradeLotMatch>)
    suspend fun deleteByAccountAndSymbol(accountId: Long, stockSymbol: String)
}
