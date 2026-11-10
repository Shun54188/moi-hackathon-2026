package tw.hackathon.wuai.log

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 把試用紀錄寫成 CSV，放在 App 專屬資料夾：
 * 手機內部儲存空間/Android/data/tw.hackathon.wuai/files/logs/
 *
 * 檔頭加 UTF-8 BOM，用 Excel 開啟中文才不會亂碼。只有文字，沒有影像。
 */
class LogFile private constructor(val file: File) {

    @Synchronized
    fun appendLine(line: String) {
        try {
            file.appendText(line + "\r\n", Charsets.UTF_8)
        } catch (t: Throwable) {
            Log.w(TAG, "寫入紀錄失敗", t)
        }
    }

    /** 用系統分享選單把 CSV 傳出去（由使用者自己選要傳到哪裡）。 */
    fun shareIntent(context: Context): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.logs", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "無礙智瞳試用紀錄 ${file.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "分享試用紀錄").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    companion object {
        private const val TAG = "LogFile"

        fun create(context: Context): LogFile {
            val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "logs").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
            val f = File(dir, "wuai_log_$stamp.csv")
            f.writeText(Char(0xFEFF).toString(), Charsets.UTF_8) // UTF-8 BOM
            return LogFile(f)
        }
    }
}
