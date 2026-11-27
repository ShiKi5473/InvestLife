package tw.com.investlife.data.local

import androidx.room.withTransaction
import tw.com.investlife.domain.repository.DatabaseTransactionRunner
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomTransactionRunner @Inject constructor(
    private val database: InvestLifeDatabase,
) : DatabaseTransactionRunner {
    override suspend operator fun <T> invoke(block: suspend () -> T): T =
        database.withTransaction { block() }
}
