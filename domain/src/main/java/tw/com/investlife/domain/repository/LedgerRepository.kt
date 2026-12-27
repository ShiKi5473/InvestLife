package tw.com.investlife.domain.repository

import kotlinx.coroutines.flow.Flow
import tw.com.investlife.domain.model.Ledger

interface LedgerRepository {
    /**
     * 帳本有變動時送出完整的新帳本。
     *
     * 一筆交易會同時改好幾張表，畫面必須從這裡一次取得；分開觀察各張表會短暫混用新舊資料，顯示錯誤的金額。
     * 不可在寫入交易內呼叫，會讀到交易開始前的帳本。
     */
    fun observe(): Flow<Ledger>
}
