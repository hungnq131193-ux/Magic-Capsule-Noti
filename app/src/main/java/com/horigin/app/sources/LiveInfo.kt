package com.horigin.app.sources

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.horigin.app.R
import com.horigin.app.capsule.Ambient
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.OwnItems
import com.horigin.app.core.AppSettings
import com.horigin.app.core.Lang
import com.horigin.app.core.OtaUpdater
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.CameraWatch
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs the information the user switched on in "Tiện ích": weather, lunar date, charging, football and prices.
 * Each loop exists only while its switch is on, and none runs while the screen is off.
 * ponytail: runs only while MagicOS keeps this process unfrozen; no foreground service by design.
 *
 * [awake] is 0 while the screen is off and goes up each time it lights or is unlocked.
 */
internal class LiveInfo(private val context: Context, private val scope: CoroutineScope, private val awake: StateFlow<Int>) {
    private data class Place(val name: String, val latitude: String, val longitude: String)

    private data class Turns(val weather: Boolean, val lunar: Boolean, val charge: Boolean, val rest: Int)

    private data class Prices(val gold: Boolean, val fuel: Boolean, val zone: Int)

    private val lit: Flow<Boolean> = awake.map { it > 0 }.distinctUntilChanged()

    private var job: Job? = null

    /** A charger was plugged in while the phone was locked; told at the unlock. */
    private var chargeNews = false

    fun start() {
        val old = job
        job = scope.launch {
            // Fully over first: its clean-up would wipe what the new loops have just read.
            old?.cancelAndJoin()
            AppSettings.awaitLoaded()
            launch { weather() }
            launch { whereabouts() }
            // Before the turns: at a new look they must already know whether the charger is still in.
            launch { charging() }
            launch { turns() }
            launch { football() }
            launch { prices() }
            launch { lit.collectLatest { if (it) OtaUpdater.watch(context) } }
            launch {
                AppSettings.state.map { it.capsuleEnabled && it.dropEnabled && it.dropHideCamera }.distinctUntilChanged()
                    .collect { CameraWatch.watch(context, it) }
            }
        }
    }

    /** The phone was unlocked. */
    fun onUsable() {
        if (chargeNews) tellCharge()
    }

    private fun on(s: SettingsData) = s.capsuleEnabled && s.capsuleOngoingEnabled

    /** Runs [loop] while [select] gives a value and [gate] is open; [off] when it gives none. */
    private suspend fun <K : Any> runWhile(select: (SettingsData) -> K?, off: () -> Unit, loop: suspend (K) -> Unit) =
        AppSettings.state.map(select).distinctUntilChanged().collectLatest { key ->
            if (key == null) off() else lit.collectLatest { if (it) loop(key) }
        }

    private fun place(s: SettingsData): Place? =
        if (on(s) && s.weatherEnabled && s.weatherLat.isNotEmpty()) Place(s.weatherPlace, s.weatherLat, s.weatherLon) else null

    private suspend fun weather() = runWhile(::place, WeatherSource::clear) { p ->
        while (true) {
            WeatherSource.refresh(p.name, p.latitude, p.longitude)
            delay(WeatherSource.REFRESH_MS)
        }
    }

    /** Lets the weather follow the phone; [LocationSource] keeps its own pace, this only knocks. */
    private suspend fun whereabouts() = runWhile({ s -> true.takeIf { on(s) && s.weatherEnabled && s.weatherAuto } }, off = {}) {
        while (true) {
            LocationSource.update(context)
            delay(PLACE_TICK_MS)
        }
    }

    private suspend fun turns() = AppSettings.state
        .map { s ->
            Turns(place(s) != null, on(s) && s.lunarEnabled, on(s) && s.chargeEnabled, s.ambientRestMin * 60_000 / WeatherSource.REFRESH_MS.toInt())
        }
        .distinctUntilChanged()
        .collectLatest { t ->
            if (!t.weather && !t.lunar && !t.charge) {
                CapsuleMirror.clearStatus(context, CapsuleMirror.AMBIENT_KEY)
                return@collectLatest
            }
            // A new round with every unlock: that is when the user looks.
            awake.collectLatest { if (it > 0) showTurns(t) }
        }

