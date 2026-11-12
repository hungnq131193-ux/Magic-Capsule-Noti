package com.horigin.app.sources

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Relative noise level from the microphone. Samples are reduced to one RMS number per ~200 ms and
 * then discarded; no audio is stored or sent anywhere. The value is not a calibrated SPL reading.
 */
object NoiseSource {
    private const val SAMPLE_RATE = 44100
    private const val WINDOW = SAMPLE_RATE / 5
    private const val SMOOTHING = 5

    private val _level = MutableStateFlow<Int?>(null)
    val level: StateFlow<Int?> = _level

    /** Average and peak of the smoothed level since recording last started. */
    @Volatile
    var average: Int? = null
        private set

    @Volatile
    var peak: Int? = null
        private set

    @Volatile
    private var worker: Thread? = null

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun start(context: Context) {
        if (worker != null || !hasPermission(context)) return
        val thread = Thread({ run() }, "HOriginNoise")
        worker = thread
        thread.start()
    }

    fun stop() {
        worker?.interrupt()
        worker = null
        _level.value = null
        average = null
        peak = null
    }

    @SuppressLint("MissingPermission") // start() checks RECORD_AUDIO before the thread is created.
    private fun run() {
        val me = Thread.currentThread()
        var record: AudioRecord? = null
        try {
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuffer, WINDOW * 4),
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                DebugLog.log("Noise", "AudioRecord not initialized")
                return
            }
            record.startRecording()
            DebugLog.log("Noise", "recording started")
            val buffer = ShortArray(WINDOW)
            val history = ArrayDeque<Double>()
            var total = 0L
            var count = 0
            while (worker === me && !me.isInterrupted) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    DebugLog.log("Noise", "read returned $read")
                    break
                }
                var sum = 0.0
                for (i in 0 until read) {
                    val v = buffer[i].toDouble()
                    sum += v * v
                }
                val rms = sqrt(sum / read)
                val db = 20 * log10(max(rms, 1.0)) + AppSettings.state.value.dbCalibration
                history.addLast(db)
                if (history.size > SMOOTHING) history.removeFirst()
                if (worker === me) {
                    val level = history.average().roundToInt().coerceIn(0, 130)
                    total += level
                    count++
                    average = (total / count).toInt()
                    peak = max(peak ?: 0, level)
                    _level.value = level
                }
            }
        } catch (e: RuntimeException) {
            DebugLog.log("Noise", "failed: ${e.javaClass.simpleName}")
        } finally {
            try {
                record?.stop()
            } catch (e: RuntimeException) {
                // Already stopped or never started.
            }
            record?.release()
            if (worker === me) {
                worker = null
                _level.value = null
            }
            DebugLog.log("Noise", "recording stopped")
        }
    }
}
