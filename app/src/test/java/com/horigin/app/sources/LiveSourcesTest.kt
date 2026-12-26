package com.horigin.app.sources

import com.horigin.app.overlay.CameraWatch
import com.horigin.app.sources.FootballSource.Phase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The answers in `resources` are cut from real ones of 2026-12-23. */
class LiveSourcesTest {
    private val before = java.util.Locale.getDefault()

    @org.junit.Before
    fun vietnamese() = java.util.Locale.setDefault(java.util.Locale.forLanguageTag("vi"))

    @org.junit.After
    fun restore() = java.util.Locale.setDefault(before)

    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private val min = 60_000L

    @Before
    fun reset() = ChargeSource.clear()

    @Test
    fun goldIsPerLuongWhateverThePageUses() {
        val page = res("webgia_gold.html")
        assertEquals(PriceSource.Gold(130_500_000L, 134_500_000L), PriceSource.parseGold(page))
        val row = "<table><tr><td>Vàng SJC 1L, 10L, 1KG</td><td>130.500.000</td><td>134.500.000</td></tr></table>"
        assertEquals(PriceSource.Gold(130_500_000L, 134_500_000L), PriceSource.parseGold("Đơn vị: đồng / lượng $row"))
        assertNull("no unit, no price", PriceSource.parseGold(row))
        assertNull("wrong unit would be ten times too much", PriceSource.parseGold("Đơn vị: đồng / chỉ $row"))
        assertNull("hidden prices", PriceSource.parseGold("Đơn vị: đồng / chỉ " + row.replace(Regex("\\d+\\.\\d+\\.\\d+"), "webgia.com")))
        assertNull(PriceSource.parseGold(""))
    }

    @Test
    fun fuelPricesOfBothZones() {
        val list = PriceSource.parseFuel(res("webgia_fuel.html"))
        assertEquals(6, list.size)
        val main = PriceSource.mainFuel(list)!!
        assertEquals("Xăng E10 RON 95 mức 3", main.name)
        assertEquals(18_040, main.price(1))
        assertEquals(18_400, main.price(2))
        assertTrue(PriceSource.parseFuel("<html>bảo trì</html>").isEmpty())
        assertEquals("Xăng RON 95-III", PriceSource.mainFuel(listOf(PriceSource.Fuel("Xăng RON 95-V", 1, 1), PriceSource.Fuel("Xăng RON 95-III", 1, 1)))!!.name)
    }

    @Test
    fun pricesFitTheChip() {
        assertEquals("134,5tr", PriceSource.millions(134_500_000L))
        assertEquals("134,05tr", PriceSource.millions(134_050_000L))
        assertEquals("135tr", PriceSource.millions(135_000_000L))
        assertEquals("0,5tr", PriceSource.millions(500_000L))
        assertEquals("18.040đ", PriceSource.dong(18_040))
    }

    @Test
    fun pricesEveryHalfHourAndRetryAfterFiveMinutes() {
        val t = 1_000_000_000L
        assertTrue(PriceSource.isDue(t, 0L, 0L))
        assertFalse(PriceSource.isDue(t, t - 29 * min, 0L))
        assertTrue(PriceSource.isDue(t, t - 30 * min, 0L))
        assertFalse(PriceSource.isDue(t, 0L, t - 4 * min))
        assertTrue(PriceSource.isDue(t, 0L, t - 5 * min))
    }

