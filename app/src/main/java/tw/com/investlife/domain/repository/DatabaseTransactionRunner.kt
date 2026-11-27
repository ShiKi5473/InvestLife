package tw.com.investlife.domain.repository

/**
 * 抽象資料庫交易執行器，讓 Domain UseCase 能在原子性資料庫交易中執行複合操作而不直接依賴 Room API。
 */
interface DatabaseTransactionRunner {
    suspend operator fun <T> invoke(block: suspend () -> T): T
}
