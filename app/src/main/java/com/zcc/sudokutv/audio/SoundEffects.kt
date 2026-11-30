package com.zcc.sudokutv.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Build
import com.zcc.sudokutv.R

/**
 * Short UI sounds plus the victory jingle. Everything is best-effort: a device without working
 * audio must never break gameplay, so load and playback failures are swallowed.
 */
class SoundEffects(context: Context) {
    private val appContext = context.applicationContext
    private val pool: SoundPool = createPool()
    private val digitId = loadSound(R.raw.double_click)
    private val clickId = loadSound(R.raw.mouse_click_1)
    private var released = false

    /** Confirmed number placed on the board. */
    fun playDigit() = play(digitId)

    /** Digit typed on the level-select keypad. */
    fun playClick() = play(clickId)

    /** Completed a puzzle correctly. */
    fun playVictory() {
        if (released) return
        runCatching {
            MediaPlayer.create(appContext, R.raw.victory_winning)?.let { player ->
                player.setOnCompletionListener { it.release() }
                player.start()
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        runCatching { pool.release() }
    }

    private fun play(id: Int) {
        if (released || id == 0) return
        runCatching { pool.play(id, 1f, 1f, 1, 0, 1f) }
    }

    private fun loadSound(resId: Int): Int =
        runCatching { pool.load(appContext, resId, 1) }.getOrDefault(0)

    private companion object {
        fun createPool(): SoundPool =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                SoundPool.Builder()
                    .setMaxStreams(3)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .build()
            } else {
                @Suppress("DEPRECATION")
                SoundPool(3, AudioManager.STREAM_MUSIC, 0)
            }
    }
}
