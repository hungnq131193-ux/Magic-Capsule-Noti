package com.horigin.app.sources

import com.horigin.app.core.Lang
import java.time.OffsetDateTime
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Matches of the chosen teams, in every competition they play, from ESPN's public scoreboard. Asks once an hour
 * when a team's next match is and once a minute only while that match is on. V.League is not in this source.
 */
internal object FootballSource {
    class League(val slug: String, private val vi: String, private val en: String = vi) {
        val label: String get() = Lang.pick(vi, en)
    }

    data class Team(val id: String, val abbr: String, val name: String) {
        /** The form in the settings and in `raw/football_teams.txt`. */
        fun line() = "$id|$abbr|$name"

        companion object {
            fun of(line: String): Team? = line.split('|', limit = 3).takeIf { it.size == 3 && it[0].isNotEmpty() }
                ?.let { (id, abbr, name) -> Team(id, abbr, name) }
        }
    }

    data class Side(val id: String, val abbr: String, val name: String, val goals: Int?)

    data class Match(
        val id: String,
        val startMs: Long,
        /** `pre`, `in` or `post`. */
        val state: String,
        /** ESPN's status name, e.g. `STATUS_HALFTIME`. */
        val status: String,
        val completed: Boolean,
        val clock: String,
        val home: Side,
        val away: Side,
        val league: String = "",
    )

    enum class Phase { FAR, SOON, LIVE, DONE, VOID }

    val LEAGUES = listOf(
        League("aff.championship", "ĐT Việt Nam & Đông Nam Á", "Vietnam & Southeast Asia"),
        League("eng.1", "Ngoại hạng Anh", "Premier League"),
        League("esp.1", "La Liga (Tây Ban Nha)", "La Liga (Spain)"),
        League("ita.1", "Serie A (Ý)", "Serie A (Italy)"),
        League("ger.1", "Bundesliga (Đức)", "Bundesliga (Germany)"),
        League("fra.1", "Ligue 1 (Pháp)", "Ligue 1 (France)"),
        League("uefa.champions", "Champions League"),
        League("uefa.europa", "Europa League"),
        League("afc.asian.cup", "ĐT dự Cúp châu Á", "Asian Cup national teams"),
        League("fifa.world", "ĐT dự World Cup", "World Cup national teams"),
        League("ksa.1", "Saudi Pro League"),
        League("usa.1", "MLS (Mỹ)", "MLS (USA)"),
    )

    /** The same data from two separate server networks: when one refuses or is out of reach, the other is asked. */
    private val HOSTS = listOf("site.web.api.espn.com", "site.api.espn.com")
    private const val PATH = "/apis/site/v2/sports/soccer/all/"
    private const val TAG = "Football"
    private const val MIN = 60_000L

    /** Each team costs a request an hour. */
    const val MAX_TEAMS = 10

    const val SOON_MS = 15 * MIN

    /** The final score stays this long. */
    const val DONE_MS = 10 * MIN

    /** A score older than this is not shown as if it were live. */
    const val FRESH_MS = 5 * MIN
    private const val STALE_MS = 15 * MIN
    private const val ASK_MS = 60 * MIN
    private const val LIVE_MS = MIN
    private const val RETRY_MS = 2 * MIN
    private const val POLL_GAP_MS = 50_000L

    /** Still "not started" this long after kick-off = moved to another day. */
    private const val LATE_MS = 180 * MIN
    private const val STUCK_MS = 300 * MIN

    private val _matches = MutableStateFlow<Map<String, Match?>>(emptyMap())

    /** By team id: the match on now, just over, or coming next; null = the source has none, or it is put off. */
    val matches: StateFlow<Map<String, Match?>> = _matches

    private val _trouble = MutableStateFlow<String?>(null)

    /** Why the source could not be read last time, for the settings screen; null when all is well. */
    val trouble: StateFlow<String?> = _trouble

    private var follows = emptyList<Follow>()
    private var goodHost = 0

    fun clear() {
        follows = emptyList()
        _matches.value = emptyMap()
        _trouble.value = null
    }