    @Test
    fun readsEveryShapeOfAMatch() {
        val next = FootballSource.nextOf(JSONObject(res("espn_team.json")))!!
        assertEquals("360", next.home.id)
        assertEquals("NFO", next.away.abbr)
        assertEquals("pre", next.state)
        assertNull(next.home.goals)
        assertEquals("2026-12-27T16:30:00Z", java.time.Instant.ofEpochMilli(next.startMs).toString())
        assertEquals("English Premier League", next.league)
        val over = FootballSource.parseMatch(JSONObject(res("espn_match.json")))!!
        assertEquals(listOf("ARS", 3, "MAN", 2, true), listOf(over.home.abbr, over.home.goals, over.away.abbr, over.away.goals, over.completed))
        assertNull(FootballSource.parseMatch(JSONObject("{}")))
        assertNull(FootballSource.nextOf(JSONObject("{\"team\":{}}")))
        val board = JSONObject(res("espn_board.json"))
        assertNull("over is not live", FootballSource.liveOf(board, "110"))
        board.getJSONArray("events").getJSONObject(0).getJSONObject("status").getJSONObject("type").put("state", "in").put("completed", false)
        assertNotNull(FootballSource.liveOf(board, "110"))
        assertNull(FootballSource.liveOf(board, "360"))
    }

    @Test
    fun matchShowsFromAQuarterBeforeToTenMinutesAfter() {
        val kick = 1_000_000_000L
        val side = FootballSource.Side("1", "MAN", "Man Utd", null)
        val pre = FootballSource.Match("9", kick, "pre", "STATUS_SCHEDULED", false, "", side, side)
        val live = pre.copy(state = "in")
        val over = pre.copy(state = "post", completed = true)
        assertEquals(Phase.FAR, FootballSource.phase(kick - 16 * min, pre))
        assertEquals(Phase.SOON, FootballSource.phase(kick - 15 * min, pre))
        assertEquals(Phase.SOON, FootballSource.phase(kick + 10 * min, pre))
        assertEquals(Phase.VOID, FootballSource.phase(kick + 200 * min, pre))
        assertEquals(Phase.LIVE, FootballSource.phase(kick + 50 * min, live))
        assertEquals(Phase.VOID, FootballSource.phase(kick + 301 * min, live))
        assertEquals(Phase.DONE, FootballSource.phase(kick + 110 * min, over))
        assertEquals("postponed", Phase.VOID, FootballSource.phase(kick, pre.copy(state = "post")))

        val t = kick + 50 * min
        assertTrue(FootballSource.shows(t, live, read = t - min, done = 0L))
        assertFalse("old score", FootballSource.shows(t, live, read = t - 6 * min, done = 0L))
        assertTrue(FootballSource.shows(t, over, read = t, done = t - 9 * min))
        assertFalse(FootballSource.shows(t, over, read = t, done = t - 10 * min))
        assertFalse(FootballSource.shows(kick - 60 * min, pre, read = 0L, done = 0L))

        assertEquals(min, FootballSource.waitMs(t, live))
        assertEquals("wakes at the quarter", 5 * min, FootballSource.waitMs(kick - 20 * min, pre))
        assertEquals("asks again each hour", 60 * min, FootballSource.waitMs(kick - 3000 * min, pre))
        assertEquals("on time for the kick-off", 2 * min, FootballSource.waitMs(kick - 2 * min, pre))
    }

    /** The list inside the app: every league of the picker has its teams, and a line survives the settings. */
    @Test
    fun everyLeagueHasItsTeamsInTheApp() {
        val all = FootballSource.parseTeams(java.io.File("src/main/res/raw/football_teams.txt").readText())
        assertEquals(FootballSource.LEAGUES.map { it.slug }, all.keys.toList())
        all.forEach { (league, teams) ->
            assertTrue(league, teams.size >= 8)
            assertEquals(league, teams.size, teams.map { it.id }.toSet().size)
            teams.forEach { assertEquals(it, FootballSource.Team.of(it.line())) }
        }
        assertEquals(FootballSource.Team("7349", "VIE", "Vietnam"), all.getValue("aff.championship").first { it.name == "Vietnam" })
        // The same team is the same line in every league, or it could be chosen twice.
        all.values.flatten().groupBy { it.id }.forEach { (id, same) -> assertEquals(id, 1, same.toSet().size) }
        assertNull(FootballSource.Team.of("360"))
    }

