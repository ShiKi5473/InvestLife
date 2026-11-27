package tw.com.investlife.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tw.com.investlife.data.local.dao.AccountDao
import tw.com.investlife.data.mapper.toDomain
import tw.com.investlife.data.mapper.toEntity
import tw.com.investlife.domain.model.Account
import tw.com.investlife.domain.repository.AccountRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccountRepositoryImpl @Inject constructor(
    private val dao: AccountDao,
) : AccountRepository {
    override fun observeAccounts(): Flow<List<Account>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun getAccountById(accountId: Long): Account? =
        dao.getById(accountId)?.toDomain()

    override suspend fun getAllAccounts(): List<Account> =
        dao.getAll().map { it.toDomain() }

    override suspend fun upsertAccount(account: Account): Long =
        dao.upsert(account.toEntity())

    override suspend fun deleteAccountById(accountId: Long) =
        dao.deleteById(accountId)
}