    private suspend fun showTurns(t: Turns) {
        if (t.weather && WeatherSource.current.value == null) {
            withTimeoutOrNull(FIRST_WEATHER_MS) { WeatherSource.current.filterNotNull().first() }
        }
        var step = 0
        while (true) {
            val lines = Ambient.lines(
                context,
                weather = if (t.weather) WeatherSource.current.value else null,
                lunarOf = if (t.lunar) LocalDate.now() else null,
                charge = if (t.charge) ChargeSource.current.value else null,
            )
            val rest = if (lines.any { it.countdownTo > 0L }) 0 else t.rest
            val line = Ambient.turn(step, lines.size, rest)?.let(lines::get)
            if (line == null) {
                CapsuleMirror.clearStatus(context, CapsuleMirror.AMBIENT_KEY, resting = true)
            } else {
                CapsuleMirror.showStatus(
                    context, CapsuleMirror.AMBIENT_KEY, line.emoji, line.title, line.details, line.chip, countdownTo = line.countdownTo,
                )
            }
            // Nothing to say yet (no network, no charger): look again soon, without using up the round.
            if (lines.isNotEmpty()) step++
            delay(if (lines.isEmpty()) EMPTY_MS else WeatherSource.REFRESH_MS)
        }
    }

    private suspend fun charging() = AppSettings.state.map { on(it) && it.chargeEnabled }.distinctUntilChanged().collectLatest { on ->
        if (!on) return@collectLatest
        try {
            // Not with the screen off: a night on the charger would wake this app every few seconds for nobody.
            lit.collectLatest { if (it) watchBattery() }
        } finally {
            ChargeSource.clear()
            chargeNews = false
        }
    }