    /** Teams of every league by slug, from the list inside the app: choosing needs no network. */
    fun parseTeams(text: String): Map<String, List<Team>> {
        val out = LinkedHashMap<String, MutableList<Team>>()
        var league = ""
        text.lineSequence().forEach { line ->
            if (line.startsWith("#")) league = line.drop(1) else Team.of(line)?.let { out.getOrPut(league) { mutableListOf() } += it }
        }
        return out
    }

    /** Brings all [teams] up to date and returns the time until the next look. */
    suspend fun step(teams: List<String>, now: Long = System.currentTimeMillis()): Long {
        val list = teams.map { id -> follows.firstOrNull { it.team == id } ?: Follow(id, ::fetch) }
        follows = list
        // Switched on in the middle of a match, when "next" may already be the one after it.
        val board = if (list.any { it.needsBoard(now) }) fetch("scoreboard") else null
        val wait = coroutineScope { list.map { async { it.step(now, board) } }.awaitAll() }.minOrNull() ?: ASK_MS
        _matches.value = list.filter { it.known }.associate { it.team to it.match }
        if (list.none { it.failing }) _trouble.value = null
        return wait
    }

    /** What belongs on the capsule now; two chosen teams against each other are one match. */
    fun showing(now: Long): List<Follow> =
        follows.filter { f -> f.match?.let { shows(now, it, f.readAt, f.doneAt) } == true }.distinctBy { it.match?.id }

    /** Whether a match is on whose score is only out of reach. */
    fun lostSight(): Boolean = follows.any { it.match?.state == "in" }

    private suspend fun fetch(path: String): JSONObject? {
        var why = ""
        for (i in HOSTS.indices) {
            val host = (goodHost + i) % HOSTS.size
            Http.json("https://${HOSTS[host]}$PATH$path", TAG) { why += if (why.isEmpty()) it else ", $it" }?.let {
                goodHost = host
                return it
            }
        }
        _trouble.value = why
        return null
    }

    /** One chosen team; [fetch] reads a path of the source, null = no answer. */
    class Follow(val team: String, private val fetch: suspend (String) -> JSONObject?) {
        var match: Match? = null
            private set

        /** When [match] was last read from the source, and when it was first seen as over. */
        var readAt = 0L
            private set
        var doneAt = 0L
            private set
        private var askedAt = 0L
        private var failedAt = 0L
        private var boardChecked = false
        private var lastDoneId = ""

        /** Whether the source has ever answered for this team. */
        val known: Boolean get() = askedAt != 0L
        val failing: Boolean get() = failedAt != 0L

        fun needsBoard(now: Long): Boolean = !boardChecked && now - failedAt !in 0 until RETRY_MS

        suspend fun step(now: Long, board: JSONObject?): Long {
            if (now - failedAt in 0 until RETRY_MS) return RETRY_MS - (now - failedAt)
            val cur = match
            val phase = cur?.let { phase(now, it) }
            val answered = when {
                cur != null && (phase == Phase.SOON || phase == Phase.LIVE) -> now - readAt in 0 until POLL_GAP_MS || poll(cur, now)
                phase == Phase.DONE && now - doneAt in 0 until DONE_MS -> return (DONE_MS - (now - doneAt)).coerceAtLeast(1_000L)
                phase == Phase.DONE || phase == Phase.VOID || now - askedAt !in 0 until ASK_MS -> ask(now, board)
                else -> true
            }
            failedAt = if (answered) 0L else now
            return if (answered) match?.let { waitMs(now, it) } ?: ASK_MS else RETRY_MS
        }

        /** Reads the score. False = the source did not answer. */
        private suspend fun poll(cur: Match, now: Long): Boolean {
            val fresh = fetch("scoreboard/${cur.id}")?.let(::parseMatch) ?: return false
            readAt = now
            if (phase(now, fresh) == Phase.DONE) {
                doneAt = now
                lastDoneId = fresh.id
            }
            match = fresh.copy(league = cur.league)
            return true
        }

