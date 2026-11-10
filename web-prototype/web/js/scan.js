// 掃描模式（第一步）：開啟後鏡頭 → 連續辨識障礙物 → 判斷是否落在行進範圍。
// 只做「看見」：說出是什麼、在不在前方行進範圍。不說「可以通過」。
// 之後的語音播報、回報警察機關，從 onStableChange() 接出去。
import { load, detect } from './detector.js';

const $ = (id) => document.getElementById(id);
const video = $('video'), canvas = $('overlay'), ctx = canvas.getContext('2d');
const statusEl = $('status'), statusText = $('status-text'), listEl = $('list'), btn = $('toggle');

// 行進範圍：畫面下方的梯形（比例座標，近寬遠窄）。之後可依支架高度調整。
const CORRIDOR = { topY: 0.45, bottomY: 1.0, topHalf: 0.16, bottomHalf: 0.38 };
const HISTORY = 4, NEED = 3; // 最近 4 次有 3 次相同才更新狀態，避免閃爍

let stream = null, running = false, wakeLock = null;
let history = [], shown = null;

function setStatus(kind, text) {
  statusEl.className = 'status ' + kind;
  statusText.textContent = text;
}

// 影片 → 畫面座標（object-fit: cover）
function mapper() {
  const vw = video.videoWidth, vh = video.videoHeight;
  const cw = canvas.clientWidth, ch = canvas.clientHeight;
  const s = Math.max(cw / vw, ch / vh);
  const ox = (cw - vw * s) / 2, oy = (ch - vh * s) / 2;
  return { s, ox, oy, cw, ch };
}

function corridorPoly(w, h) {
  const c = CORRIDOR, mx = w / 2;
  return [
    [mx - c.topHalf * w, c.topY * h], [mx + c.topHalf * w, c.topY * h],
    [mx + c.bottomHalf * w, c.bottomY * h], [mx - c.bottomHalf * w, c.bottomY * h],
  ];
}
function inPoly([x, y], poly) {
  let inside = false;
  for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
    const [xi, yi] = poly[i], [xj, yj] = poly[j];
    if ((yi > y) !== (yj > y) && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}
// 物品的貼地邊（框底）上取 5 點，任一點落在行進範圍內就算「在前方」
function touchesCorridor([x, y, w, h], poly) {
  for (let k = 0; k <= 4; k++) if (inPoly([x + (w * k) / 4, y + h], poly)) return true;
  return false;
}

function draw(items, m) {
  const dpr = window.devicePixelRatio || 1;
  canvas.width = m.cw * dpr; canvas.height = m.ch * dpr;
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, m.cw, m.ch);

  const poly = corridorPoly(m.cw, m.ch);
  ctx.setLineDash([10, 8]); ctx.lineWidth = 3; ctx.strokeStyle = 'rgba(255,255,255,.8)';
  ctx.beginPath(); poly.forEach(([x, y], i) => (i ? ctx.lineTo(x, y) : ctx.moveTo(x, y))); ctx.closePath(); ctx.stroke();
  ctx.setLineDash([]);

  ctx.font = '600 16px system-ui, sans-serif';
  for (const it of items) {
    const [x, y, w, h] = it.screen;
    const color = it.inPath ? '#ff5a4f' : it.isObstacle ? '#ffc43d' : '#9ec5ff';
    ctx.strokeStyle = color; ctx.lineWidth = it.inPath ? 4 : 2; ctx.strokeRect(x, y, w, h);
    const tag = `${it.label} ${Math.round(it.score * 100)}%`;
    const tw = ctx.measureText(tag).width + 12;
    ctx.fillStyle = color; ctx.fillRect(x, Math.max(0, y - 24), tw, 24);
    ctx.fillStyle = '#111'; ctx.fillText(tag, x + 6, Math.max(17, y - 7));
  }
}