    private suspend fun watchBattery() {
        val app = context.applicationContext
        val battery = app.getSystemService(BatteryManager::class.java)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = onBattery(i, battery)
        }
        try {
            // Sticky: the present state comes back at once.
            ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
                ?.let { onBattery(it, battery) }
            awaitCancellation()
        } finally {
            app.unregisterReceiver(receiver)
        }
    }

    private fun onBattery(i: Intent, battery: BatteryManager?) {
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val left = try {
            if (plugged) battery?.computeChargeTimeRemaining() ?: -1L else -1L
        } catch (_: RuntimeException) {
            -1L
        }
        val event = ChargeSource.update(ChargeSource.read(i, left))
        if (ChargeSource.current.value == null) chargeNews = false else if (event != null) tellCharge()
    }

    private fun tellCharge() {
        chargeNews = !CapsuleMirror.isScreenUsable(context)
        if (chargeNews) return
        val line = Ambient.chargeLine(context, ChargeSource.current.value ?: return)
        CapsuleMirror.showBrief(context, line.emoji, line.title, line.details, line.chip, holdMs = CHARGE_HOLD_MS, polite = true)
    }

    private suspend fun football() = runWhile(
        { s -> s.footballTeams.mapNotNull { FootballSource.Team.of(it)?.id }.sorted().takeIf { on(s) && s.footballEnabled && it.isNotEmpty() } },
        off = {
            FootballSource.clear()
            CapsuleMirror.clearStatus(context, CapsuleMirror.FOOTBALL_KEY)
        },
    ) { teams ->
        var turn = 0
        while (true) {
            val wait = FootballSource.step(teams)
            val now = System.currentTimeMillis()
            val showing = FootballSource.showing(now)
            val f = if (showing.isEmpty()) null else showing[turn++ % showing.size]
            val m = f?.match
            if (f == null || m == null) {
                // Only out of reach for now: a score the user swiped away must not come back with the network.
                CapsuleMirror.clearStatus(context, CapsuleMirror.FOOTBALL_KEY, resting = FootballSource.lostSight())
            } else {
                val line = OwnItems.football(context, m, f.team, now)
                CapsuleMirror.showStatus(
                    context, CapsuleMirror.FOOTBALL_KEY, "⚽", line.title, line.details, line.chip, countdownTo = line.countdownTo,
                    // Leaves by itself should the phone freeze this app in the middle of a match.
                    endAtMs = FootballSource.endsAt(now, m, f.readAt, f.doneAt),
                )
            }
            // Matches at the same time share the one capsule.
            delay(if (showing.size > 1) minOf(wait, MATCH_TURN_MS) else wait)
        }
    }

    private suspend fun prices() = runWhile(
        { s -> Prices(s.goldEnabled, s.fuelEnabled, s.fuelZone).takeIf { on(s) && (it.gold || it.fuel) } },
        off = { CapsuleMirror.clearStatus(context, CapsuleMirror.PRICE_KEY) },
    ) { p ->
        if (p != pricesOn) {
            pricesOn = p
            priceBusyUntil = 0L
            CapsuleMirror.clearStatus(context, CapsuleMirror.PRICE_KEY)
        }
        while (true) {
            if (p.gold) PriceSource.refreshGold()
            if (p.fuel) PriceSource.refreshFuel()
            tellPrices(p)
            delay(PRICE_TICK_MS)
        }
    }

    private var pricesOn: Prices? = null
    private var priceBusyUntil = 0L

    /** Puts a changed price on the capsule for a few minutes, one after the other, and only while someone can see it. */
    private fun tellPrices(p: Prices) {
        val now = System.currentTimeMillis()
        if (priceBusyUntil - now in 1..PRICE_HOLD_MS || !CapsuleMirror.isScreenUsable(context)) return
        val s = AppSettings.state.value
        val gold = PriceSource.gold.value.takeIf { p.gold }
        val fuel = PriceSource.mainFuel(PriceSource.fuels.value).takeIf { p.fuel }
        val line = when {
            gold != null && gold.sell != s.goldSeen -> {
                AppSettings.edit { copy(goldSeen = gold.sell) }
                OwnItems.gold(context, gold, s.goldSeen)
            }
            fuel != null && fuel.price(p.zone) != s.fuelSeen -> {
                AppSettings.edit { copy(fuelSeen = fuel.price(p.zone)) }
                OwnItems.fuel(context, fuel, PriceSource.fuels.value, p.zone, s.fuelSeen)
            }
            else -> return
        }
        priceBusyUntil = now + PRICE_HOLD_MS
        CapsuleMirror.showStatus(
            context, CapsuleMirror.PRICE_KEY, line.emoji, line.title, line.details, line.chip, endAtMs = priceBusyUntil, revive = true,
        )
    }

    companion object {
        private const val FIRST_WEATHER_MS = 6_000L
        private const val PLACE_TICK_MS = 5 * 60_000L
        private const val EMPTY_MS = 5_000L
        private const val CHARGE_HOLD_MS = 6_000L
        private const val MATCH_TURN_MS = 20_000L
        private const val PRICE_TICK_MS = 30_000L
        private const val PRICE_HOLD_MS = 3 * 60_000L

        /** A made-up score for the try-out button, on the capsule for a few seconds. */
        fun tryFootball(context: Context, s: SettingsData) {
            val team = s.footballTeams.firstNotNullOfOrNull(FootballSource.Team::of) ?: FootballSource.Team("", "VIE", Lang.pick("Việt Nam", "Vietnam"))
            CapsuleMirror.showBrief(
                context, "⚽", context.getString(R.string.football_try_title, team.name),
                context.getString(R.string.football_try_text), "${team.abbr} 2-1", holdMs = 10_000L, delayMs = 3_000L,
            )
        }
    }
}
