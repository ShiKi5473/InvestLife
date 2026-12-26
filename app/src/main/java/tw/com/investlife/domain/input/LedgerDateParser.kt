package tw.com.investlife.domain.input

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Period
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/**
 * 記帳語句中的一段日期描述。[date] 為 null 代表看得出在講日期，但無法確定是哪一天。
 *
 * @property upcoming 沒寫年份（或月份）而且最近就會到的那一天。今天 12/26 說「12/28」時，
 * [date] 是去年 12/28、[upcoming] 是今年 12/28，兩種都說得通，由呼叫端依記錄種類決定並提醒使用者。
 */
data class SpokenDate(
    val date: LocalDate?,
    val rawText: String,
    val range: IntRange,
    val upcoming: LocalDate? = null,
)

/**
 * 繁體中文日期語句解析（純函式，今天由呼叫端傳入）。
 *
 * 帳本只記已經發生的事，所以沒寫年份的日期一律取今天以前最近的一次；
 * 「前兩天」「上個月」這類說不準的講法只回報找到，不猜日期。
 */
object LedgerDateParser {

    fun find(text: String, today: LocalDate): SpokenDate? {
        for (pattern in PATTERNS) {
            for (match in pattern.regex.findAll(text)) {
                val resolved = pattern.resolve(match, today)
                if (resolved == null && pattern.skipWhenInvalid) continue
                return SpokenDate(
                    date = resolved,
                    rawText = match.value.trim(),
                    range = match.range,
                    upcoming = resolved?.let { upcomingOccurrence(it, pattern.repeatsEvery, today) },
                )
            }
        }
        return null
    }

    /**
     * 今天以前（含今天）最近一次的 [month] 月 [day] 日；一年內沒有這一天時回傳 null。
     */
    fun latestMonthDay(month: Int, day: Int, today: LocalDate): LocalDate? =
        listOf(today.year, today.year - 1)
            .mapNotNull { year -> dateOrNull(year, month, day) }
            .firstOrNull { !it.isAfter(today) }

    /**
     * 沒寫年份的日期若再過不久就到，也可能是在講還沒到的那一次。
     */
    fun upcomingMonthDay(latest: LocalDate, today: LocalDate): LocalDate? =
        upcomingOccurrence(latest, Period.ofYears(1), today)

    private fun upcomingOccurrence(latest: LocalDate, repeatsEvery: Period?, today: LocalDate): LocalDate? {
        val next = latest.plus(repeatsEvery ?: return null)
        return next.takeIf { it.isAfter(today) && !it.isAfter(today.plusDays(UPCOMING_DAYS)) }
    }

    /**
     * 民國年（1–250）換算為西元年，其餘原樣回傳。
     */
    fun toGregorianYear(year: Int): Int = if (year in 1..250) year + 1911 else year

    fun dateOrNull(year: Int, month: Int, day: Int): LocalDate? =
        runCatching { LocalDate.of(year, month, day) }.getOrNull()

    private class DatePattern(
        val regex: Regex,
        // 數字組合不像日期時當作沒看到，留給後面的規則或金額解析
        val skipWhenInvalid: Boolean = false,
        // 沒寫年份或月份的日期每隔多久會再出現一次
        val repeatsEvery: Period? = null,
        val resolve: (MatchResult, LocalDate) -> LocalDate?,
    )

    private fun number(raw: String): Int? = ChineseNumberParser.parse(raw)?.toInt()

    private fun explicitYear(raw: String, isRoc: Boolean): Int? {
        val value = raw.toIntOrNull() ?: return null
        return when {
            isRoc || raw.length == 3 -> value + 1911
            raw.length == 4 -> value
            // 兩位數年份分不出是西元後兩碼還是民國年
            else -> null
        }
    }

    private fun relativeYear(word: String, today: LocalDate): Int = when (word) {
        "去年" -> today.year - 1
        "前年" -> today.year - 2
        else -> today.year
    }

