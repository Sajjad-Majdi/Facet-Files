package com.sm.ganjeh.design

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.sm.ganjeh.core.warn
import kotlin.math.sin
import kotlinx.coroutines.flow.collectLatest

/** How this phone can hear: in the field itself, only in a window of the system, or not at all. */
private enum class Way { DIRECT, WINDOW, NONE }

private var talking: Voice? = null

/** Ends listening, when the person goes on to something else. */
fun hush() {
    talking?.stop()
}

/** The field as it was when listening began, and what was last put into it from here. */
private class Typed(private val state: TextFieldState) {
    private var before = ""
    private var after = ""
    var last = ""
        private set

    fun mark() {
        val t = state.text.toString()
        before = t.substring(0, state.selection.min)
        after = t.substring(state.selection.max)
        last = t
    }

    fun say(words: String) {
        val (s, at) = joined(before, words, after)
        last = s
        state.edit {
            replace(0, length, s)
            placeCursorBeforeCharAt(at)
        }
    }
}

/** The microphone of a search field (give it to [Field] as `end`); nothing at all on a phone that cannot hear. */
@Composable
fun MicButton(state: TextFieldState) {
    val context = LocalContext.current
    val app = context.applicationContext
    val activity = LocalActivity.current
    val focus = LocalFocusManager.current
    val keys = LocalSoftwareKeyboardController.current
    val seen = LocalOnScreen.current
    val fake = voiceFake
    val way = remember(fake != null) { if (fake != null) Way.DIRECT else wayOf(app) }

    var hearing by remember { mutableStateOf(Hearing.IDLE) }
    val level = remember { mutableFloatStateOf(0f) }
    val typed = remember(state) { Typed(state) }
    val voice = remember(state) {
        val main = Handler(Looper.getMainLooper())
        Voice(
            ears = { local, to -> voiceFake?.invoke(to) ?: PhoneEars(app, local, voiceTag(Lang.fa), to) },
            later = { ms, task -> val r = Runnable(task); main.postDelayed(r, ms); { main.removeCallbacks(r) } },
            write = typed::say, changed = { hearing = it }, loud = { level.floatValue = it }, tell = ::tell,
        )
    }

    fun listen() {
        typed.mark()
        talking = voice
        voice.start(onDevice(app), SpeechRecognizer.isRecognitionAvailable(app))
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        if (yes) listen() else refused(context, activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false)
    }
    val window = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { typed.mark(); typed.say(it) }
    }
    fun press() {
        if (voice.state != Hearing.IDLE) return voice.end()
        // the keyboard would hide the results; a tap on the field brings it back
        focus.clearFocus()
        keys?.hide()
        when {
            way == Way.WINDOW -> runCatching { window.launch(speechIntent(app.packageName, voiceTag(Lang.fa), false)) }.onFailure { warn("voice window", it); tell(Miss.OTHER) }
            voiceFake != null || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> listen()
            else -> ask.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // a test build can be fed by a fake recogniser; it starts by itself
    if (fake != null) LaunchedEffect(fake) { voice.stop(); press() }
    DisposableEffect(voice) { onDispose { voice.stop(); if (talking === voice) talking = null } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { voice.stop() }
    LaunchedEffect(voice, seen) { if (!seen) voice.stop() }
    // typing, clearing or any other change of the text ends it
    LaunchedEffect(voice) { snapshotFlow { state.text.toString() }.collect { if (it != typed.last) voice.stop() } }

    val p = C
    val on by animateFloatAsState(if (hearing == Hearing.IDLE) 0f else 1f, M.move(), label = "")
    val live by animateFloatAsState(if (hearing == Hearing.LISTENING) 1f else 0f, M.slowFade, label = "")
    val busy by animateFloatAsState(if (hearing == Hearing.STARTING || hearing == Hearing.ENDING) 1f else 0f, M.slowFade, label = "")
    val loud = remember { Animatable(0f) }
    LaunchedEffect(Unit) { snapshotFlow { level.floatValue }.collectLatest { loud.animateTo(it, spring(1f, 300f)) } }
    val run = if (hearing != Hearing.IDLE && seen) rememberInfiniteTransition(label = "").animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing)), "") else null

    AnimatedVisibility(way != Way.NONE, enter = M.popIn, exit = M.popOut) {
        IconBtn(
            Ic.mic, if (hearing == Hearing.IDLE) tr("جستجو با گفتن", "Search by voice") else tr("پایان شنیدن", "Stop listening"),
            Modifier.drawBehind {
                val r = size.minDimension / 2
                val a = on.coerceIn(0f, 1f)
                val turn = run?.value ?: 0f
                if (a > 0f) {
                    val breath = .04f * sin(turn * 2 * Math.PI.toFloat())
                    drawCircle(p.accent, r * (.66f + .12f * live + .42f * loud.value + breath) * a, alpha = .2f * a)
                    drawCircle(p.soft, r * (.64f + breath) * a, alpha = a)
                }
                if (busy > 0f) {
                    val s = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
                    val i = r * .16f
                    drawArc(p.accent, 360f * turn, 90f, false, Offset(i, i), Size(size.width - 2 * i, size.height - 2 * i), alpha = busy.coerceIn(0f, 1f), style = s)
                }
            },
            size = 20.dp, color = if (hearing == Hearing.IDLE) null else p.onSoft, onClick = ::press,
        )
    }
}

