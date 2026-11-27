package tw.com.investlife.domain.model

import androidx.compose.runtime.Immutable

/**
 * 內建台股／ETF 離線搜尋種子資料
 */
@Immutable
data class TwStockSeed(
    val symbol: String,
    val name: String,
    val market: String,
)

/**
 * 台股常用標的離線目錄與部分代碼／名稱搜尋排序輔助（無網路時仍可即時查詢代入）
 */
object TwStockCatalog {

    val seeds: List<TwStockSeed> = listOf(
        // 市值型 / 指數型 / 槓桿反向 ETF
        TwStockSeed("0050", "元大台灣50", "TSE"),
        TwStockSeed("0051", "元大中型100", "TSE"),
        TwStockSeed("0052", "富邦科技", "TSE"),
        TwStockSeed("0053", "元大電子", "TSE"),
        TwStockSeed("0055", "元大MSCI金融", "TSE"),
        TwStockSeed("0056", "元大高股息", "TSE"),
        TwStockSeed("0057", "富邦摩台", "TSE"),
        TwStockSeed("006203", "元大MSCI台灣", "TSE"),
        TwStockSeed("006204", "永豐臺灣加權", "TSE"),
        TwStockSeed("006205", "富邦上証", "TSE"),
        TwStockSeed("006208", "富邦台50", "TSE"),
        TwStockSeed("00631L", "元大台灣50正2", "TSE"),
        TwStockSeed("00632R", "元大台灣50反1", "TSE"),
        TwStockSeed("00646", "元大S&P500", "TSE"),
        TwStockSeed("00662", "富邦NASDAQ", "TSE"),
        TwStockSeed("00663L", "國泰臺灣加權正2", "TSE"),
        TwStockSeed("00664R", "國泰臺灣加權反1", "TSE"),
        TwStockSeed("00670L", "富邦NASDAQ正2", "TSE"),
        TwStockSeed("00671R", "富邦NASDAQ反1", "TSE"),
        TwStockSeed("00675L", "富邦臺灣加權正2", "TSE"),
        TwStockSeed("00676R", "富邦臺灣加權反1", "TSE"),
        TwStockSeed("00679B", "元大美債20年", "OTC"),
        TwStockSeed("00680L", "元大美債20正2", "TSE"),
        TwStockSeed("00685L", "群益臺灣加權正2", "TSE"),
        TwStockSeed("00686R", "群益臺灣加權反1", "TSE"),
        TwStockSeed("00687B", "國泰20年美債", "OTC"),
        TwStockSeed("00692", "富邦公司治理", "TSE"),
        TwStockSeed("00713", "元大台灣高息低波", "TSE"),
        TwStockSeed("00715L", "期街口布蘭特正2", "TSE"),
        TwStockSeed("00720B", "元大投資級公司債", "OTC"),
        TwStockSeed("00733", "富邦臺灣中小", "TSE"),
        TwStockSeed("00757", "統一FANG+", "TSE"),
        TwStockSeed("00830", "國泰費城半導體", "TSE"),
        TwStockSeed("00850", "元大臺灣ESG永續", "TSE"),
        TwStockSeed("00878", "國泰永續高股息", "TSE"),
        TwStockSeed("00881", "國泰台灣科技龍頭", "TSE"),
        TwStockSeed("00891", "中信關鍵半導體", "TSE"),
        TwStockSeed("00892", "富邦台灣半導體", "TSE"),
        TwStockSeed("00900", "富邦特選高股息30", "TSE"),
        TwStockSeed("00912", "中信臺灣智慧50", "TSE"),
        TwStockSeed("00915", "凱基優選高股息30", "TSE"),
        TwStockSeed("00918", "大華優利高填息30", "TSE"),
        TwStockSeed("00919", "群益台灣精選高息", "TSE"),
        TwStockSeed("00922", "國泰台灣領袖50", "TSE"),
        TwStockSeed("00923", "群益台ESG低碳50", "TSE"),
        TwStockSeed("00927", "群益半導體收益", "TSE"),
        TwStockSeed("00929", "復華台灣科技優息", "TSE"),
        TwStockSeed("00934", "中信成長高股息", "TSE"),
        TwStockSeed("00935", "野村臺灣新科技50", "TSE"),
        TwStockSeed("00936", "台新永續高息中小", "TSE"),
        TwStockSeed("00937B", "群益ESG投等債20+", "OTC"),
        TwStockSeed("00939", "統一台灣高息動能", "TSE"),
        TwStockSeed("00940", "元大台灣價值高息", "TSE"),
        TwStockSeed("00941", "中信上游半導體", "TSE"),
        TwStockSeed("00944", "野村趨勢動能高息", "TSE"),
        TwStockSeed("00946", "群益科技高息成長", "TSE"),
        // 熱門權值與成交熱絡個股
        TwStockSeed("1101", "台泥", "TSE"),
        TwStockSeed("1216", "統一", "TSE"),
        TwStockSeed("1301", "台塑", "TSE"),
        TwStockSeed("1303", "南亞", "TSE"),
        TwStockSeed("1513", "中興電", "TSE"),
        TwStockSeed("1519", "華城", "TSE"),
        TwStockSeed("2002", "中鋼", "TSE"),
        TwStockSeed("2301", "光寶科", "TSE"),
        TwStockSeed("2303", "聯電", "TSE"),
        TwStockSeed("2308", "台達電", "TSE"),
        TwStockSeed("2317", "鴻海", "TSE"),
        TwStockSeed("2327", "國巨", "TSE"),
        TwStockSeed("2330", "台積電", "TSE"),
        TwStockSeed("2345", "智邦", "TSE"),
        TwStockSeed("2357", "華碩", "TSE"),
        TwStockSeed("2376", "技嘉", "TSE"),
        TwStockSeed("2379", "瑞昱", "TSE"),
        TwStockSeed("2382", "廣達", "TSE"),
        TwStockSeed("2395", "研華", "TSE"),
        TwStockSeed("2412", "中華電", "TSE"),
        TwStockSeed("2454", "聯發科", "TSE"),
        TwStockSeed("2603", "長榮", "TSE"),
        TwStockSeed("2609", "陽明", "TSE"),
        TwStockSeed("2615", "萬海", "TSE"),
        TwStockSeed("2618", "長榮航", "TSE"),
        TwStockSeed("2880", "華南金", "TSE"),
        TwStockSeed("2881", "富邦金", "TSE"),
        TwStockSeed("2882", "國泰金", "TSE"),
        TwStockSeed("2884", "玉山金", "TSE"),
        TwStockSeed("2885", "元大金", "TSE"),
        TwStockSeed("2886", "兆豐金", "TSE"),
        TwStockSeed("2887", "台新金", "TSE"),
        TwStockSeed("2890", "永豐金", "TSE"),
        TwStockSeed("2891", "中信金", "TSE"),
        TwStockSeed("2892", "第一金", "TSE"),
        TwStockSeed("3008", "大立光", "TSE"),
        TwStockSeed("3017", "奇鋐", "TSE"),
        TwStockSeed("3034", "聯詠", "TSE"),
        TwStockSeed("3037", "欣興", "TSE"),
        TwStockSeed("3045", "台灣大", "TSE"),
        TwStockSeed("3231", "緯創", "TSE"),
        TwStockSeed("3443", "創意", "TSE"),
        TwStockSeed("3661", "世芯-KY", "TSE"),
        TwStockSeed("3711", "日月光投控", "TSE"),
        TwStockSeed("4904", "遠傳", "TSE"),
        TwStockSeed("5871", "中租-KY", "TSE"),
        TwStockSeed("5880", "合庫金", "TSE"),
        TwStockSeed("6505", "台塑化", "TSE"),
        TwStockSeed("6669", "緯穎", "TSE"),
    )