    private fun latestDayOfMonth(day: Int, today: LocalDate): LocalDate? {
        val thisMonth = YearMonth.from(today)
        val month = if (day <= today.dayOfMonth) thisMonth else thisMonth.minusMonths(1)
        return dateOrNull(month.year, month.monthValue, day)
    }

    private fun weekdayOf(raw: String): DayOfWeek? = when (raw) {
        "一", "1" -> DayOfWeek.MONDAY
        "二", "2" -> DayOfWeek.TUESDAY
        "三", "3" -> DayOfWeek.WEDNESDAY
        "四", "4" -> DayOfWeek.THURSDAY
        "五", "5" -> DayOfWeek.FRIDAY
        "六", "6" -> DayOfWeek.SATURDAY
        "日", "天", "7" -> DayOfWeek.SUNDAY
        else -> null
    }

    private fun resolveWeekday(prefix: String, weekday: DayOfWeek, today: LocalDate): LocalDate? {
        val thisWeek = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).with(weekday)
        return when (prefix) {
            "上上" -> thisWeek.minusWeeks(2)
            "上" -> thisWeek.minusWeeks(1)
            "下" -> thisWeek.plusWeeks(1)
            "下下" -> thisWeek.plusWeeks(2)
            "這", "本" -> thisWeek.takeIf { !it.isAfter(today) }
            else -> today.with(TemporalAdjusters.previousOrSame(weekday))
        }
    }

    // 差不到一個月就到的日期，才算「可能在講還沒到的那一次」
    private const val UPCOMING_DAYS = 31L

    private const val CN = "一二三四五六七八九十"
    private const val WEEK = "(?:週|周|星期|禮拜)"

    // 先比對資訊最完整的寫法，避免「去年12/31」只被當成「12/31」
    private val PATTERNS = listOf(
        DatePattern(
            Regex("""(?<![\d/.-])(民國|西元)?\s*(\d{2,4})([/.-])(\d{1,2})\3(\d{1,2})(?![\d/-])"""),
        ) { m, _ ->
            explicitYear(m.groupValues[2], isRoc = m.groupValues[1] == "民國")
                ?.let { dateOrNull(it, m.groupValues[4].toInt(), m.groupValues[5].toInt()) }
        },
        DatePattern(
            Regex("""(?<!\d)(民國|西元)?\s*(\d{2,4})\s*年\s*(\d{1,2}|[$CN]{1,2})\s*月\s*(\d{1,2}|[$CN]{1,3})\s*[日號]?"""),
        ) { m, _ ->
            val year = explicitYear(m.groupValues[2], isRoc = m.groupValues[1] == "民國")
            val month = number(m.groupValues[3])
            val day = number(m.groupValues[4])
            if (year != null && month != null && day != null) dateOrNull(year, month, day) else null
        },
        DatePattern(
            Regex("""(?<![\d.,])(20\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])(?![\d.,]|\s*[元塊萬張股])"""),
            skipWhenInvalid = true,
        ) { m, _ ->
            dateOrNull(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        },
        DatePattern(
            Regex("""(今年|去年|前年)的?\s*(?:(\d{1,2})[/-](\d{1,2})(?!\d)|(\d{1,2}|[$CN]{1,2})\s*月\s*(\d{1,2}|[$CN]{1,3})\s*[日號]?)"""),
        ) { m, today ->
            val month = number(m.groupValues[2].ifEmpty { m.groupValues[4] })
            val day = number(m.groupValues[3].ifEmpty { m.groupValues[5] })
            if (month != null && day != null) dateOrNull(relativeYear(m.groupValues[1], today), month, day) else null
        },
        DatePattern(
            Regex("""(這個月|本月|上個月|上月)的?\s*(\d{1,2}|[$CN]{1,3})\s*[日號]"""),
        ) { m, today ->
            val month = YearMonth.from(today).minusMonths(if (m.groupValues[1].startsWith("上")) 1 else 0)
            number(m.groupValues[2])?.let { dateOrNull(month.year, month.monthValue, it) }
        },
        DatePattern(
            Regex("""(?<![\d$CN])(\d{1,2}|[$CN]{1,2})\s*月\s*(\d{1,2}|[$CN]{1,3})\s*[日號]"""),
            repeatsEvery = Period.ofYears(1),
        ) { m, today ->
            val month = number(m.groupValues[1])
            val day = number(m.groupValues[2])
            if (month != null && day != null) latestMonthDay(month, day, today) else null
        },
        DatePattern(
            Regex("""(?<!\d)(\d{1,2})\s*月\s*(\d{1,2})(?!\d|\s*[張股元塊萬])"""),
            repeatsEvery = Period.ofYears(1),
        ) { m, today ->
            latestMonthDay(m.groupValues[1].toInt(), m.groupValues[2].toInt(), today)
        },
        DatePattern(
            // 「1/2張」是半張，不是一月二日
            Regex("""(?<![\d/.])(\d{1,2})/(\d{1,2})(?![\d/]|\s*[張股])"""),
            repeatsEvery = Period.ofYears(1),
        ) { m, today ->
            latestMonthDay(m.groupValues[1].toInt(), m.groupValues[2].toInt(), today)
        },
        DatePattern(
            Regex("""(?<!\S)(\d{1,2})-(\d{1,2})(?![\d-]|\s*[張股元塊萬年])"""),
            skipWhenInvalid = true,
            repeatsEvery = Period.ofYears(1),
        ) { m, today ->
            latestMonthDay(m.groupValues[1].toInt(), m.groupValues[2].toInt(), today)
        },
        DatePattern(
            Regex("""(上上|上|這|本|下下|下)?個?$WEEK([一二三四五六日天]|[1-7](?!\d|\s*[張股元塊]))"""),
        ) { m, today ->
            weekdayOf(m.groupValues[2])?.let { resolveWeekday(m.groupValues[1], it, today) }
        },
        DatePattern(
            Regex("""(\d{1,3}|[${CN}兩]{1,3})\s*[天日]\s*[之以]?前(?![天日])"""),
        ) { m, today ->
            number(m.groupValues[1])?.let { today.minusDays(it.toLong()) }
        },
        DatePattern(
            Regex("""前\s*[\d${CN}兩幾]{1,2}\s*[天日]|幾\s*[天日]前|[\d${CN}兩幾]{1,3}\s*個?(?:$WEEK|月|年)\s*[之以]?前(?![天日])"""),
        ) { _, _ -> null },
        DatePattern(Regex("大前[天日]")) { _, today -> today.minusDays(3) },
        DatePattern(Regex("前[天日]")) { _, today -> today.minusDays(2) },
        DatePattern(Regex("昨[天日晚早夜]")) { _, today -> today.minusDays(1) },
        DatePattern(Regex("今[天日晚早晨]|剛剛|剛才")) { _, today -> today },
        DatePattern(Regex("大後[天日]")) { _, today -> today.plusDays(3) },
        DatePattern(Regex("後[天日]")) { _, today -> today.plusDays(2) },
        DatePattern(Regex("明[天日]")) { _, today -> today.plusDays(1) },
        DatePattern(
            Regex("""(?<![\d.,/月$CN-])(\d{1,2}|[$CN]{1,3})\s*(?:號|日(?!月光))"""),
            repeatsEvery = Period.ofMonths(1),
        ) { m, today ->
            number(m.groupValues[1])?.let { latestDayOfMonth(it, today) }
        },
        DatePattern(
            Regex("""(?:上上|上|這|本)個?${WEEK}末?|[週周]末|(?:上個?|這個?|本)月[初底]?|(?:\d{1,2}|[$CN]{1,2})月份?|[月年][初底]|今年|去年|前年|前陣子|下個?(?:$WEEK|月)"""),
        ) { _, _ -> null },
    )
}