    /** From an hour before the match to its end, and what a source that does not answer does to it. */
    @Test
    fun followsAMatchFromBeforeToAfter() = runBlocking {
        val next = JSONObject(res("espn_team.json"))
        val event = next.getJSONObject("team").getJSONArray("nextEvent").getJSONObject(0)
        val kick = FootballSource.nextOf(next)!!.startMs
        val asked = mutableListOf<String>()
        var up = true
        val f = FootballSource.Follow("360") { path ->
            asked += path
            if (!up) null else if (path.startsWith("teams/")) next else event
        }
        val board = JSONObject("{\"events\":[]}")
        assertEquals("no board, no answer", 2 * min, f.step(kick - 70 * min, null))
        assertTrue(f.failing)
        assertEquals(50 * min, f.step(kick - 65 * min, board))
        assertFalse(f.failing)
        assertEquals("nothing asked again within the hour", listOf("teams/360"), asked)
        f.step(kick - 10 * min, board)
        assertEquals(Phase.SOON, FootballSource.phase(kick - 10 * min, f.match!!))

        fun now(state: String, done: Boolean, goals: Int) {
            val game = event.getJSONArray("competitions").getJSONObject(0)
            (event.optJSONObject("status") ?: game.getJSONObject("status")).getJSONObject("type").put("state", state).put("completed", done)
            game.getJSONArray("competitors").getJSONObject(0).put("score", goals.toString())
        }
        now("in", done = false, goals = 1)
        assertEquals(min, f.step(kick + 5 * min, board))
        assertEquals(1, f.match!!.home.goals ?: f.match!!.away.goals)
        up = false
        assertEquals(2 * min, f.step(kick + 6 * min, board))
        assertEquals("the last score stays known", "in", f.match!!.state)
        up = true
        now("post", done = true, goals = 2)
        f.step(kick + 110 * min, board)
        assertEquals(kick + 110 * min, f.doneAt)
        assertEquals(9 * min, f.step(kick + 111 * min, board))
        f.step(kick + 121 * min, board)
        assertNull("the match just over is not the next one", f.match)
    }

    @Test
    fun chargerNewsOnlyOnce() {
        fun c(level: Int, temp: Int = 300, full: Boolean = false) = ChargeSource.Charge(level, true, full, temp, null)
        assertNull("already plugged in when switched on", ChargeSource.update(c(50)))
        assertNull(ChargeSource.update(c(51)))
        assertNull(ChargeSource.update(null))
        assertEquals(ChargeSource.Event.PLUGGED, ChargeSource.update(c(51)))
        assertEquals(ChargeSource.Event.HOT, ChargeSource.update(c(60, temp = 450)))
        assertNull("hovering around the limit", ChargeSource.update(c(60, temp = 449)))
        assertNull(ChargeSource.update(c(60, temp = 451)))
        assertNull(ChargeSource.update(c(61, temp = 400)))
        assertEquals(ChargeSource.Event.HOT, ChargeSource.update(c(62, temp = 455)))
        assertNull(ChargeSource.update(c(99, temp = 455)))
        assertEquals(ChargeSource.Event.FULL, ChargeSource.update(c(100, temp = 455, full = true)))
        assertNull(ChargeSource.update(c(100, temp = 455, full = true)))
    }

    @Test
    fun aShortLookOfFaceUnlockIsNotCameraUse() {
        assertFalse(CameraWatch.isBusy(emptyList(), 10_000L))
        assertFalse(CameraWatch.isBusy(listOf(9_000L), 10_000L))
        assertTrue(CameraWatch.isBusy(listOf(9_000L, 5_000L), 10_000L))
    }

    @Test
    fun speaksEnglish() {
        java.util.Locale.setDefault(java.util.Locale.ENGLISH)
        assertEquals("134.5M", PriceSource.millions(134_500_000L))
        assertEquals("18,040đ", PriceSource.dong(18_040))
        assertEquals("Premier League", FootballSource.LEAGUES.first { it.slug == "eng.1" }.label)
        assertEquals("Diesel 0,05S-II", PriceSource.Fuel("Dầu DO 0,05S-II", 1, 1).label)
    }
}
