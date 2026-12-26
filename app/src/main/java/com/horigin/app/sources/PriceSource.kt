package com.horigin.app.sources

import com.horigin.app.core.Lang
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * SJC gold and Petrolimex fuel prices, read from the tables of webgia.com.
 * ponytail: it reads a web page, so a new page layout means no price (never a wrong one: see the checks);
 * move to a real price feed if one without a key turns up.
 */
internal object PriceSource {
    /** VND per lượng, whatever unit the page uses. */
    data class Gold(val buy: Long, val sell: Long)

    /** VND per litre in price zones 1 and 2. */
    data class Fuel(val name: String, val zone1: Int, val zone2: Int) {
        fun price(zone: Int): Int = if (zone == 2) zone2 else zone1

        /** [name] is what the price page writes, in Vietnamese. */
        val label: String get() = Lang.pick(
            name, name.replace("Xăng", "Petrol").replace("Dầu DO", "Diesel").replace("Dầu hỏa", "Kerosene").replace("Dầu", "Oil"),
        )
    }

    private const val GOLD_URL = "https://webgia.com/gia-vang/sjc/"
    private const val FUEL_URL = "https://webgia.com/gia-xang-dau/petrolimex/"
    private const val DOWNLOAD_MS = 30 * 60_000L
    private const val RETRY_MS = 5 * 60_000L

    /** Anything outside is a changed page, not a price. */
    private val GOLD_RANGE = 30_000_000L..900_000_000L
    private val FUEL_RANGE = 5_000..90_000

    private val TABLE = Regex("<table\\b[^>]*>(.*?)</table>", RegexOption.DOT_MATCHES_ALL)
    private val ROW = Regex("<tr\\b[^>]*>(.*?)</tr>", RegexOption.DOT_MATCHES_ALL)
    private val CELL = Regex("<t[hd]\\b[^>]*>(.*?)</t[hd]>", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("<[^>]+>")
    private val SPACE = Regex("(\\s|&nbsp;)+")
    private val NUMBER = Regex("\\d{1,3}(\\.\\d{3})+")
    private val UNIT = Regex("Đơn vị\\s*:\\s*đồng\\s*/\\s*(chỉ|lượng)", RegexOption.IGNORE_CASE)
    private val RON95_3 = Regex("RON\\s*95.*(mức 3|III)", RegexOption.IGNORE_CASE)

    private val _gold = MutableStateFlow<Gold?>(null)
    val gold: StateFlow<Gold?> = _gold
    private val _fuels = MutableStateFlow<List<Fuel>>(emptyList())
    val fuels: StateFlow<List<Fuel>> = _fuels

    /** Time of the last good and of the last failed download. */
    private class Times(var goodAt: Long = 0L, var failedAt: Long = 0L)

    private val goldTimes = Times()
    private val fuelTimes = Times()

    fun isDue(now: Long, goodAt: Long, failedAt: Long): Boolean =
        now - goodAt !in 0 until DOWNLOAD_MS && now - failedAt !in 0 until RETRY_MS

    suspend fun refreshGold(now: Long = System.currentTimeMillis()) = refresh(goldTimes, now, GOLD_URL) { page ->
        parseGold(page)?.also { _gold.value = it } != null
    }

    suspend fun refreshFuel(now: Long = System.currentTimeMillis()) = refresh(fuelTimes, now, FUEL_URL) { page ->
        parseFuel(page).also { if (it.isNotEmpty()) _fuels.value = it }.isNotEmpty()
    }

    private suspend fun refresh(times: Times, now: Long, url: String, take: (String) -> Boolean) {
        if (!isDue(now, times.goodAt, times.failedAt)) return
        if (Http.text(url, "Price")?.let(take) == true) times.goodAt = now else times.failedAt = now
    }

    /** SJC bars. The page has printed prices per chỉ and per lượng; without a stated unit there is no price. */
    fun parseGold(html: String): Gold? {
        val perLuong = when (UNIT.find(plain(html))?.groupValues?.get(1)?.lowercase()) {
            "chỉ" -> 10
            "lượng" -> 1
            else -> return null
        }
        return rows(html).firstNotNullOfOrNull { cells ->
            val i = cells.indexOfFirst { it.contains("SJC") && it.contains("1L") }
            val buy = cells.getOrNull(i + 1)?.let(::number)
            val sell = cells.getOrNull(i + 2)?.let(::number)
            if (i < 0 || buy == null || sell == null) return@firstNotNullOfOrNull null
            Gold(buy * perLuong, sell * perLuong).takeIf { it.buy in GOLD_RANGE && it.sell in GOLD_RANGE && it.buy <= it.sell }
        }
    }

    fun parseFuel(html: String): List<Fuel> = rows(html).mapNotNull { cells ->
        if (cells.size != 3 || !(cells[0].startsWith("Xăng") || cells[0].startsWith("Dầu"))) return@mapNotNull null
        val zone1 = number(cells[1])?.toInt() ?: return@mapNotNull null
        val zone2 = number(cells[2])?.toInt() ?: return@mapNotNull null
        Fuel(cells[0], zone1, zone2).takeIf { zone1 in FUEL_RANGE && zone2 in FUEL_RANGE }
    }.distinctBy { it.name }

    /** The petrol most bikes and cars take: RON 95 level 3, or any RON 95 when the names change again. */
    fun mainFuel(list: List<Fuel>): Fuel? =
        list.firstOrNull { RON95_3.containsMatchIn(it.name) } ?: list.firstOrNull { it.name.contains("RON 95") }

    /** "134,5tr" (one decimal), or "134,25tr" when that is needed to be exact; in English "134.5M". */
    fun millions(vnd: Long): String {
        val hundredths = Math.round(vnd / 10_000.0)
        val whole = hundredths / 100
        val rest = "%02d".format(java.util.Locale.ROOT, hundredths % 100).trimEnd('0')
        return if (rest.isEmpty()) whole.toString() + Lang.pick("tr", "M") else Lang.pick("$whole,${rest}tr", "$whole.${rest}M")
    }

    /** "18.040đ", in English "18,040đ". */
    fun dong(vnd: Int): String {
        val text = "%,d".format(java.util.Locale.ROOT, vnd) + "đ"
        return Lang.pick(text.replace(',', '.'), text)
    }

    private fun rows(html: String): List<List<String>> = TABLE.findAll(html).flatMap { t ->
        ROW.findAll(t.groupValues[1]).map { r -> CELL.findAll(r.groupValues[1]).map { plain(it.groupValues[1]) }.toList() }
    }.toList()

    private fun plain(html: String): String = html.replace(TAG, " ").replace(SPACE, " ").trim()

    private fun number(cell: String): Long? =
        cell.takeIf { NUMBER.matches(it) }?.replace(".", "")?.toLongOrNull()
}
