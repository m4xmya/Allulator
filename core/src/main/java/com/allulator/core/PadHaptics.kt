package com.allulator.core

import android.annotation.TargetApi
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.media.AudioTrack
import android.os.Build
import android.util.Log

/**
 * Plays a [HapticWave] on the handles of a DualSense. On the cable the controller is a sound card with four channels, and the last two are
 * the handles. That needs Android 14: before it an app could not ask for four channels, and two would come out of the controller's speaker.
 */
@TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal class PadHaptics private constructor(private val audio: AudioManager, val device: AudioDeviceInfo, private val mixer: AudioMixerAttributes) {
    /** Percent. */
    @Volatile var strength = 100
    /** The sound really goes to the controller. Until that is known it is taken to be so. */
    @Volatile var works = true
        private set
    @Volatile private var over = false
    private val lock = Object()
    private val wave = HapticWave(RATE)   // under lock
    private var lastMs = 0L
    private val thread = Thread(::run, "pad-haptics").apply { isDaemon = true; priority = Thread.MAX_PRIORITY }

    fun play(change: HapticWave.() -> Unit) = synchronized(lock) {
        wave.change()
        lastMs = now()
        lock.notifyAll()
    }

    fun stop() {
        over = true
        synchronized(lock) { lock.notifyAll() }
    }

    private fun run() {
        // Nothing is opened before a game vibrates: Allulator's own process has one of these too, and the four channels are asked for once for both
        synchronized(lock) { while (!over && wave.still) lock.wait() }
        if (over) return
        var track: AudioTrack? = null
        try {
            if (!audio.setPreferredMixerAttributes(ATTRIBUTES, device, mixer)) return
            val least = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_QUAD, AudioFormat.ENCODING_PCM_16BIT)
            track = AudioTrack.Builder().setAudioAttributes(ATTRIBUTES).setAudioFormat(mixer.format).setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).setBufferSizeInBytes(maxOf(least, CHUNK * 8 * 4)).build()
            track.preferredDevice = device
            val part = ShortArray(CHUNK * 4)
            var played = 0
            while (!over) {
                synchronized(lock) {
                    if (wave.still && now() - lastMs > REST_MS) {
                        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) { track.pause(); track.flush() }
                        while (!over && wave.still) lock.wait()
                    }
                    wave.fill(part, LOUD * strength / 100f)
                }
                if (over) break
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                if (track.write(part, 0, part.size) < 0) return
                if (++played == LOOK_AFTER && track.routedDevice?.id != device.id) {
                    Log.i(TAG, "the sound went to ${track.routedDevice?.productName} and not to the controller")
                    return
                }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "fine vibration", e)   // the cable was pulled, or this phone cannot do it after all
        } finally {
            works = false
            runCatching { track?.release() }
            runCatching { audio.clearPreferredMixerAttributes(ATTRIBUTES, device) }
        }
    }

    companion object {
        private const val TAG = "PadFeel"
        private const val RATE = 48_000
        /** A hundredth of a second. */
        private const val CHUNK = RATE / 100
        private const val REST_MS = 3000L
        private const val LOOK_AFTER = 25
        private const val LOUD = 0.8f
        private val ATTRIBUTES = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

        private fun now() = System.nanoTime() / 1_000_000

        /** @return null when there is none, or the phone does not offer its four channels */
        fun find(audio: AudioManager): PadHaptics? {
            val usb = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
            val device = usb.firstOrNull { "wireless controller" in it.productName.toString().lowercase() } ?: usb.singleOrNull() ?: return null
            val mixer = audio.getSupportedMixerAttributes(device).firstOrNull {
                it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT && it.format.channelCount == 4 && it.format.sampleRate == RATE && it.format.encoding == AudioFormat.ENCODING_PCM_16BIT
            }
            Log.i(TAG, "sound of ${device.productName}: ${if (mixer == null) "not four channels" else "four channels"}")
            return mixer?.let { PadHaptics(audio, device, it) }
        }

        fun start(audio: AudioManager): PadHaptics? = find(audio)?.also { it.thread.start() }
    }
}
