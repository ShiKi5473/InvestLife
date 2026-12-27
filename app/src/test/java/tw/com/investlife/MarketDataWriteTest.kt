package tw.com.investlife

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import tw.com.investlife.data.local.InvestLifeDatabase
import tw.com.investlife.data.repository.StockQuoteRepositoryImpl
import tw.com.investlife.domain.model.StockQuote
import java.math.BigDecimal
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class MarketDataWriteTest {
    private val statements = CopyOnWriteArrayList<String>()
    private val database = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        InvestLifeDatabase::class.java,
    ).setQueryCallback({ sql, _ -> statements += sql }, { it.run() }).build()

    @After
    fun tearDown() = database.close()

    /** 報價與收盤價每天要更新數千筆，已有的資料不可以先新增失敗再改用更新 */
    @Test
    fun rewritingMarketData_replacesEachRowWithOneStatement() = runBlocking {
        fun quotes(price: Int) = (1..50).map {
            StockQuote("$it", "股票$it", "TSE", BigDecimal(price), BigDecimal(price), BigDecimal.ZERO, BigDecimal.ZERO)
        }
        val repository = StockQuoteRepositoryImpl(database.stockQuoteCacheDao())
        repository.upsertQuotes(quotes(price = 10))
        statements.clear()
        repository.upsertQuotes(quotes(price = 20))

        assertEquals(50, statements.count { "stock_quote_cache" in it })
        assertEquals(List(50) { BigDecimal(20) }, repository.observeAllQuotes().first().map { it.lastPrice })
    }
}
