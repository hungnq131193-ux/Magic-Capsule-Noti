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
    private const val LIVE_CHIP_FRAME_CHARS = 7
    private const val MEDIA_CHIP_SONG_CHARS = 5

    /** Crisp vertical equalizer wave bars built from core Latin stems (100% present, never emoji/tofu). */
    val WAVE_FRAMES: List<String> = listOf("\u0131l\u0131", "\u0131|l", "l|\u0131", "\u0131l\u0131")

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

    /** Song for the small chip: unlike a person's name, a title is recognised by its first words. */
    fun shortSong(raw: String, maxChars: Int = CHIP_CHARS): String {
        val title = collapse(raw)
        if (title.length <= maxChars) return title
        val space = title.lastIndexOf(' ', maxChars)
        return if (space > 0) title.substring(0, space) else safeTake(title, maxChars - 1) + "…"
    }

    /** Right-side status-bar chip text for media fallback: sound-wave equalizer bars (or `||` paused) + song start. */
    fun mediaChip(rawTitle: String, playing: Boolean, waveFrame: Int = 0): String {
        val prefix = if (playing) WAVE_FRAMES[waveFrame.mod(WAVE_FRAMES.size)] else "||"
        val song = shortSong(rawTitle, MEDIA_CHIP_SONG_CHARS)
        return if (song.isEmpty()) prefix else "$prefix $song"
    }

    /** Full horizontal marquee text shown on the right wing of the black island for notifications. */
    fun marqueeMessage(app: String, title: String, body: String): String {
        val cleanApp = collapse(app)
        val cleanTitle = collapse(title)
        val cleanBody = collapse(body)
        return when {
            cleanBody.isEmpty() -> cleanTitle.ifEmpty { cleanApp }
            cleanTitle.isEmpty() || cleanTitle == cleanApp || cleanBody == cleanTitle -> cleanBody
            cleanTitle != shortName(cleanTitle) -> "$cleanTitle: $cleanBody"
            else -> cleanBody
        }
    }

    /** Compact 7-char frames so Android 16/17 fallback LiveUpdate status-bar chips step through the full message. */
    fun liveChipFrames(title: String, body: String): List<String> {
        val name = shortName(title)
        val text = collapse(body)
        if (text.isEmpty() || text == collapse(title)) return listOf(name)
        val pieces = ArrayList<String>()
        var rest = text
        while (rest.isNotEmpty() && pieces.size < 8) {
            if (rest.length <= LIVE_CHIP_FRAME_CHARS) {
                pieces += rest
                rest = ""
                break
            }
            val space = rest.lastIndexOf(' ', LIVE_CHIP_FRAME_CHARS)
            val piece = if (space > 0) rest.substring(0, space) else safeTake(rest, LIVE_CHIP_FRAME_CHARS)
            pieces += piece
            rest = rest.substring(piece.length).trimStart()
        }
        if (rest.isNotEmpty()) {
            pieces[pieces.lastIndex] = safeTake(pieces.last(), LIVE_CHIP_FRAME_CHARS - 1).trimEnd() + "…"
        }
        return if (name.isEmpty()) pieces else listOf(name) + pieces
    }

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

    private const val HUE_BUCKETS = 24
}
