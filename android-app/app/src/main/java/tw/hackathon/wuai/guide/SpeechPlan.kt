package tw.hackathon.wuai.guide

/**
 * 語音排隊規則（純邏輯，Voice 照著做）：
 *  - 沒在唸：立刻唸
 *  - 正在唸普通提醒、新來的是「前方很近」：打斷，立刻唸
 *  - 其他情況：排在後面，而且只留最新的一句（舊的過時了就丟掉）
 *  - 排隊的話等超過 [maxWaitMs]、或那件事已經不在了：不唸
 */
class SpeechPlan(private val maxWaitMs: Long = 3_000) {
    data class Item(val text: String, val urgent: Boolean, val key: String = "", val atMs: Long = 0)

    var speaking: Item? = null
        private set
    var queued: Item? = null
        private set

    /** 送一句話進來；回傳現在就要唸（會打斷目前這句）的話，null＝排隊或不用唸。 */
    fun submit(item: Item): Item? {
        val cur = speaking
        return when {
            cur == null -> { speaking = item; queued = null; item }
            cur.text == item.text -> null // 正在唸同一句
            item.urgent && !cur.urgent -> { speaking = item; queued = null; item }
            else -> { queued = item; null }
        }
    }

    /** 使用者主動要聽（重唸、問答）：一定立刻唸。 */
    fun force(item: Item): Item {
        speaking = item
        queued = null
        return item
    }

    /** 目前這句唸完了；回傳接著要唸的話。 */
    fun finished(nowMs: Long, stillValid: (Item) -> Boolean): Item? {
        speaking = null
        val q = queued ?: return null
        queued = null
        if (nowMs - q.atMs > maxWaitMs || !stillValid(q)) return null
        speaking = q
        return q
    }

    /** 丟掉排隊中的那句。 */
    fun dropQueued() {
        queued = null
    }

    fun clear() {
        speaking = null
        queued = null
    }
}
