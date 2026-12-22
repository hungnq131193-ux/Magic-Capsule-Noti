package com.horigin.app.capsule

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Pure rules for what the capsule looks like: which style and context stamp an event gets, how
 * names are shortened, how a message glides across the right-edge fade as a word-aligned ribbon,
 * burst combo counting, OTP grouping, voice waveforms, and app accent extraction.
 * Kept free of Android framework classes so unit tests run the real production logic directly.
 */
object CapsuleLook {
    enum class Style { MESSAGE, CALL, NAVIGATION, PROGRESS, TIMER, PLAIN }

    /** Smart context stamp drawn on the capsule instead of a plain static icon + text. */
    enum class Stamp { NONE, MONEY_IN, MONEY_OUT, OTP, VOICE, DELIVERY }

    /** Longest subtitle line; short enough to stay readable beside the camera. */
    const val FRAME_CHARS = 18
    const val MAX_TEXT_FRAMES = 6
    const val NAME_FRAME_MS = 1_500L
    const val TEXT_FRAME_MS = 2_200L
    const val MIN_LUMINANCE = 0.18

    private const val CHIP_CHARS = 8
    const val LIVE_CHIP_FRAME_CHARS = 8

    /**
     * Lookahead width for B2 Edge-Fade Ribbon scroll: ~8-9 characters render bright white while
     * characters 9-11 enter MagicOS SystemUI's native right-edge alpha fade mask.
     */
    const val RIBBON_WINDOW_CHARS = 11
    const val MAX_RIBBON_FRAMES = 18

    /** ~3.125 FPS: smooth continuous rhythm safely below Android 17's 5.0 updates/s throttle. */
    const val RIBBON_FRAME_MS = 320L
    private const val LEAD_HOLD_MS = 950L
    private const val INTRO_HOLD_MS = 1_150L
    private const val STAMP_HOLD_MS = 2_300L

    /** Tracks consecutive messages from the same sender/app within [windowMs] (A2 Combo ×N). */
    class ComboTracker(private val windowMs: Long = 30_000L) {
        private data class Entry(val count: Int, val lastAtMs: Long)
        private val entries = HashMap<String, Entry>()

        fun record(conversationKey: String, nowMs: Long): Int {
            if (entries.size > 64) {
                entries.entries.removeAll { (nowMs - it.value.lastAtMs) > windowMs }
            }
            val prev = entries[conversationKey]
            val next = if (prev != null && (nowMs - prev.lastAtMs) in 0..windowMs) prev.count + 1 else 1
            entries[conversationKey] = Entry(next, nowMs)
            return next
        }

        fun clear() = entries.clear()
    }

    fun styleFor(
        isShort: Boolean,
        category: String?,
        hasProgress: Boolean,
        hasChronometer: Boolean,
        callType: Int,
    ): Style = when {
        isShort -> Style.MESSAGE
        category == "call" || callType in 1..3 -> Style.CALL
        category == "navigation" -> Style.NAVIGATION
        hasProgress -> Style.PROGRESS
        hasChronometer -> Style.TIMER
        else -> Style.PLAIN
    }

    /** Identifies smart notification context for A2 stamps, A3 OTP grouping, and A4 voice/delivery. */
    fun detectStamp(title: String, body: String): Stamp {
        val cleanTitle = collapse(title)
        val cleanBody = collapse(body)
        val combined = "$cleanTitle $cleanBody".trim()
        if (OTP_WORDS.containsMatchIn(combined) && OTP_CODE.containsMatchIn(combined)) {
            return Stamp.OTP
        }
        val money = SIGNED_MONEY.find(cleanBody) ?: SIGNED_MONEY.find(combined)
        if (money != null) {
            val sign = money.groupValues[1].replace('−', '-')
            return if (sign == "-") Stamp.MONEY_OUT else Stamp.MONEY_IN
        }
        if (isVoiceText(cleanBody)) {
            return Stamp.VOICE
        }
        if (deliveryChip(cleanTitle, cleanBody) != null) {
            return Stamp.DELIVERY
        }
        return Stamp.NONE
    }