private fun onDevice(c: Context) = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)

private fun wayOf(c: Context) = when {
    SpeechRecognizer.isRecognitionAvailable(c) || onDevice(c) -> Way.DIRECT
    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(c.packageManager) != null -> Way.WINDOW
    else -> Way.NONE
}

private fun tell(why: Miss) = when (why) {
    Miss.NOTHING -> Toaster.show(tr("صدایی شنیده نشد", "Nothing was heard"))
    Miss.NETWORK -> Toaster.show(tr("اتصال اینترنت برقرار نیست", "No network connection"), danger = true)
    Miss.BUSY -> Toaster.show(tr("تشخیص گفتار مشغول است", "Voice typing is busy"))
    Miss.LANGUAGE -> Toaster.show(tr("این گوشی گفتار فارسی را تشخیص نمی‌دهد", "This phone cannot recognise English speech"), danger = true)
    Miss.PERMISSION -> Toaster.show(tr("سرویس گفتار اجازه‌ی میکروفون ندارد", "The speech service may not use the microphone"), danger = true)
    Miss.OTHER -> Toaster.show(tr("تشخیص گفتار انجام نشد", "Voice typing did not work"), danger = true)
}

private fun refused(c: Context, forGood: Boolean) =
    Toaster.show(tr("اجازه‌ی میکروفون داده نشده", "The microphone is not allowed"), if (forGood) tr("تنظیمات", "Settings") else null, danger = true) {
        c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null)))
    }

/** What a recogniser is asked; one that does not know an extra passes over it. */
private fun speechIntent(pkg: String, tag: String, local: Boolean, mixed: Boolean = true) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, pkg)
    // time to think between two words
    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
    .apply {
        // every word as it was said
        if (Build.VERSION.SDK_INT >= 33) putExtra(RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS, false)
        if (local) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        // English words inside Persian
        if (mixed && Build.VERSION.SDK_INT >= 34 && sameLanguage(tag, "fa")) {
            val both = arrayListOf(tag, voiceTag(false))
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, both)
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
            putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, both)
        }
    }

/** The recogniser of the phone. Everything happens on the main thread. */
private class PhoneEars(private val app: Context, private val local: Boolean, private val tag: String, private val to: Heard) : Ears, RecognitionListener {
    private var rec: SpeechRecognizer? = null
    private var closed = false

    /** asked without the wish for two languages: some recognisers refuse it instead of passing over it */
    private var simple = false

    override fun start() {
        try {
            val r = if (local && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(app) else SpeechRecognizer.createSpeechRecognizer(app)
            rec = r
            r.setRecognitionListener(this)
            val ask = speechIntent(app.packageName, tag, local)
            if (local && Build.VERSION.SDK_INT >= 33) r.checkRecognitionSupport(ask, app.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    if (closed) return
                    if (support.installedOnDeviceLanguages.any { sameLanguage(it, tag) }) listen(ask) else to.failed(Miss.LANGUAGE)
                }

                override fun onError(error: Int) {
                    if (!closed) to.failed(Miss.LANGUAGE)
                }
            }) else listen(ask)
        } catch (e: Exception) {
            warn("voice start", e)
            to.failed(Miss.OTHER)
        }
    }

    private fun listen(ask: Intent) {
        runCatching { rec?.startListening(ask) }.onFailure { warn("voice listen", it); to.failed(Miss.OTHER) }
    }

    override fun finish() {
        runCatching { rec?.stopListening() }.onFailure { warn("voice finish", it) }
    }

    override fun close() {
        closed = true
        runCatching { rec?.destroy() }.onFailure { warn("voice close", it) }
        rec = null
    }

    private fun first(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    override fun onReadyForSpeech(params: Bundle?) = to.ready()
    // about -2 (quiet) to 10 (loud)
    override fun onRmsChanged(rmsdB: Float) = to.level(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
    override fun onPartialResults(partialResults: Bundle?) = to.words(first(partialResults), false)
    override fun onResults(results: Bundle?) = to.words(first(results), true)
    override fun onEndOfSpeech() = to.ended()

    override fun onError(error: Int) {
        warn("voice error $error")
        // 5 a wrong wish, 12 to 14 about the language
        if (!simple && !local && !closed && Build.VERSION.SDK_INT >= 34 && (error == SpeechRecognizer.ERROR_CLIENT || error in 12..14)) {
            simple = true
            listen(speechIntent(app.packageName, tag, false, mixed = false))
            return
        }
        to.failed(
            when (error) {
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> Miss.NETWORK
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Miss.NOTHING
                // 10 too many requests, 11 the service went away
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, 10, 11 -> Miss.BUSY
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Miss.PERMISSION
                // 12 language not supported, 13 not there now
                12, 13 -> Miss.LANGUAGE
                else -> Miss.OTHER
            },
        )
    }

    override fun onBeginningOfSpeech() {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
}
