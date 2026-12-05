package ru.seabattle.lan.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import ru.seabattle.lan.R

class SoundManager(context: Context) {

    var enabled: Boolean = true

    private val soundPool: SoundPool
    private val clickId: Int
    private val radarId: Int
    private val shipPlaceId: Int
    private val shotId: Int
    private val splashId: Int
    private val hitId: Int
    private val sunkId: Int
    private val victoryId: Int
    private val defeatId: Int

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        soundPool = SoundPool.Builder()
            .setMaxStreams(8)
            .setAudioAttributes(attrs)
            .build()

        clickId = soundPool.load(context, R.raw.snd_click, 1)
        radarId = soundPool.load(context, R.raw.snd_radar, 1)
        shipPlaceId = soundPool.load(context, R.raw.snd_ship_place, 1)
        shotId = soundPool.load(context, R.raw.snd_shot, 1)
        splashId = soundPool.load(context, R.raw.snd_splash, 1)
        hitId = soundPool.load(context, R.raw.snd_hit, 1)
        sunkId = soundPool.load(context, R.raw.snd_sunk, 1)
        victoryId = soundPool.load(context, R.raw.snd_victory, 1)
        defeatId = soundPool.load(context, R.raw.snd_defeat, 1)
    }

    fun playClick() = play(clickId, 0.7f)
    fun playRadar() = play(radarId, 0.75f)
    fun playShipPlace() = play(shipPlaceId, 0.85f)
    fun playShot() = play(shotId, 0.75f)
    fun playSplash() = play(splashId, 0.85f)
    fun playHit() = play(hitId, 0.95f)
    fun playSunk() = play(sunkId, 1.0f)
    fun playVictory() = play(victoryId, 0.95f)
    fun playDefeat() = play(defeatId, 0.9f)

    private fun play(id: Int, volume: Float) {
        if (!enabled || id == 0) return
        try {
            soundPool.play(id, volume, volume, 1, 0, 1.0f)
        } catch (_: Exception) {
        }
    }

    fun release() {
        try {
            soundPool.release()
        } catch (_: Exception) {
        }
    }
}