    /** Synthesized journey percentage (0 when not a delivery/ride status) for A4 ProgressStyle. */
    fun deliveryProgress(title: String, body: String): Int {
        val combined = "${collapse(title)} ${collapse(body)}".trim()
        return when {
            DELIVERED_REGEX.containsMatchIn(combined) -> 100
            ARRIVING_MIN_REGEX.containsMatchIn(combined) || OUT_FOR_DELIVERY_REGEX.containsMatchIn(combined) -> 68
            SHIPPED_REGEX.containsMatchIn(combined) -> 35
            else -> 0
        }
    }

    /**
     * Minutes to arrival in a delivery or ride message ("còn 4 phút", "đến trong 5 phút", "4 phút nữa"),
     * or null. The capsule turns it into a system-run countdown (`setWhen`), so the app never re-posts.
     */
    fun etaMinutes(title: String, body: String): Int? {
        val combined = "${collapse(title)} ${collapse(body)}".trim()
        if (DELIVERED_REGEX.containsMatchIn(combined)) return null
        val m = ARRIVING_MIN_REGEX.find(combined) ?: ARRIVING_IN_REGEX.find(combined) ?: return null
        return m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it in 1..90 }
    }

    /** A delivery or ride status, used to trust a future `when` of the source as an arrival time. */
    fun isTrip(title: String, body: String): Boolean {
        val combined = "${collapse(title)} ${collapse(body)}".trim()
        return deliveryChip(collapse(title), collapse(body)) != null || RIDE_WORDS.containsMatchIn(combined) ||
            TRIP_WORDS.containsMatchIn(combined)
    }

    /** Minutes an OTP stays valid ("hiệu lực 5 phút", "hết hạn sau 3 phút", "valid for 10 minutes"), or null. */
    fun otpValidMinutes(body: String): Int? =
        OTP_VALID.find(collapse(body))?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..60 }

    /** Which of [count] weather lines is on the chip now; changes every [stepMs]. */
    fun weatherTurn(nowMs: Long, count: Int, stepMs: Long): Int =
        if (count <= 1) 0 else ((nowMs / stepMs) % count).toInt()

    /** Labels of the source's "Reply" and "Mark as read" buttons. */
    fun isReplyOrReadLabel(label: String): Boolean = REPLY_READ_LABEL.containsMatchIn(collapse(label))

    /** Labels of incoming-call "Answer / Accept" buttons across Vietnamese & English VoIP/dialer apps. */
    fun isAnswerCallLabel(label: String): Boolean = ANSWER_CALL_LABEL.containsMatchIn(collapse(label))

    /** Labels of incoming-call "Decline / Reject / Hang up" buttons across Vietnamese & English VoIP/dialer apps. */
    fun isDeclineCallLabel(label: String): Boolean = DECLINE_CALL_LABEL.containsMatchIn(collapse(label))

    private fun deliveryChip(title: String, body: String): String? {
        val combined = "$title $body".trim()
        if (DELIVERED_REGEX.containsMatchIn(combined)) {
            return if (RIDE_WORDS.containsMatchIn(combined)) "🛵 Đã đến" else "📦 Đã giao"
        }
        ARRIVING_MIN_REGEX.find(combined)?.let { m ->
            return "🛵 ~${m.groupValues[1]} phút"
        }
        if (OUT_FOR_DELIVERY_REGEX.containsMatchIn(combined)) {
            return "🛵 Đang tới"
        }
        if (SHIPPED_REGEX.containsMatchIn(combined)) {
            return "📦 Đang đi"
        }
        return null
    }

    /** Groups 4/6/8-digit OTP codes with a middle dot (`482913` -> `482·913`) for instant 1-second reading. */
    fun formatOtp(rawDigits: String): String = when (rawDigits.length) {
        4 -> "${rawDigits.substring(0, 2)}·${rawDigits.substring(2)}"
        6 -> "${rawDigits.substring(0, 3)}·${rawDigits.substring(3)}"
        8 -> "${rawDigits.substring(0, 4)}·${rawDigits.substring(4)}"
        else -> rawDigits
    }

    /** Remaining countdown halo arc fraction `[0.08, 1.0]` for A3 brand-colored icon ring. */
    fun haloFraction(leftMs: Long, totalMs: Long): Float {
        if (totalMs <= 0L) return 1f
        return (leftMs.toFloat() / totalMs.toFloat()).coerceIn(0.08f, 1.0f)
    }

    /** Compact burst badge (`🔥 ×3 Minh`, `⚡ ×5 Minh`, or privacy-safe `🔥 ×3 tin` when hidden). */
    fun comboChip(count: Int, title: String, person: Boolean, hidden: Boolean): String {
        if (count < 2) return ""
        val badge = if (count >= 5) "⚡" else "🔥"
        if (hidden) return "$badge ×$count tin"
        val who = if (person) {
            val short = shortName(title)
            if (short.length <= 5) short else safeTake(short.substringBefore(' '), 5)
        } else {
            safeTake(collapse(title).substringBefore(' '), 5)
        }
        return if (who.isEmpty()) "$badge ×$count" else "$badge ×$count $who"
    }

    /** Animated 4-step equalizer waveform frames for voice / audio chat messages (A4). */
    fun voiceWaveFrames(text: String): List<String> {
        val dur = VOICE_DURATION.find(text)?.groupValues?.get(1).orEmpty()
        val tail = dur.ifEmpty { "Thoại" }
        return listOf(
            "ılılı $tail",
            "lılıl $tail",
            "ı|ı|ı $tail",
            "l|ılı $tail",
        )
    }

    /**
     * Name for the small status-bar chip: whole words only, keeping the end of the name because
     * Vietnamese given names come last ("Nguyễn Minh Anh" -> "Minh Anh").
     */
    fun shortName(raw: String): String {
        val name = collapse(raw).substringAfterLast(" · ")
        if (name.length <= CHIP_CHARS) return name
        val words = name.split(' ')
        var tail = ""
        for (word in words.asReversed()) {
            val next = if (tail.isEmpty()) word else "$word $tail"
            if (next.length > CHIP_CHARS) break
            tail = next
        }
        return tail.ifEmpty { safeTake(words.last(), CHIP_CHARS - 1) + "…" }
    }

    /**
     * Builds the right-side playback sequence on the native Magic Capsule:
     * 1. Smart highlights first (A3 OTP grouped code, A2 signed money with scale bars, or delivery stamp).
     * 2. Sender lead (`✦ Minh Anh`) + A4 live voice waveform OR B2 word-aligned Edge-Fade Ribbon scroll.
     */
    fun messageFrames(title: String, body: String, person: Boolean): List<String> {
        val name = collapse(title)
        val text = collapse(body)
        if (name.isEmpty() && text.isEmpty()) return emptyList()

        val highlights = highlight(text).ifEmpty {
            if (!person) deliveryChip(name, text)?.let(::listOf).orEmpty() else emptyList()
        }

        if (person) {
            val short = shortName(name)
            val lead = if (short.isEmpty()) "" else safeTake("✦ $short", RIBBON_WINDOW_CHARS)
            if (text.isEmpty() || text == name) {
                return (highlights + lead).filter { it.isNotEmpty() }
            }
            if (isVoiceText(text)) {
                return (highlights + lead + voiceWaveFrames(text)).filter { it.isNotEmpty() }
            }
            if (text.length <= RIBBON_WINDOW_CHARS) {
                return (highlights + lead + text).filter { it.isNotEmpty() }
            }
            val budget = (MAX_RIBBON_FRAMES - highlights.size - 1).coerceAtLeast(3)
            val stream = if (short.isNotEmpty()) "$short · $text" else text
            val ribbon = ribbonWindows(stream, RIBBON_WINDOW_CHARS, budget)
            return (highlights + lead + ribbon).filter { it.isNotEmpty() }
        }

        if (isVoiceText(text)) {
            val head = if (name.isNotEmpty()) ribbonWindows(name, RIBBON_WINDOW_CHARS, 2) else emptyList()
            return (highlights + head + voiceWaveFrames(text)).filter { it.isNotEmpty() }
        }

        val stream = when {
            text.isEmpty() || text == name -> name
            name.isEmpty() -> text
            else -> "$name · $text"
        }
        val budget = (MAX_RIBBON_FRAMES - highlights.size).coerceAtLeast(2)
        val ribbon = ribbonWindows(stream, RIBBON_WINDOW_CHARS, budget)
        return (highlights + ribbon).filter { it.isNotEmpty() }
    }

    /**
     * B2 Edge-Fade Ribbon: slides a [windowChars] lookahead window word-by-word across [stream]
     * so upcoming letters emerge smoothly from MagicOS's right-edge fade mask without cutting
     * Vietnamese words on the left or splitting UTF-16 emoji surrogate pairs.
     */
    fun ribbonWindows(
        stream: String,
        windowChars: Int = RIBBON_WINDOW_CHARS,
        maxFrames: Int = MAX_RIBBON_FRAMES,
    ): List<String> {
        val clean = collapse(stream)
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= windowChars) return listOf(clean)
        if (maxFrames <= 1) return listOf(safeTake(clean, windowChars - 1).trimEnd() + "…")

        val out = ArrayList<String>(minOf(maxFrames, 16))
        val minStride = maxOf(1, (clean.length - windowChars) / maxFrames)
        var pos = 0

        while (pos < clean.length && clean.length - pos > windowChars && out.size < maxFrames - 1) {
            val slice = safeTake(clean.substring(pos), windowChars).trimEnd()
            if (slice.isNotEmpty() && slice != out.lastOrNull()) {
                out += slice
            }
            pos = nextRibbonPos(clean, pos, minStride)
        }

        val remaining = clean.length - pos
        if (remaining <= 0) return out
        val tail = if (remaining <= windowChars) {
            tailWindow(clean, windowChars)
        } else {
            safeTake(clean.substring(pos), windowChars - 1).trimEnd() + "…"
        }
        if (tail.isNotEmpty() && tail != out.lastOrNull()) {
            out += tail
        }
        return out
    }

    private fun nextRibbonPos(text: String, pos: Int, minStride: Int): Int {
        val target = (pos + minStride).coerceAtMost(text.length)
        val space = text.indexOf(' ', target)
        var next = when {
            space in (pos + 1)..(pos + maxOf(minStride + 6, 8)) -> space + 1
            else -> (pos + maxOf(minStride, 4)).coerceAtMost(text.length)
        }
        while (next < text.length && (text[next] == ' ' || text[next] == '·')) {
            next++
        }
        if (next < text.length && Character.isLowSurrogate(text[next])) {
            next++
        }
        return if (next > pos) next else (pos + 1).coerceAtMost(text.length)
    }

    /** Picks the fullest whole-word ending (`<= windowChars`) so the final frame anchors cleanly. */
    private fun tailWindow(text: String, windowChars: Int): String {
        if (text.length <= windowChars) return text
        var start = text.length - windowChars
        if (Character.isLowSurrogate(text[start])) start++
        if (start > 0 && text[start - 1] != ' ') {
            val nextSpace = text.indexOf(' ', start)
            if (nextSpace in start until (text.length - 2)) {
                start = nextSpace + 1
            }
        }
        return text.substring(start).trimStart()
    }

    /** Login code (grouped `482·913`) or signed amount with scale bars (`ılı +500K`); empty if none. */
    fun highlight(text: String): List<String> {
        if (OTP_WORDS.containsMatchIn(text)) {
            OTP_CODE.find(text)?.let { return listOf("🔑 OTP", formatOtp(it.value)) }
        }
        val m = SIGNED_MONEY.find(text) ?: return emptyList()
        val sign = m.groupValues[1].replace('−', '-')
        val rawDigits = m.groupValues[2]
        val numeric = rawDigits.filter { it.isDigit() }.toLongOrNull() ?: 0L
        val amount = sign + compactMoney(rawDigits)
        if (amount.length > 6) return listOf(amount)
        val bars = when {
            numeric >= 2_000_000L -> "ılıl"
            numeric >= 200_000L -> "ılı"
            else -> "ıı"
        }
        return listOf("$bars $amount")
    }

    /** `500.000` -> `500K`, `12,500,000` -> `12,5Tr`. Never rounds: other amounts stay as written. */
    private fun compactMoney(digits: String): String {
        val v = digits.filter { it.isDigit() }.toLongOrNull() ?: return digits
        return when {
            v >= 1_000_000 && v % 10_000 == 0L -> {
                val cents = (v % 1_000_000 / 10_000).toString().padStart(2, '0').trimEnd('0')
                "${v / 1_000_000}" + (if (cents.isEmpty()) "" else ",$cents") + "Tr"
            }
            v in 1_000 until 1_000_000 && v % 1_000 == 0L -> "${v / 1_000}K"
            else -> digits
        }
    }

    /** Stands in for text that is hidden or missing, so the chip still tells what arrived. */
    fun kindChip(category: String?, isMessage: Boolean, count: Int): String = when {
        category == "missed_call" -> "📞 Nhỡ"
        category == "email" -> if (count > 1) "📧 $count thư" else "📧 Mới"
        isMessage -> if (count > 1) "💬 $count tin" else "💬 Mới"
        category == "event" || category == "reminder" -> "⏰ Nhắc"
        category == "promo" || category == "recommendation" -> "🎁 Gợi ý"
        category == "err" -> "❗ Lỗi"
        else -> "🔔 Mới"
    }

    /** Dwell time per frame: codes & money hold 2.3s; sender/tail anchors hold 0.95s; ribbon glides at 320ms. */
    fun chipFrameMs(line: String, index: Int = 0, total: Int = 1): Long = when {
        line.startsWith("ıı ") || line.startsWith("ılı ") || line.startsWith("ılıl ") -> STAMP_HOLD_MS
        line.count { it.isDigit() } >= 3 && !line.contains(':') -> STAMP_HOLD_MS
        line.startsWith("📦") || line.startsWith("🛵") -> 1_800L
        line.startsWith("🔑") || line.startsWith("🔥") || line.startsWith("⚡") -> INTRO_HOLD_MS
        isVoiceWaveFrame(line) -> RIBBON_FRAME_MS
        index == 0 || index == total - 1 -> LEAD_HOLD_MS
        else -> RIBBON_FRAME_MS
    }

    private fun isVoiceText(text: String): Boolean =
        text.startsWith("🎤") || text.startsWith("🎙") || VOICE_WORDS.containsMatchIn(text)

    private fun isVoiceWaveFrame(line: String): Boolean =
        line.startsWith("ılılı ") || line.startsWith("lılıl ") || line.startsWith("ı|ı|ı ") || line.startsWith("l|ılı ")

    /** The name, then the message in whole-word pieces, like film subtitles. */
    fun subtitleFrames(title: String, body: String): List<String> {
        val name = collapse(title)
        val text = collapse(body)
        if (text.isEmpty() || text == name) return listOf(name)
        val pieces = ArrayList<String>()
        var rest = text
        while (rest.isNotEmpty() && pieces.size < MAX_TEXT_FRAMES) {
            if (rest.length <= FRAME_CHARS) {
                pieces += rest
                rest = ""
                break
            }
            val space = rest.lastIndexOf(' ', FRAME_CHARS)
            val piece = if (space > 0) rest.substring(0, space) else safeTake(rest, FRAME_CHARS)
            pieces += piece
            rest = rest.substring(piece.length).trimStart()
        }
        if (rest.isNotEmpty()) pieces[pieces.lastIndex] = safeTake(pieces.last(), FRAME_CHARS - 1).trimEnd() + "…"
        return if (name.isEmpty()) pieces else listOf(name) + pieces
    }

    fun frameDurationMs(index: Int): Long = if (index == 0) NAME_FRAME_MS else TEXT_FRAME_MS

    fun subtitleDurationMs(frames: List<String>): Long = frames.indices.sumOf { frameDurationMs(it) }

    /** Most common vivid hue of a logo, lightened until it reads well on black. */
    fun accentFrom(pixels: IntArray, fallback: Int): Int {
        val weight = DoubleArray(HUE_BUCKETS)
        val r = DoubleArray(HUE_BUCKETS)
        val g = DoubleArray(HUE_BUCKETS)
        val b = DoubleArray(HUE_BUCKETS)
        for (p in pixels) {
            if ((p ushr 24) < 128) continue
            val pr = (p ushr 16) and 0xFF
            val pg = (p ushr 8) and 0xFF
            val pb = p and 0xFF
            val hi = max(pr, max(pg, pb))
            val lo = min(pr, min(pg, pb))
            val chroma = hi - lo
            if (chroma < 48) continue
            val hue = when (hi) {
                pr -> ((pg - pb).toDouble() / chroma + 6) % 6
                pg -> (pb - pr).toDouble() / chroma + 2
                else -> (pr - pg).toDouble() / chroma + 4
            }
            val bucket = (hue / 6 * HUE_BUCKETS).toInt().coerceIn(0, HUE_BUCKETS - 1)
            val w = chroma / 255.0
            weight[bucket] += w
            r[bucket] += pr * w
            g[bucket] += pg * w
            b[bucket] += pb * w
        }
        val best = weight.indices.maxByOrNull { weight[it] } ?: return fallback
        val w = weight[best]
        if (w <= 0.0) return fallback
        var color = argb((r[best] / w).toInt(), (g[best] / w).toInt(), (b[best] / w).toInt())
        var guard = 0
        while (luminance(color) < MIN_LUMINANCE && guard++ < 20) color = mix(color, 0xFFFFFFFF.toInt(), 0.1)
        return color
    }

    /** Near-black card colour that keeps a hint of [accent]. */
    fun tintedBlack(accent: Int): Int = mix(0xFF07080B.toInt(), accent, 0.12)

    /**
     * Bounding box `[left, top, rightExclusive, bottomExclusive]` of pixels with alpha >= [minAlpha],
     * or null when the image is completely transparent.
     */
    fun opaqueBounds(pixels: IntArray, width: Int, height: Int, minAlpha: Int = 24): IntArray? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val a = (pixels[row + x] ushr 24) and 0xFF
                if (a >= minAlpha) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX < minX || maxY < minY) null else intArrayOf(minX, minY, maxX + 1, maxY + 1)
    }

    /**
     * Like [opaqueBounds], but also strips a dark near-black outer background frame (e.g. YouTube
     * Music's `#181818` adaptive icon background around its central red disc) that would otherwise
     * blend into the black status-bar capsule and make the app emblem look tiny.
     */
    fun contentBounds(
        pixels: IntArray,
        width: Int,
        height: Int,
        minAlpha: Int = 24,
        maxDarkLuminance: Double = 0.045,
    ): IntArray? {
        val outer = opaqueBounds(pixels, width, height, minAlpha) ?: return null
        val ow = outer[2] - outer[0]
        val oh = outer[3] - outer[1]
        if (ow < 8 || oh < 8) return outer

        var borderSamples = 0
        var darkSamples = 0
        val ring = maxOf(1, minOf(ow, oh) / 14)
        for (y in outer[1] until outer[3]) {
            val row = y * width
            val onTopOrBottom = (y - outer[1]) < ring || (outer[3] - 1 - y) < ring
            for (x in outer[0] until outer[2]) {
                val onLeftOrRight = (x - outer[0]) < ring || (outer[2] - 1 - x) < ring
                if (!onTopOrBottom && !onLeftOrRight) continue
                val p = pixels[row + x]
                if (((p ushr 24) and 0xFF) < minAlpha) continue
                borderSamples++
                if (luminance(p) <= maxDarkLuminance) darkSamples++
            }
        }
        if (borderSamples == 0 || darkSamples * 100 < borderSamples * 80) return outer

        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in outer[1] until outer[3]) {
            val row = y * width
            for (x in outer[0] until outer[2]) {
                val p = pixels[row + x]
                if (((p ushr 24) and 0xFF) >= minAlpha && luminance(p) > maxDarkLuminance) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return outer
        val iw = maxX - minX + 1
        val ih = maxY - minY + 1
        return if (maxOf(iw, ih) * 4 >= maxOf(ow, oh)) intArrayOf(minX, minY, maxX + 1, maxY + 1) else outer
    }

    /**
     * How much to enlarge a logo symbol so it reaches [fill] of the slot, measured from the slot
     * centre so an off-centre symbol is never cut. Full-bleed artwork stays as it is.
     */
    fun symbolZoom(bounds: IntArray, size: Int, fill: Float = 0.90f, maxZoom: Float = 1.45f): Float {
        val c = size / 2f
        val reach = maxOf(c - bounds[0], c - bounds[1], bounds[2] - c, bounds[3] - c)
        return if (reach <= 0f) 1f else (fill * c / reach).coerceIn(1f, maxZoom)
    }

    /** WCAG relative luminance, 0 (black) to 1 (white). */
    fun luminance(color: Int): Double {
        fun channel(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel((color ushr 16) and 0xFF) +
            0.7152 * channel((color ushr 8) and 0xFF) +
            0.0722 * channel(color and 0xFF)
    }

    private fun mix(from: Int, to: Int, t: Double): Int {
        fun ch(shift: Int): Int {
            val a = (from ushr shift) and 0xFF
            val b = (to ushr shift) and 0xFF
            return (a + (b - a) * t).toInt()
        }
        return argb(ch(16), ch(8), ch(0))
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    /** `take` that never cuts an emoji in half. */
    private fun safeTake(s: String, n: Int): String {
        if (s.length <= n) return s
        return s.substring(0, if (Character.isHighSurrogate(s[n - 1])) n - 1 else n)
    }

    private fun collapse(raw: String): String = raw.replace(Regex("\\s+"), " ").trim()

    private val OTP_VALID = Regex(
        "(?iu)(?:hiệu lực|hết hạn|có giá trị|sử dụng|valid|expires?)\\D{0,20}?(\\d{1,2})\\s*(?:phút|min)",
    )
    private val OTP_WORDS = Regex("(?iu)\\botp\\b|mã xác (nhận|thực|minh)|verification code|mã đăng nhập|login code")
    private val OTP_CODE = Regex("(?<![\\d.,*])\\d{4,8}(?![\\d*]|[.,/]\\d)")
    private val SIGNED_MONEY =
        Regex("(?iu)(?<!\\w)([+\\-−])\\s?(\\d{1,3}(?:[.,]\\d{3})+)\\s?(?:vnđ|vnd|đ|₫)")
    private val VOICE_WORDS = Regex("(?iu)\\b(tin nhắn thoại|voice message|audio message|ghi âm thoại)\\b")
    private val VOICE_DURATION = Regex("\\b(\\d{1,2}:\\d{2})\\b")
    private val DELIVERED_REGEX =
        Regex("(?iu)(đơn hàng|kiện hàng|bưu kiện|gói hàng)\\s*(đã giao|giao thành công)|giao hàng thành công|tài xế đã đến|đã tới điểm đón")
    private val ARRIVING_MIN_REGEX =
        Regex("(?iu)(?:giao|tài xế|xe|đơn|shipper).*?còn\\s*~?\\s*(\\d{1,2})\\s*phút")
    private val ARRIVING_IN_REGEX = Regex(
        "(?iu)\\b(?:giao|tài xế|xe|đơn|shipper)\\b.*?(?:trong|khoảng|sau)\\s*~?\\s*(\\d{1,2})\\s*phút|" +
            "\\b(?:giao|tài xế|xe|đơn|shipper)\\b.*?(\\d{1,2})\\s*phút\\s*nữa|arriv\\w*\\s+in\\s+(\\d{1,2})\\s*min",
    )
    private val TRIP_WORDS = Regex("(?iu)\\b(giao hàng|đơn hàng|shipper|driver|delivery|arriving)\\b")
    private val REPLY_READ_LABEL =
        Regex("(?iu)^(trả lời|phản hồi|reply|đã đọc|đánh dấu (là )?đã đọc|mark as read|read)$")
    private val ANSWER_CALL_LABEL =
        Regex("(?iu)^(trả lời|nghe|nghe máy|bắt máy|chấp nhận|nhận cuộc gọi|answer|accept)(\\s+.*)?$")
    private val DECLINE_CALL_LABEL =
        Regex("(?iu)^(từ chối|kết thúc|cúp máy|dập máy|bỏ qua|tắt máy|decline|reject|hang\\s*up|end)(\\s+.*)?$")
    private val OUT_FOR_DELIVERY_REGEX =
        Regex("(?iu)(đơn hàng|kiện hàng|tài xế|shipper)\\s*(đang giao|sắp giao|đang đến|đang trên đường)|đang giao tới bạn")
    private val SHIPPED_REGEX =
        Regex("(?iu)(đơn hàng|kiện hàng)\\s*(đã xuất kho|đang vận chuyển|đã lấy hàng)")
    private val RIDE_WORDS = Regex("(?iu)\\b(tài xế|điểm đón|cuốc xe)\\b")

    private const val HUE_BUCKETS = 24
}