        /** Looks up the match on now or the next one. False = the source did not answer. */
        private suspend fun ask(now: Long, board: JSONObject?): Boolean {
            if (!boardChecked) {
                if (board == null) return false
                boardChecked = true
                liveOf(board, team)?.let {
                    askedAt = now
                    readAt = now
                    match = it
                    return true
                }
            }
            val json = fetch("teams/$team") ?: return false
            askedAt = now
            readAt = now
            // Right after a match the source may still call it the next one.
            match = nextOf(json)?.takeIf { it.id != lastDoneId && phase(now, it) !in listOf(Phase.DONE, Phase.VOID) }
            return true
        }
    }

    fun phase(now: Long, m: Match): Phase = when {
        m.completed -> Phase.DONE
        // Even extra time and penalties are long over by then; the source forgot to close the match.
        now > m.startMs + STUCK_MS -> Phase.VOID
        m.state == "in" -> Phase.LIVE
        // Postponed, cancelled, abandoned.
        m.state != "pre" -> Phase.VOID
        now > m.startMs + LATE_MS -> Phase.VOID
        now >= m.startMs - SOON_MS -> Phase.SOON
        else -> Phase.FAR
    }

    /** Whether [m] belongs on the capsule now. */
    fun shows(now: Long, m: Match, read: Long, done: Long): Boolean = when (phase(now, m)) {
        Phase.SOON -> true
        Phase.DONE -> now - done in 0 until DONE_MS
        Phase.LIVE -> now - read in 0 until FRESH_MS
        Phase.FAR, Phase.VOID -> false
    }

    /** When the capsule should drop [m] by itself if nothing newer comes. */
    fun endsAt(now: Long, m: Match, read: Long, done: Long): Long = when (phase(now, m)) {
        Phase.DONE -> done + DONE_MS
        Phase.SOON -> maxOf(m.startMs, now) + STALE_MS
        else -> read + STALE_MS
    }

    /** How long to wait before looking again. */
    fun waitMs(now: Long, m: Match): Long = when (phase(now, m)) {
        Phase.LIVE -> LIVE_MS
        Phase.SOON -> if (now >= m.startMs) LIVE_MS else (m.startMs - now).coerceIn(LIVE_MS, 3 * MIN)
        Phase.FAR -> (m.startMs - SOON_MS - now).coerceIn(LIVE_MS, ASK_MS)
        Phase.DONE, Phase.VOID -> LIVE_MS
    }

    fun nextOf(team: JSONObject): Match? =
        team.optJSONObject("team")?.optJSONArray("nextEvent")?.optJSONObject(0)?.let(::parseMatch)

    fun liveOf(board: JSONObject, team: String): Match? = board.optJSONArray("events")?.objects().orEmpty()
        .mapNotNull(::parseMatch)
        .firstOrNull { it.state == "in" && (it.home.id == team || it.away.id == team) }

    /** One event as the scoreboard, the single-match address or a team's `nextEvent` writes it. */
    fun parseMatch(event: JSONObject): Match? = runCatching {
        val game = event.getJSONArray("competitions").getJSONObject(0)
        val status = event.optJSONObject("status") ?: game.getJSONObject("status")
        val type = status.getJSONObject("type")
        val sides = game.getJSONArray("competitors").objects()
        Match(
            id = event.getString("id"),
            startMs = OffsetDateTime.parse(event.getString("date")).toInstant().toEpochMilli(),
            state = type.getString("state"),
            status = type.optString("name"),
            completed = type.optBoolean("completed"),
            clock = status.optString("displayClock"),
            home = side(sides.first { it.optString("homeAway") == "home" }),
            away = side(sides.first { it.optString("homeAway") == "away" }),
            league = event.optJSONObject("league")?.optString("name").orEmpty(),
        )
    }.getOrNull() // A field is missing or the date is not one: no match, never half of one.

    private fun side(c: JSONObject): Side {
        val t = c.getJSONObject("team")
        val name = t.optString("shortDisplayName").ifEmpty { t.optString("displayName") }
        val goals = c.optJSONObject("score")?.optString("displayValue") ?: c.optString("score")
        return Side(t.optString("id"), abbr(t, name), name, goals.toIntOrNull())
    }

    private fun abbr(team: JSONObject, name: String): String =
        team.optString("abbreviation").ifEmpty { name.filterNot(Char::isWhitespace).take(3).uppercase() }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)
}
