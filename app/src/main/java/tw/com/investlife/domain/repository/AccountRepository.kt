package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.Account

interface AccountRepository {
    fun observeAccounts(): Flow<List<Account>>
    suspend fun getAccountById(accountId: Long): Account?
    suspend fun getAllAccounts(): List<Account>
    suspend fun upsertAccount(account: Account): Long
    suspend fun deleteAccountById(accountId: Long)
}
