// 語音回答的意圖判斷（關鍵詞，不需要大型語言模型，離線可用）。
// 原則：寧可「不清楚」也不要誤判為同意（討論01 §2 Step3、第一步規劃）。

// 長的詞放前面，避免「先不要」被拆成「先不」＋「要」
const NO_PHRASES = /(先不要|先不用|不需要|沒有要|不要|不用|不必|免了|免啦|算了|先不|等一下|等等|不好|別)/g;
const NEGATION = /[不沒別免]/;
const YES = /(好|要|可以|對|是|回報|同意|麻煩|沒問題|ok|okay|嗯)/i;

/** 回傳 'yes' | 'no' | 'unclear' */
export function classifyConsent(raw) {
  const text = String(raw || '').trim().replace(/[，。！？、\s,.!?]/g, '');
  if (!text) return 'unclear';
  if (NO_PHRASES.test(text)) {
    NO_PHRASES.lastIndex = 0;
    const rest = text.replace(NO_PHRASES, '');
    return YES.test(rest) ? 'unclear' : 'no';
  }
  NO_PHRASES.lastIndex = 0;
  if (NEGATION.test(text)) return 'unclear'; // 例如「要不要」「好不好」
  if (YES.test(text)) return 'yes';
  return 'unclear';
}
