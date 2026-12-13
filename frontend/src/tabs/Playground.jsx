import React, { useState } from 'react';
import { chat } from '../api.js';
import { Badge, Card, SEED_KEYS } from '../components.jsx';

const PRESETS = [
  ['Basic', 'fast', 'What is a message queue and when should I use one?'],
  ['Cache A1', 'fast', 'How do I reset my password on the dashboard?'],
  ['Cache A2 (paraphrase)', 'fast', 'What are the steps to reset my dashboard password?'],
  ['Cache A3 (near-miss)', 'fast', 'How do I reset my two-factor authentication on the dashboard?'],
  ['Cache B1', 'fast', 'What is the refund policy for annual plans?'],
  ['Cache B2 (paraphrase)', 'fast', 'If I bought an annual plan, can I get my money back?'],
  ['route_011 proof', 'auto', 'Prove that the square root of 2 is irrational.'],
  ['route_006 roster', 'auto', 'Here is our on-call roster for the next two weeks: Monday - Priya, Tuesday - Chen, Wednesday - Amara, Thursday - Diego, Friday - Fatima, Saturday - Lukas, Sunday - Mei, next Monday - Tom, next Tuesday - Sara, next Wednesday - Ravi, next Thursday - Ana, next Friday - Kofi, next Saturday - Elif, next Sunday - Jonas. Who is on call this Thursday?'],
  ['Not allowed (smart)', 'smart', 'Write a haiku about caching.'],
];

const MODELS = ['fast', 'smart', 'auto', 'alpha-small', 'alpha-large', 'beta-small', 'beta-large', 'no-such-model-xyz'];

export default function Playground() {
  const [key, setKey] = useState(SEED_KEYS[0].key);
  const [model, setModel] = useState('fast');
  const [prompt, setPrompt] = useState(PRESETS[0][2]);
  const [stream, setStream] = useState(false);
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState(null);
  const [text, setText] = useState('');
  const [burst, setBurst] = useState(null);
  const [burstN, setBurstN] = useState(15);

  async function send() {
    setBusy(true);
    setText('');
    setResult(null);
    try {
      const r = await chat({ key, model, prompt, stream, onDelta: (d) => setText((t) => t + d) });
      setResult(r);
      if (!stream && r.body?.choices) setText(r.body.choices[0].message.content);
    } catch (e) {
      setResult({ status: 'network error', headers: {}, body: { error: { message: e.message } } });
    } finally {
      setBusy(false);
    }
  }

  async function fireBurst() {
    setBusy(true);
    setBurst(null);
    const started = performance.now();
    const results = await Promise.all(
      Array.from({ length: burstN }, (_, i) =>
        chat({ key, model, prompt: `(burst ${Date.now()}-${i}) ${prompt}`, stream: false }).catch(() => ({ status: 'error' })),
      ),
    );
    const tally = {};
    results.forEach((r) => { tally[r.status] = (tally[r.status] || 0) + 1; });
    setBurst({ tally, ms: Math.round(performance.now() - started), sample: results.find((r) => r.status === 429)?.body });
    setBusy(false);
  }

  const h = result?.headers || {};
  return (
    <>
      <h1>Playground</h1>
      <Card title="Request">
        <div className="presets">
          {PRESETS.map(([label, m, p]) => (
            <button key={label} className="chip" onClick={() => { setModel(m); setPrompt(p); if (m === 'auto') setKey(SEED_KEYS[1].key); }}>
              {label}
            </button>
          ))}
        </div>
        <div className="form-row">
          <label>Virtual key
            <select value={key} onChange={(e) => setKey(e.target.value)}>
              {SEED_KEYS.map((k) => <option key={k.key} value={k.key}>{k.team} — {k.key}</option>)}
              <option value="definitely-not-a-real-key">invalid key</option>
            </select>
          </label>
          <label>Model / alias
            <select value={model} onChange={(e) => setModel(e.target.value)}>
              {MODELS.map((m) => <option key={m}>{m}</option>)}
            </select>
          </label>
          <label className="check"><input type="checkbox" checked={stream} onChange={(e) => setStream(e.target.checked)} /> stream</label>
        </div>
        <textarea rows={4} value={prompt} onChange={(e) => setPrompt(e.target.value)} />
        <div className="form-row">
          <button className="primary" disabled={busy} onClick={send}>{busy ? 'Sending…' : 'Send'}</button>
          <span className="spacer" />
          <label className="inline">Burst
            <input type="number" min="1" max="100" value={burstN} onChange={(e) => setBurstN(Number(e.target.value))} />
          </label>
          <button disabled={busy} onClick={fireBurst}>Fire concurrent burst</button>
        </div>
      </Card>

      {burst && (
        <Card title={`Burst result (${burst.ms} ms)`}>
          <div className="stats">
            {Object.entries(burst.tally).map(([s, n]) => (
              <div key={s} className="stat"><div className="stat-label">HTTP {s}</div><div className="stat-value">{n}</div></div>
            ))}
          </div>
          {burst.sample && <pre className="json">{JSON.stringify(burst.sample, null, 2)}</pre>}
        </Card>
      )}

      {result && (
        <div className="grid-2">
          <Card title={`Response · HTTP ${result.status} · ${result.ms} ms`}>
            <table className="kv">
              <tbody>
                <tr><th>x-prism-provider</th><td className="mono">{h['x-prism-provider'] || '—'}</td></tr>
                <tr><th>x-prism-cache</th><td>{h['x-prism-cache'] ? <Badge tone={h['x-prism-cache'] === 'hit' ? 'info' : ''}>{h['x-prism-cache']}</Badge> : '—'}</td></tr>
                <tr><th>x-prism-fallback</th><td>{h['x-prism-fallback'] === 'true' ? <Badge tone="warn">true</Badge> : h['x-prism-fallback'] || '—'}</td></tr>
                <tr><th>x-prism-cost-usd</th><td className="mono">{h['x-prism-cost-usd'] ?? (stream ? 'n/a (stream: see request log)' : '—')}</td></tr>
                {h['x-prism-route'] && <tr><th>x-prism-route</th><td><Badge tone="info">{h['x-prism-route']}</Badge></td></tr>}
                {h['x-prism-cache-similarity'] && <tr><th>similarity</th><td className="mono">{h['x-prism-cache-similarity']}</td></tr>}
                <tr><th>x-prism-retries</th><td className="mono">{h['x-prism-retries'] || '0'}</td></tr>
                {h['retry-after'] && <tr><th>retry-after</th><td className="mono">{h['retry-after']}s</td></tr>}
                {result.chunks != null && <tr><th>stream</th><td>{result.chunks} chunks · first token {result.firstTokenMs} ms</td></tr>}
              </tbody>
            </table>
          </Card>
          <Card title="Body">
            {text && <div className="answer">{text}{busy && <span className="cursor">▍</span>}</div>}
            <pre className="json">{JSON.stringify(result.body, null, 2)}</pre>
          </Card>
        </div>
      )}
      {!result && busy && stream && (
        <Card title="Streaming…"><div className="answer">{text}<span className="cursor">▍</span></div></Card>
      )}
    </>
  );
}
