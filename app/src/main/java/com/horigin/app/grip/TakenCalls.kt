package com.horigin.app.grip

/**
 * Calls that were answered or declined here: their next posts bring no buttons and no banner. An app goes on updating
 * the notification of a call that is on, sometimes still as a ringing one; under the thumb that holds the phone, a
 * button that came back would hang up. No Android in here; [now] is `uptimeMillis`.
 */
class TakenCalls {
    private class Mark(val until: Long, val answered: Boolean) {
        var talked = false
    }

    private val marks = HashMap<String, Mark>()

    val isEmpty: Boolean get() = marks.isEmpty()

    /** All [keys] are names of one call. */
    fun add(keys: Collection<String>, answered: Boolean, now: Long) {
        val mark = Mark(now + if (answered) ANSWERED_MS else DECLINED_MS, answered)
        keys.forEach { marks[it] = mark }
    }

    /** [other] is one more name of the call [key]. */
    fun same(key: String, other: String) {
        marks[key]?.let { marks[other] = it }
    }

    /** For a while after the press, and as long as someone is [talking]. */
    fun has(key: String, now: Long, talking: Boolean): Boolean {
        val mark = marks[key] ?: return false
        if (now < mark.until || talking) return true
        forget(key)
        return false
    }

    /** The call [key] rings no more. A declined one may ring again at once; an answered one is only now beginning. */
    fun over(key: String) {
        if (marks[key]?.answered == false) forget(key)
    }

    /** The call [key] has ended, under all its names. Others may still be on. */
    fun forget(key: String) {
        val mark = marks[key] ?: return
        marks.values.removeAll { it === mark }
    }

    fun talking() = marks.values.forEach { it.talked = true }

    /**
     * Nobody has been talking for a while. A mark that stayed would silence the next call of the same person: apps use
     * the same key again, and during another call [has] would hold it for good.
     */
    fun quiet(now: Long) {
        marks.values.removeAll { it.talked || now >= it.until }
    }

    companion object {
        /** Apps post a call a few times more before they notice that it was taken. */
        const val DECLINED_MS = 10_000L

        /** On a slow network an answered call takes longer to connect. */
        const val ANSWERED_MS = 20_000L
    }
}
