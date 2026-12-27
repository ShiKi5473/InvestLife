package tw.com.investlife

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteFullException
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tw.com.investlife.domain.usecase.InsufficientInventoryException
import tw.com.investlife.util.toUserMessage
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class UserMessageTest {

    @Serializable
    private data class Note(val count: Int)

    @Test
    fun messagesWrittenByApp_areShownAsIs() {
        assertEquals("庫存股數不足", InsufficientInventoryException("庫存股數不足").toUserMessage("操作失敗"))
        assertEquals("請選擇帳戶", IllegalArgumentException("請選擇帳戶").toUserMessage("操作失敗"))
    }

    @Test
    fun knownSystemErrors_areExplainedInPlainChinese() {
        val offline = "連線失敗，請檢查網路後再試一次"
        assertEquals(offline, UnknownHostException("Unable to resolve host").toUserMessage("操作失敗"))
        assertEquals(offline, ConnectException("Connection refused").toUserMessage("操作失敗"))
        assertEquals(offline, SocketTimeoutException("timeout").toUserMessage("操作失敗"))

        val full = "手機儲存空間不足，請清出空間後再試一次"
        assertEquals(full, SQLiteFullException("database or disk is full").toUserMessage("操作失敗"))
        assertEquals(full, IOException("write failed: ENOSPC (No space left on device)").toUserMessage("操作失敗"))
        assertEquals("無法開啟檔案，可能已被移動或刪除", FileNotFoundException("備份.json").toUserMessage("操作失敗"))
    }

    @Test
    fun causeIsUsed_whenOuterExceptionSaysNothing() {
        val wrapped = RuntimeException("Request failed", UnknownHostException("Unable to resolve host"))
        assertEquals("連線失敗，請檢查網路後再試一次", wrapped.toUserMessage("操作失敗"))
    }

    @Test
    fun parseErrors_neverShowFileContent() {
        val content = """{"count":"我的帳戶"}"""
        val error = runCatching { Json.decodeFromString<Note>(content) }.exceptionOrNull()!!
        val message = error.toUserMessage("操作失敗")
        assertEquals("檔案內容無法讀取，可能選錯檔案，或檔案已經損壞", message)
        assertFalse("我的帳戶" in message)
    }

    @Test
    fun systemErrorsQuotingChineseInput_areNotTreatedAsAppMessages() {
        val badDate = runCatching { LocalDate.parse("2026年1月5日") }.exceptionOrNull()!!
        assertTrue(badDate.toUserMessage("日期不正確").startsWith("日期不正確（"))
        val badNumber = runCatching { "一千".toLong() }.exceptionOrNull()!!
        assertTrue(badNumber.toUserMessage("金額不正確").startsWith("金額不正確（"))
    }

    @Test
    fun unknownErrors_keepShortTechnicalDetail() {
        assertEquals(
            "儲存失敗（FOREIGN KEY constraint failed）",
            SQLiteConstraintException("FOREIGN KEY constraint failed\nat line 2").toUserMessage("儲存失敗"),
        )
        assertEquals("儲存失敗（NullPointerException）", NullPointerException().toUserMessage("儲存失敗"))
        assertEquals("儲存失敗（${"x".repeat(80)}）", RuntimeException("x".repeat(500)).toUserMessage("儲存失敗"))
    }
}
