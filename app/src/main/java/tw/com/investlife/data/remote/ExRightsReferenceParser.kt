package tw.com.investlife.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import tw.com.investlife.data.history.HistoricalPriceParser
import java.math.BigDecimal

/**
 * 解析證交所 TWT49U 與櫃買中心 exDailyQ 的「除權除息計算結果表」，取得除權息當日計算漲跌的基準價。
 *
 * 回傳以股票代號為鍵的基準價；當日沒有除權息標的時為空，回應不是預期格式時為 `null`。
 */
internal object ExRightsReferenceParser {

    private const val NO_DATA_KEYWORD = "沒有符合條件"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseTwse(body: String): Map<String, BigDecimal>? {
        val root = parseObject(body) ?: return null
        val stat = root["stat"].text().orEmpty()
        if (stat.contains(NO_DATA_KEYWORD)) return emptyMap()
        if (stat != "OK") return null
        return parseTable(root, symbolField = "股票代號", referenceField = "開盤競價基準")
    }

    fun parseTpex(body: String): Map<String, BigDecimal>? {
        val tables = parseObject(body)?.get("tables") as? JsonArray ?: return null
        val table = tables.firstOrNull() as? JsonObject ?: return emptyMap()
        return parseTable(table, symbolField = "代號", referenceField = "開始交易基準價")
    }

    private fun parseTable(table: JsonObject, symbolField: String, referenceField: String): Map<String, BigDecimal>? {
        val rows = table["data"] as? JsonArray ?: return emptyMap()
        if (rows.isEmpty()) return emptyMap()
        val fields = (table["fields"] as? JsonArray)?.map { it.text()?.trim() } ?: return null
        val symbolIndex = fields.indexOf(symbolField)
        val referenceIndex = fields.indexOf(referenceField)
        // 欄位名稱改變時寧可不用，也不要讀到別欄的價格
        if (symbolIndex < 0 || referenceIndex < 0) return null
        return rows.mapNotNull { row ->
            val cells = row as? JsonArray ?: return@mapNotNull null
            val symbol = cells.getOrNull(symbolIndex).text()?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
            val reference = cells.getOrNull(referenceIndex).text()?.let(HistoricalPriceParser::parseDecimal)
            if (symbol != null && reference != null) symbol to reference else null
        }.toMap()
    }

    private fun parseObject(body: String): JsonObject? =
        runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()

    private fun Any?.text(): String? = (this as? JsonPrimitive)?.content
}
