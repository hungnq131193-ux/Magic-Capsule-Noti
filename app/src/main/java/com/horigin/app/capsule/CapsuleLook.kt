package com.horigin.app.capsule

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Pure rules for what the capsule looks like: which style an event gets, how names are shortened,
 * how a message is cut into subtitle frames and which colour an app gets. No Android classes, so
 * unit tests run the real code.
 */
object CapsuleLook {
    enum class Style { MESSAGE, CALL, NAVIGATION, PROGRESS, TIMER, PLAIN }

    /** Longest subtitle line; short enough to stay readable beside the camera. */
    const val FRAME_CHARS = 18
    const val MAX_TEXT_FRAMES = 6
    const val NAME_FRAME_MS = 1_500L
    const val TEXT_FRAME_MS = 2_200L
    const val MIN_LUMINANCE = 0.18

    private const val CHIP_CHARS = 8
    const val LIVE_CHIP_FRAME_CHARS = 8
    const val MAX_LIVE_CHIP_PIECES = 10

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
     * What the right side of the native chip plays, one line at a time: the useful bit first
     * (login code, money in / out), then who or what it is about, then the text in pieces.
     * Only names of people are shortened from the front; any other title is played in full.
     */
    fun messageFrames(title: String, body: String, person: Boolean): List<String> {
        val name = collapse(title)
        val text = collapse(body)
        val head = if (person) listOf(shortName(name)) else chipPieces(name)
        val rest = if (text == name) emptyList() else chipPieces(text)
        return (highlight(text) + head + rest).filter { it.isNotEmpty() }
    }

    private fun chipPieces(text: String): List<String> {
        val pieces = ArrayList<String>()
        var rest = text
        while (rest.isNotEmpty() && pieces.size < MAX_LIVE_CHIP_PIECES) {
            if (rest.length <= LIVE_CHIP_FRAME_CHARS) {
                pieces += rest
                rest = ""
                break
            }
            val space = rest.lastIndexOf(' ', LIVE_CHIP_FRAME_CHARS)
            // One lower-case word of 9-10 letters ("Messenger", "VietinBank") still fits the slot.
            val word = rest.substringBefore(' ')
            val piece = when {
                space > 0 -> rest.substring(0, space)
                word.length <= LIVE_CHIP_FRAME_CHARS + 2 -> word
                else -> safeTake(rest, LIVE_CHIP_FRAME_CHARS)
            }
            pieces += piece
            rest = rest.substring(piece.length).trimStart()
        }
        if (rest.isNotEmpty()) {
            pieces[pieces.lastIndex] = safeTake(pieces.last(), LIVE_CHIP_FRAME_CHARS - 1).trimEnd() + "…"
        }
        return pieces
    }

    /** Login code or signed amount found in [text], as chip lines; empty when there is none. */
    fun highlight(text: String): List<String> {
        if (OTP_WORDS.containsMatchIn(text)) {
            OTP_CODE.find(text)?.let { return listOf("🔑 OTP", it.value) }
        }
        val m = SIGNED_MONEY.find(text) ?: return emptyList()
        val amount = m.groupValues[1].replace('−', '-') + compactMoney(m.groupValues[2])
        // An emoji takes about three characters of the 95 px text slot.
        return listOf(if (amount.length <= 5) "💰 $amount" else amount)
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

    /** Codes and amounts stay longer than ordinary words. */
    fun chipFrameMs(line: String): Long = if (line.count { it.isDigit() } >= 3) 2_300L else 1_150L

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

        // Check whether the outer rim of the opaque icon is predominantly near-black.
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

        // Find the bright emblem inside the dark frame.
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
        // Only crop to the inner emblem if it is a substantial central mark (>= 25% of outer span).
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

    private val OTP_WORDS = Regex("(?i)\\botp\\b|mã xác (nhận|thực|minh)|verification code|mã đăng nhập|login code")
    private val OTP_CODE = Regex("(?<![\\d.,*])\\d{4,8}(?![\\d*]|[.,/]\\d)")
    private val SIGNED_MONEY =
        Regex("(?i)(?<!\\w)([+\\-−])\\s?(\\d{1,3}(?:[.,]\\d{3})+)\\s?(?:vnđ|vnd|đ|₫)")

    private const val HUE_BUCKETS = 24
}
