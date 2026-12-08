package za.kilowatch.ultimatefilemanager.viewer.tools

import android.os.Handler
import android.os.Looper

enum class SleepTimerMode {
    OFF,
    COUNTDOWN,
    END_OF_MEDIA
}

data class SleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.OFF,
    val remainingMs: Long = 0L
) {
    val isActive: Boolean get() = mode != SleepTimerMode.OFF
}

/**
 * Pure-Kotlin sleep timer state engine (plain-JUnit safe, zero android.util.Log).
 */
class SleepTimerEngine(
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    private var mode: SleepTimerMode = SleepTimerMode.OFF
    private var deadlineMs: Long = 0L

    fun startCountdown(durationMs: Long): SleepTimerState {
        if (durationMs <= 0L) return cancel()
        mode = SleepTimerMode.COUNTDOWN
        deadlineMs = nowMs() + durationMs
        return currentState()
    }

    fun startEndOfMedia(): SleepTimerState {
        mode = SleepTimerMode.END_OF_MEDIA
        deadlineMs = 0L
        return currentState()
    }

    fun extend(extraMs: Long): SleepTimerState {
        if (mode != SleepTimerMode.COUNTDOWN || extraMs <= 0L) return currentState()
        deadlineMs = maxOf(deadlineMs, nowMs()) + extraMs
        return currentState()
    }

    fun cancel(): SleepTimerState {
        mode = SleepTimerMode.OFF
        deadlineMs = 0L
        return currentState()
    }

    fun currentState(): SleepTimerState {
        return when (mode) {
            SleepTimerMode.OFF -> SleepTimerState(SleepTimerMode.OFF, 0L)
            SleepTimerMode.END_OF_MEDIA -> SleepTimerState(SleepTimerMode.END_OF_MEDIA, 0L)
            SleepTimerMode.COUNTDOWN -> {
                val rem = (deadlineMs - nowMs()).coerceAtLeast(0L)
                SleepTimerState(SleepTimerMode.COUNTDOWN, rem)
            }
        }
    }

    fun isExpired(): Boolean = mode == SleepTimerMode.COUNTDOWN && nowMs() >= deadlineMs

    fun shouldTriggerOnMediaEnded(): Boolean = mode == SleepTimerMode.END_OF_MEDIA

    companion object {
        fun formatRemaining(remainingMs: Long): String {
            val totalSec = (remainingMs / 1000L).coerceAtLeast(0L)
            val hours = totalSec / 3600L
            val mins = (totalSec % 3600L) / 60L
            val secs = totalSec % 60L
            return if (hours > 0L) {
                String.format(java.util.Locale.US, "%d:%02d:%02d", hours, mins, secs)
            } else {
                String.format(java.util.Locale.US, "%02d:%02d", mins, secs)
            }
        }
    }
}

class SleepTimerManager(
    private val onTick: (SleepTimerState) -> Unit,
    private val onExpired: () -> Unit
) {
    private val engine = SleepTimerEngine()
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            val state = engine.currentState()
            if (!state.isActive) return
            if (engine.isExpired()) {
                engine.cancel()
                onTick(SleepTimerState())
                onExpired()
            } else {
                onTick(state)
                handler.postDelayed(this, 1000L)
            }
        }
    }

    fun getState(): SleepTimerState = engine.currentState()

    fun startMinutes(minutes: Int) {
        handler.removeCallbacks(ticker)
        val state = engine.startCountdown(minutes * 60_000L)
        onTick(state)
        if (state.isActive) {
            handler.postDelayed(ticker, 1000L)
        }
    }

    fun startEndOfMedia() {
        handler.removeCallbacks(ticker)
        onTick(engine.startEndOfMedia())
    }

    fun extendMinutes(minutes: Int) {
        val state = engine.extend(minutes * 60_000L)
        onTick(state)
    }

    fun onMediaEnded(): Boolean {
        if (engine.shouldTriggerOnMediaEnded()) {
            cancel()
            onExpired()
            return true
        }
        return false
    }

    fun cancel() {
        handler.removeCallbacks(ticker)
        engine.cancel()
        onTick(SleepTimerState())
    }
}
