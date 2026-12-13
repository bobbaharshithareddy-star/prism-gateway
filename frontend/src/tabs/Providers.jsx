import React, { useState } from 'react';
import { api, chat } from '../api.js';
import { Badge, Card, ErrorNote, SEED_KEYS, usePoll } from '../components.jsx';

const FAULTS = [
  ['Healthy', { mode: 'ok', fail_rate: 0, latency_ms: 0 }],
  ['Down (503)', { mode: 'down' }],
  ['Slow 3s', { mode: 'ok', latency_ms: 3000 }],
  ['Flaky 30%', { mode: 'ok', latency_ms: 0, fail_rate: 0.3 }],
  ['Rate limited (429)', { mode: 'rate_limited' }],
];

function ProviderCard({ p, onChange }) {
  const cfg = usePoll(() => api.fault(p.name), 3000, [p.name]);
  const [msg, setMsg] = useState(null);
  async function apply(c) {
    try {
      await api.setFault(p.name, c);
      setMsg(null);
      cfg.reload();
      onChange();
    } catch (e) {
      setMsg(e.message);
    }
  }
  return (
    <Card title={p.name} actions={<Badge tone={p.healthy ? 'good' : 'bad'}>{p.healthy ? 'healthy' : 'degraded'}</Badge>}>
      <div className="tiny muted mono">{p.base_url} · {p.models.join(', ')}</div>
      <div className="stats compact">
        <div className="stat"><div className="stat-label">Error rate ({p.window_seconds}s)</div><div className="stat-value">{(p.error_rate * 100).toFixed(0)}%</div><div className="stat-sub">{p.errors}/{p.samples}</div></div>
        <div className="stat"><div className="stat-label">Avg / p95</div><div className="stat-value">{p.avg_latency_ms}<span className="unit">ms</span></div><div className="stat-sub">p95 {p.p95_latency_ms} ms</div></div>
      </div>
      <div className="tiny">Injected config: <span className="mono">{cfg.data ? JSON.stringify(cfg.data) : cfg.error || '…'}</span></div>
      <div className="presets">
        {FAULTS.map(([label, c]) => <button key={label} className="chip" onClick={() => apply(c)}>{label}</button>)}
      </div>
      <ErrorNote error={msg} />
    </Card>
  );
}

export default function Providers() {
  const providers = usePoll(() => api.providers(), 2000);
  const [probes, setProbes] = useState([]);

  async function probe(stream) {
    const started = performance.now();
    const r = await chat({ key: SEED_KEYS[1].key, model: 'fast', prompt: `failover probe ${Date.now()}`, stream });
    setProbes((p) => [{ ...r, stream, at: new Date().toLocaleTimeString(), ms: Math.round(performance.now() - started) }, ...p].slice(0, 12));
    providers.reload();
  }

  return (
    <>
      <h1>Providers & failover drill</h1>
      <ErrorNote error={providers.error} />
      <p className="muted">
        Buttons call <code>POST /admin/providers/&lt;name&gt;/fault</code>, which forwards to the mock provider's
        failure injection. Then send probes through the <code>fast</code> alias (alpha-small → beta-small).
      </p>
      <div className="grid-2">
        {(providers.data || []).map((p) => <ProviderCard key={p.name} p={p} onChange={providers.reload} />)}
      </div>
      <Card
        title="Probe requests (research key, fast)"
        actions={<><button className="primary" onClick={() => probe(false)}>Send probe</button><button onClick={() => probe(true)}>Send streaming probe</button></>}
      >
        <table>
          <thead><tr><th>Time</th><th>HTTP</th><th>Served by</th><th>Fallback</th><th>Retries</th><th className="num">Latency</th></tr></thead>
          <tbody>
            {probes.map((r, i) => (
              <tr key={i}>
                <td className="mono tiny">{r.at}{r.stream && ' ⇢'}</td>
                <td><Badge tone={r.status === 200 ? 'good' : 'bad'}>{r.status}</Badge></td>
                <td className="mono">{r.headers['x-prism-provider']}</td>
                <td>{r.headers['x-prism-fallback'] === 'true' ? <Badge tone="warn">true</Badge> : 'false'}</td>
                <td>{r.headers['x-prism-retries']}</td>
                <td className="num">{r.ms} ms</td>
              </tr>
            ))}
          </tbody>
        </table>
      </Card>
    </>
  );
}
