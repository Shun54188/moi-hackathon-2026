// 與 server.py 溝通。

async function request(method, url, body) {
  const res = await fetch(url, {
    method,
    headers: body ? { 'Content-Type': 'application/json' } : undefined,
    body: body ? JSON.stringify(body) : undefined,
  });
  let data = null;
  try { data = await res.json(); } catch { /* 非 JSON */ }
  if (!res.ok) throw new Error(data?.error || `伺服器回應 ${res.status}`);
  return data;
}

export const getConfig = () => request('GET', '/api/config');
export const listEvents = () => request('GET', '/api/events');
export const createEvent = (ev) => request('POST', '/api/events', ev);
export const setStatus = (id, status) => request('POST', `/api/events/${encodeURIComponent(id)}/status`, { status });

/** 不依賴 crypto.randomUUID（非 HTTPS 下不能用） */
export function newId() {
  const b = new Uint8Array(12);
  crypto.getRandomValues(b);
  return 'ev_' + [...b].map((x) => x.toString(16).padStart(2, '0')).join('');
}

/** 事件目前是否仍有效（未排除、未過期） */
export function eventState(ev, now = Date.now()) {
  if (ev.status === '已排除') return 'cleared';
  if (Date.parse(ev.expiresAt) <= now) return 'expired';
  return 'active';
}

export function timeAgo(iso, now = Date.now()) {
  const s = Math.max(0, Math.round((now - Date.parse(iso)) / 1000));
  if (s < 60) return `${s} 秒前`;
  if (s < 3600) return `${Math.round(s / 60)} 分鐘前`;
  if (s < 86400) return `${Math.round(s / 3600)} 小時前`;
  return `${Math.round(s / 86400)} 天前`;
}