function summarize(items) {
  const block = items.filter((i) => i.inPath && i.isObstacle);
  const occl = items.filter((i) => i.inPath && !i.isObstacle);
  const near = items.filter((i) => !i.inPath && i.isObstacle);
  const names = (a) => [...new Set(a.map((i) => i.label))].join('、');
  if (block.length) return { kind: 'block', key: 'block:' + names(block), text: `前方行進範圍有障礙物：${names(block)}` };
  if (occl.length) return { kind: 'near', key: 'occl:' + names(occl), text: `前方有${names(occl)}擋住視線，路況無法確認` };
  if (near.length) return { kind: 'near', key: 'near:' + names(near), text: `旁邊有${names(near)}，不在行進範圍內` };
  return { kind: 'clear', key: 'clear', text: '未偵測到已知障礙物（不代表可以通過）' };
}

// 狀態穩定改變時呼叫。下一步：語音播報、詢問是否回報，都從這裡接。
function onStableChange(s, items) {
  setStatus(s.kind, s.text);
  if (s.kind === 'block' && navigator.vibrate) navigator.vibrate([120, 80, 120]);
  window.dispatchEvent(new CustomEvent('wuai:scan', { detail: { ...s, items } }));
}

async function loop() {
  if (!running) return;
  if (video.readyState >= 2 && video.videoWidth) {
    try {
      const raw = await detect(video);
      const m = mapper();
      const poly = corridorPoly(m.cw, m.ch);
      const items = raw.map((p) => {
        const [x, y, w, h] = p.bbox;
        const screen = [x * m.s + m.ox, y * m.s + m.oy, w * m.s, h * m.s];
        return { ...p, screen, inPath: touchesCorridor(screen, poly) };
      });
      if (!running) return;
      draw(items, m);
      listEl.replaceChildren(...items.map((i) => {
        const li = document.createElement('li');
        li.textContent = i.label + (i.inPath ? '・前方' : '');
        if (i.inPath && i.isObstacle) li.className = 'in';
        return li;
      }));
      const s = summarize(items);
      history.push(s); if (history.length > HISTORY) history.shift();
      const same = history.filter((h) => h.key === s.key).length;
      if (same >= NEED && shown !== s.key) { shown = s.key; onStableChange(s, items); }
    } catch (e) {
      console.error(e);
    }
  }
  setTimeout(loop, 120); // 約每秒 5–8 次，省電又不燙手
}

async function start() {
  if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) {
    setStatus('error', '開鏡頭需要 HTTPS 連線。請用 https:// 網址開啟。');
    return;
  }
  btn.disabled = true;
  setStatus('idle', '正在開啟鏡頭…');
  try {
    stream = await navigator.mediaDevices.getUserMedia({
      audio: false,
      video: { facingMode: { ideal: 'environment' }, width: { ideal: 1280 }, height: { ideal: 720 } },
    });
  } catch (e) {
    btn.disabled = false;
    setStatus('error', e.name === 'NotAllowedError' ? '沒有鏡頭權限。請到瀏覽器設定允許使用相機。' : '無法開啟鏡頭：' + e.message);
    return;
  }
  video.srcObject = stream;
  await video.play().catch(() => {});
  setStatus('idle', '正在載入辨識模型（第一次需要網路，約 5–20 秒）…');
  try { await load(); } catch (e) {
    stopAll(); setStatus('error', '辨識模型載入失敗，請確認網路後再試。'); return;
  }
  try { wakeLock = await navigator.wakeLock?.request('screen'); } catch {}
  running = true; history = []; shown = null;
  btn.disabled = false; btn.textContent = '停止掃描'; btn.classList.add('stop');
  setStatus('clear', '掃描中…');
  loop();
}

function stopAll() {
  running = false;
  stream?.getTracks().forEach((t) => t.stop()); stream = null;
  video.srcObject = null;
  wakeLock?.release?.().catch(() => {}); wakeLock = null;
  ctx.clearRect(0, 0, canvas.width, canvas.height);
  listEl.replaceChildren();
  btn.disabled = false; btn.textContent = '開啟鏡頭掃描'; btn.classList.remove('stop');
}

btn.addEventListener('click', () => {
  if (running || stream) { stopAll(); setStatus('idle', '已停止。按下方按鈕重新開始'); }
  else start();
});
document.addEventListener('visibilitychange', async () => {
  if (document.visibilityState === 'visible' && running && !wakeLock) {
    try { wakeLock = await navigator.wakeLock?.request('screen'); } catch {}
  }
});
