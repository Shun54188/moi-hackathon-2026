package tw.hackathon.wuai.feedback

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import tw.hackathon.wuai.assess.ScanStatus
import tw.hackathon.wuai.assess.StatusKind
import tw.hackathon.wuai.assess.StatusListener

/** 穩定狀態變成「前方有障礙物」時，震動兩下。 */
class VibrationFeedback(context: Context) : StatusListener {

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    override fun onStableChange(status: ScanStatus) {
        if (status.kind != StatusKind.IN_PATH) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 200, 120, 200), -1))
    }
}
