package com.sm.ganjeh.core

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.ln

/** [gains] in dB for [Eq.bands]; [bass] 0..1 lifts the lowest bands on top. */
data class EqState(val on: Boolean = false, val gains: List<Float> = List(Eq.bands.size) { 0f }, val bass: Float = 0f)

/** Ten-band equalizer with a limiter so that a boost never crackles. Remembered per output (speaker, wire, bluetooth). */
@androidx.annotation.OptIn(UnstableApi::class)
object Eq {
    /** centre of each band in Hz */
    val bands = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    const val MAX_DB = 12f

    private val f = MutableStateFlow(EqState())
    val state: StateFlow<EqState> get() = f

    /** "speaker", "wire" or "bluetooth" */
    val output: StateFlow<String> get() = out
    private val out = MutableStateFlow("speaker")

    private var dp: DynamicsProcessing? = null
    private var eq: Equalizer? = null
    private var player: ExoPlayer? = null

    /** what the effect holds now; only changes are sent while a finger draws the curve */
    private val sent = FloatArray(bands.size + 1)
    private val am get() = Core.app.getSystemService(AudioManager::class.java)

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(a: Array<out AudioDeviceInfo>?) = look()
        override fun onAudioDevicesRemoved(r: Array<out AudioDeviceInfo>?) = look()
    }
    private val ids = object : Player.Listener {
        override fun onAudioSessionIdChanged(id: Int) = make()
    }

    /** Reads the setting of the present output (also before anything plays). */
    fun look() {
        val t = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        val o = when {
            t.any { it == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it == AudioDeviceInfo.TYPE_BLE_HEADSET || it == AudioDeviceInfo.TYPE_HEARING_AID } -> "bluetooth"
            t.any { it == AudioDeviceInfo.TYPE_WIRED_HEADSET || it == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it == AudioDeviceInfo.TYPE_USB_HEADSET || it == AudioDeviceInfo.TYPE_USB_DEVICE } -> "wire"
            else -> "speaker"
        }
        out.value = o
        val s = Core.sp.getString("eq.$o", null)?.split(' ')?.mapNotNull { it.toFloatOrNull() }
        f.value = if (s?.size == bands.size + 2) EqState(s[0] == 1f, s.subList(2, s.size), s[1]) else EqState()
        apply()
    }

    fun set(s: EqState) {
        f.value = s
        Core.sp.edit().putString("eq.${out.value}", (listOf(if (s.on) 1f else 0f, s.bass) + s.gains).joinToString(" ")).apply()
        apply()
    }

    internal fun attach(p: ExoPlayer) {
        player = p
        p.addListener(ids)
        am.registerAudioDeviceCallback(devices, Core.main)
        make()
    }

    internal fun detach() {
        am.unregisterAudioDeviceCallback(devices)
        free()
        player = null
    }

    private fun free() {
        runCatching { dp?.release(); eq?.release() }
        dp = null
        eq = null
        sent.fill(Float.NaN)
    }

    private fun make() { free(); look() }

    /** What the filter really gets: the curve plus the bass lift. */
    private fun gain(s: EqState, i: Int) = s.gains[i] + when (i) { 0, 1 -> 9f; 2 -> 6f; 3 -> 2.5f; else -> 0f } * s.bass

    private fun apply() {
        val s = f.value
        val id = player?.audioSessionId ?: return
        if (id == 0) return
        if (!s.on) { free(); return }
        try {
            if (dp == null && eq == null) create(id)
            dp?.let { d ->
                for (i in bands.indices) {
                    if (sent[i] == gain(s, i)) continue
                    sent[i] = gain(s, i)
                    val edge = if (i == bands.lastIndex) 20_000f else kotlin.math.sqrt(bands[i].toFloat() * bands[i + 1])
                    d.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, edge, gain(s, i)))
                }
                val room = -(bands.indices.maxOf { gain(s, it) }.coerceAtLeast(0f)) * .5f
                if (sent[bands.size] != room) { sent[bands.size] = room; d.setInputGainAllChannelsTo(room) }
            }
            eq?.let { e ->
                val r = e.bandLevelRange
                for (b in 0 until e.numberOfBands) {
                    val hz = e.getCenterFreq(b.toShort()) / 1000f
                    val near = bands.indices.minBy { abs(ln(bands[it] / hz)) }
                    e.setBandLevel(b.toShort(), (gain(s, near) * 100).toInt().coerceIn(r[0].toInt(), r[1].toInt()).toShort())
                }
            }
        } catch (e: Exception) {
            warn("equalizer", e)
            // another app may have taken the effect: make a new one next time
            free()
        }
    }

    private fun create(id: Int) {
        try {
            val c = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, bands.size, false, 0, false, 0, true,
            ).build()
            dp = DynamicsProcessing(0, id, c).apply {
                setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f))
                enabled = true
            }
        } catch (e: Exception) {
            warn("no dynamics effect, plain equalizer", e)
            eq = Equalizer(0, id).apply { enabled = true }
        }
    }
}