    private data class RankedItem<T>(
        val item: T,
        val score: Int,
        val held: Boolean,
        val recent: Boolean,
        val symbol: String,
    )

    /**
     * 依輸入部分代號或名稱搜尋建議標的：
     * 優先順序為：完全符合代號 > 代號前綴 > 名稱前綴 > 代號包含 > 名稱包含，
     * 同級內優先顯示目前持有中／最近交易股，再依代號長度與字典順序排序。
     */
    fun <T> search(
        query: String,
        items: List<T>,
        symbolOf: (T) -> String,
        nameOf: (T) -> String,
        isHeld: (T) -> Boolean = { false },
        isRecent: (T) -> Boolean = { false },
        limit: Int = 6,
    ): List<T> {
        val q = query.trim()
        if (q.isEmpty() || limit <= 0) return emptyList()

        return items.asSequence()
            .mapNotNull { item ->
                val symbol = symbolOf(item).trim()
                val name = nameOf(item).trim()
                val score = when {
                    symbol.equals(q, ignoreCase = true) -> 0
                    symbol.startsWith(q, ignoreCase = true) -> 1
                    name.startsWith(q, ignoreCase = true) -> 2
                    symbol.contains(q, ignoreCase = true) -> 3
                    name.contains(q, ignoreCase = true) -> 4
                    else -> return@mapNotNull null
                }
                RankedItem(
                    item = item,
                    score = score,
                    held = isHeld(item),
                    recent = isRecent(item),
                    symbol = symbol,
                )
            }
            .sortedWith(
                compareBy<RankedItem<T>> { it.score }
                    .thenBy { !it.held }
                    .thenBy { !it.recent }
                    .thenBy { it.symbol.length }
                    .thenBy { it.symbol },
            )
            .take(limit)
            .map { it.item }
            .toList()
    }
}
