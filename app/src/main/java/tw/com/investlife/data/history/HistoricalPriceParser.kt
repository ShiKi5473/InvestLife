package tw.com.investlife.data.history

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 解析證交所 STOCK_DAY 與櫃買中心 tradingStock 的「個股日成交資訊」月資料。
 *
 * 回傳值：
 * - `null`：回應不是預期格式（例如被擋時回傳的 HTML），呼叫端應停止並稍後重試
 * - 空清單：該月份查無資料（尚未上市、已下市、該月無交易或早於交易所提供的範圍）
 * - 非空清單：(交易日, 收盤價)，收盤價為「--」等無成交的日子會被略過
 */
internal object HistoricalPriceParser {

    private const val CLOSE_FIELD = "收盤價"
    private const val DEFAULT_CLOSE_INDEX = 6

    /** 證交所只提供 99 年 1 月 4 日起的資料，更早的月份會回覆「查詢日期小於…」 */
    private val NO_DATA_KEYWORDS = listOf("沒有符合條件", "查詢日期小於")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseTwse(body: String): List<Pair<LocalDate, BigDecimal>>? {
        val root = parseObject(body) ?: return null
        val stat = root["stat"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
        if (NO_DATA_KEYWORDS.any { it in stat }) return emptyList()
        if (stat != "OK") return null
        val closeIndex = closeIndexOf(root["fields"] as? JsonArray)
        val rows = root["data"] as? JsonArray ?: return emptyList()
        return parseRows(rows, closeIndex)
    }

    fun parseTpex(body: String): List<Pair<LocalDate, BigDecimal>>? {
        val root = parseObject(body) ?: return null
        val tables = root["tables"] as? JsonArray ?: return null
        val table = tables.firstOrNull() as? JsonObject ?: return emptyList()
        val closeIndex = closeIndexOf(table["fields"] as? JsonArray)
        val rows = table["data"] as? JsonArray ?: return emptyList()
        return parseRows(rows, closeIndex)
    }

    private fun parseObject(body: String): JsonObject? =
        runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()

    private fun closeIndexOf(fields: JsonArray?): Int =
        fields?.indexOfFirst { it.jsonPrimitive.contentOrNullSafe() == CLOSE_FIELD }
            ?.takeIf { it >= 0 }
            ?: DEFAULT_CLOSE_INDEX

    private fun parseRows(rows: JsonArray, closeIndex: Int): List<Pair<LocalDate, BigDecimal>> =
        rows.mapNotNull { row ->
            val cells = runCatching { row.jsonArray }.getOrNull() ?: return@mapNotNull null
            val date = cells.getOrNull(0)?.jsonPrimitive?.contentOrNullSafe()?.let(::parseDate)
                ?: return@mapNotNull null
            val close = cells.getOrNull(closeIndex)?.jsonPrimitive?.contentOrNullSafe()?.let(::parseDecimal)
                ?: return@mapNotNull null
            date to close
        }

    /** 支援民國「114/06/02」與西元「2025/06/02」 */
    internal fun parseDate(raw: String): LocalDate? {
        val parts = raw.trim().split("/")
        if (parts.size != 3) return null
        return runCatching {
            val year = parts[0].toInt().let { if (it < 1911) it + 1911 else it }
            LocalDate.of(year, parts[1].toInt(), parts[2].toInt())
        }.getOrNull()
    }

    internal fun parseDecimal(raw: String): BigDecimal? {
        val cleaned = raw.trim().replace(",", "")
        if (cleaned.isEmpty() || cleaned.all { it == '-' }) return null
        return cleaned.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
    }

    private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
        runCatching { content }.getOrNull()
}
