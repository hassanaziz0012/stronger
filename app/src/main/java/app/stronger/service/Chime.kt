package app.stronger.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

/**
 * Plays the phone's notification sound over music, which other apps lower (duck) until it's done.
 *
 * The music only comes back up when the audio focus is given back, so that can't depend on the
 * player reporting its end: a player nothing refers to can be garbage-collected mid-sound, the CPU
 * can sleep before the report arrives, and some sound files loop forever. So the player is held here,
 * the CPU is kept awake, and a deadline gives the focus back whatever happens. Main thread only.
 */
class Chime(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var playing: Playing? = null

    fun play() {
        stop()
        playing = Playing().also { it.start() }
    }

    /** Cuts the sound short, if one is playing, and lets the music back up. */
    fun stop() {
        playing?.end()
    }

    private inner class Playing {
        // Notification usage: alarm usage mutes media on headphones while it plays.
        private val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        private val audio = context.getSystemService(AudioManager::class.java)
        private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()
        private val player = MediaPlayer()
        private val awake = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "stronger:chime").apply { setReferenceCounted(false) }
        private val deadline = Runnable { end() }
        private var ended = false

        fun start() {
            awake.acquire(2 * MAX_MS + 1_000)
            handler.postDelayed(deadline, MAX_MS)
            runCatching {
                player.setAudioAttributes(attrs)
                player.setDataSource(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
                player.setOnCompletionListener { end() }
                player.setOnErrorListener { _, _, _ -> end(); true }
                player.setOnPreparedListener { sound() }
                player.prepareAsync()
            }.onFailure { end() }
        }

        private fun sound() {
            if (ended) return
            runCatching {
                val length = player.duration.takeIf { it > 0 }?.toLong() ?: MAX_MS
                handler.removeCallbacks(deadline)
                handler.postDelayed(deadline, (length + GRACE_MS).coerceAtMost(MAX_MS))
                audio.requestAudioFocus(focus)
                player.start()
            }.onFailure { end() }
        }

        fun end() {
            if (ended) return
            ended = true
            handler.removeCallbacks(deadline)
            runCatching { player.release() }
            audio.abandonAudioFocusRequest(focus)
            if (awake.isHeld) awake.release()
            if (playing === this) playing = null
        }
    }

    companion object {
        /** The longest music may stay lowered for one chime; longer sounds are cut off. */
        const val MAX_MS = 4_000L
        /** How long past its length a sound may take to report that it's done. */
        const val GRACE_MS = 300L
    }
}
