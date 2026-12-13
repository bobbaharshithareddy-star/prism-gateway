// Thin client for the Prism admin API and data plane.
const BASE = import.meta.env.VITE_API_BASE || '';
const TOKEN_KEY = 'prism.adminToken';

export function getAdminToken() {
  try {
    return localStorage.getItem(TOKEN_KEY) || 'prism-admin-demo';
  } catch {
    return 'prism-admin-demo';
  }
}

export function setAdminToken(t) {
  try {
    localStorage.setItem(TOKEN_KEY, t);
  } catch {
    /* storage unavailable: token lives for this page only */
  }
}

async function admin(path, options = {}) {
  const res = await fetch(BASE + path, {
    ...options,
    headers: { 'X-Admin-Token': getAdminToken(), 'Content-Type': 'application/json', ...(options.headers || {}) },
  });
  const text = await res.text();
  const body = text ? JSON.parse(text) : null;
  if (!res.ok) throw new Error(body?.error?.message || `HTTP ${res.status}`);
  return body;
}

export const api = {
  keys: () => admin('/admin/keys'),
  usage: (from, to) => admin(`/admin/usage?${new URLSearchParams({ ...(from && { from }), ...(to && { to }) })}`),
  logs: (key, limit = 50) => admin(`/admin/logs?${new URLSearchParams({ ...(key && { key }), limit })}`),
  cacheStats: () => admin('/admin/cache/stats'),
  cacheEntries: (key) => admin(`/admin/cache/entries${key ? `?key=${encodeURIComponent(key)}` : ''}`),
  clearCache: (key) => admin(`/admin/cache${key ? `?key=${encodeURIComponent(key)}` : ''}`, { method: 'DELETE' }),
  providers: () => admin('/admin/providers/health'),
  fault: (name) => admin(`/admin/providers/${name}/fault`),
  setFault: (name, cfg) => admin(`/admin/providers/${name}/fault`, { method: 'POST', body: JSON.stringify(cfg) }),
  routingEval: (file) => admin(`/admin/routing/eval${file ? `?file=${file}` : ''}`),
  classify: (prompt) => admin('/admin/routing/classify', { method: 'POST', body: JSON.stringify({ prompt }) }),
};

/**
 * Calls the data plane like any OpenAI client would. For streams, onDelta receives each
 * token as it arrives. Returns status, x-prism-* headers, body and timing.
 */
export async function chat({ key, model, prompt, stream, onDelta }) {
  const started = performance.now();
  const res = await fetch(BASE + '/v1/chat/completions', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${key}` },
    body: JSON.stringify({ model, stream, messages: [{ role: 'user', content: prompt }] }),
  });
  const headers = {};
  res.headers.forEach((v, k) => {
    if (k.startsWith('x-prism') || k === 'retry-after' || k === 'content-type') headers[k] = v;
  });
  if (!stream || !res.ok || !res.headers.get('content-type')?.includes('text/event-stream')) {
    const body = await res.json();
    return { status: res.status, headers, body, ms: Math.round(performance.now() - started) };
  }
  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let chunks = 0;
  let firstTokenMs = null;
  let usage = null;
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    const lines = buffer.split('\n');
    buffer = lines.pop();
    for (const line of lines) {
      if (!line.startsWith('data:')) continue;
      const data = line.slice(5).trim();
      if (data === '[DONE]') continue;
      const json = JSON.parse(data);
      if (json.error) onDelta?.(`\n[stream error: ${json.error.message}]`);
      if (json.usage) usage = json.usage;
      const delta = json.choices?.[0]?.delta?.content;
      if (delta) {
        chunks += 1;
        if (firstTokenMs === null) firstTokenMs = Math.round(performance.now() - started);
        onDelta?.(delta);
      }
    }
  }
  return { status: res.status, headers, body: { usage }, chunks, firstTokenMs, ms: Math.round(performance.now() - started) };
}
