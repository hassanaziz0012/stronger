package app.stronger

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.stronger.service.Chime
import java.io.IOException
import java.time.Duration
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

/** Music is lowered while [Chime] holds the audio focus, so every way a sound can end has to give it back. */
@RunWith(RobolectricTestRunner::class)
// SDK 35 like Screenshot, which runs next: loading Robolectric's native code for 34 first makes its 35 fail.
// Without the app itself: its startup would still be saving settings when a test here ends (see AppUi.letSettingsBeSaved).
@Config(sdk = [35], application = Application::class)
class ChimeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = shadowOf(context.getSystemService(AudioManager::class.java))
    private val source = DataSource.toDataSource(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
    private lateinit var player: MediaPlayer

    private fun sound(lengthMs: Int) {
        ShadowMediaPlayer.addMediaInfo(source, ShadowMediaPlayer.MediaInfo(lengthMs, 0))
        ShadowMediaPlayer.setCreateListener { created, _ -> player = created }
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun assertLowered() { assertNotNull(audio.lastAudioFocusRequest); assertNull(audio.lastAbandonedAudioFocusRequest) }
    private fun assertBackUp() = assertSame(audio.lastAudioFocusRequest.audioFocusRequest, audio.lastAbandonedAudioFocusRequest)

    @Test fun musicComesBackWhenTheSoundEnds() {
        sound(1_000)
        Chime(context).play()
        pass(500)
        assertLowered()
        pass(600)
        assertBackUp()
    }

    @Test fun musicComesBackWhenThePlayerNeverReportsItsEnd() {
        sound(1_000)
        Chime(context).play()
        pass(100)
        player.setOnCompletionListener(null)
        pass(800)
        assertLowered()
        pass(500)
        assertBackUp()
    }

    @Test fun aLongSoundIsCutOff() {
        sound(60_000)
        Chime(context).play()
        pass(100)
        assertLowered()
        pass(Chime.MAX_MS)
        assertBackUp()
    }

    @Test fun stoppingGivesTheMusicBackAtOnce() {
        sound(1_000)
        val chime = Chime(context)
        chime.play()
        pass(100)
        assertLowered()
        chime.stop()
        assertBackUp()
    }

    @Test fun aSoundThatCannotPlayNeverLowersMusic() {
        ShadowMediaPlayer.addException(source, IOException("gone"))
        Chime(context).play()
        pass(100)
        assertNull(audio.lastAudioFocusRequest)
    }
}
