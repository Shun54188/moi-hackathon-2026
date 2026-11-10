package tw.hackathon.wuai.feedback

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tw.hackathon.wuai.assess.ScanStatus
import tw.hackathon.wuai.assess.StatusKind
import tw.hackathon.wuai.assess.StatusListener
import java.util.Locale

/**
 * 語音播報：穩定狀態改變時，用手機內建的文字轉語音念出狀態文字。
 *
 * - 語音在手機上合成，不需要網路。
 * - TalkBack 開著時預設「關閉」，因為狀態列本身是 liveRegion，TalkBack 已經會念，避免念兩次。
 */
class SpeechFeedback(context: Context) : StatusListener, TextToSpeech.OnInitListener {

    enum class Mode(val zh: String) {
        ALL("全部"),
        FRONT_ONLY("只念前方"),
        OFF("關閉"),
        ;

        fun next(): Mode = entries[(ordinal + 1) % entries.size]
    }

    enum class Engine { INITIALIZING, READY, NO_CHINESE, FAILED }

    private val _mode = MutableStateFlow(
        if (isTalkBackOn(context)) Mode.OFF else Mode.ALL,
    )
    val mode: StateFlow<Mode> = _mode.asStateFlow()

    private val _engine = MutableStateFlow(Engine.INITIALIZING)
    val engine: StateFlow<Engine> = _engine.asStateFlow()

    private val tts = TextToSpeech(context.applicationContext, this)

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            _engine.value = Engine.FAILED
            return
        }
        val chosen = listOf(Locale.TAIWAN, Locale.TRADITIONAL_CHINESE, Locale.CHINESE).firstOrNull { loc ->
            val r = tts.setLanguage(loc)
            r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        }
        if (chosen == null) {
            _engine.value = Engine.NO_CHINESE
            return
        }
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        tts.setSpeechRate(1.05f)
        Log.i(TAG, "語音已就緒：$chosen")
        _engine.value = Engine.READY
    }

    fun cycleMode(): Mode {
        val m = _mode.value.next()
        _mode.value = m
        if (m == Mode.OFF) tts.stop()
        return m
    }

    override fun onStableChange(status: ScanStatus) {
        if (!shouldSpeak(_mode.value, status.kind)) return
        say(spoken(status), flush = true)
    }

    /** 念一段固定文字（例如回報詢問）。語音關閉或未就緒時不念。 */
    fun say(text: String, flush: Boolean = false) {
        if (_engine.value != Engine.READY || _mode.value == Mode.OFF) return
        val queue = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        tts.speak(text, queue, null, "wuai-${System.nanoTime()}")
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }

    companion object {
        private const val TAG = "SpeechFeedback"

        fun shouldSpeak(mode: Mode, kind: StatusKind): Boolean = when (mode) {
            Mode.OFF -> false
            Mode.ALL -> true
            Mode.FRONT_ONLY -> kind == StatusKind.IN_PATH || kind == StatusKind.VIEW_BLOCKED
        }

        /** 括號念出來很怪，改成逗號。 */
        fun spoken(status: ScanStatus): String =
            status.message.replace("（", "，").replace("）", "").replace("：", "，")

        private fun isTalkBackOn(context: Context): Boolean =
            context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
    }
}
