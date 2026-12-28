package com.mobilerun.portal.kore

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log

/**
 * 1.2.1: call-style audio for a Kore session on a phone. MODE_IN_COMMUNICATION makes the
 * VOICE_COMMUNICATION mic path run the platform echo canceller with Kore's playback
 * (USAGE_VOICE_COMMUNICATION track) as its reference. Output stays on the loudspeaker.
 * Everything is restored on [release]. TV never calls this.
 */
@Suppress("DEPRECATION")
class KoreAudioRoute(ctx: Context) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var active = false
    private var prevMode = AudioManager.MODE_NORMAL
    private var prevSpeaker = false
    private var prevCallVol = -1

    @Synchronized fun acquire() {
        if (active) return
        runCatching {
            prevMode = am.mode
            prevSpeaker = am.isSpeakerphoneOn
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            speakerOn()
            // Call volume is a separate stream; bring it up to the media volume ratio so Kore stays loud.
            val mMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cMax = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
            val cur = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
            val want = (am.getStreamVolume(AudioManager.STREAM_MUSIC).toDouble() / mMax * cMax).toInt().coerceIn(1, cMax)
            if (want > cur) { prevCallVol = cur; runCatching { am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, want, 0) } }
            active = true
            Log.i(KoreLog.TAG, "audio: MODE_IN_COMMUNICATION + speaker (prev mode=$prevMode)")
        }.onFailure { Log.w(KoreLog.TAG, "audio: comm mode failed ${it.javaClass.simpleName}") }
    }

    private fun speakerOn() {
        if (Build.VERSION.SDK_INT >= 31) {
            val spk = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            // A wired/BT headset, if connected, is left alone (no echo there anyway).
            val headset = am.availableCommunicationDevices.any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            if (spk != null && !headset) am.setCommunicationDevice(spk)
        } else {
            am.isSpeakerphoneOn = true
        }
    }

    @Synchronized fun release() {
        if (!active) return
        active = false
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            else am.isSpeakerphoneOn = prevSpeaker
            if (prevCallVol >= 0) runCatching { am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, prevCallVol, 0) }
            prevCallVol = -1
            am.mode = prevMode
            Log.i(KoreLog.TAG, "audio: mode restored ($prevMode)")
        }
    }
}
