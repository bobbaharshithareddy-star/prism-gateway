import React, { useState } from 'react';
import { api } from '../api.js';
import { Badge, Card, ErrorNote, SEED_KEYS, shortKey, time, usd, usePoll } from '../components.jsx';

export default function Requests() {
  const [key, setKey] = useState('');
  const [selected, setSelected] = useState(null);
  const logs = usePoll(() => api.logs(key, 100), 2000, [key]);

  return (
    <>
      <h1>Recent requests</h1>
      <ErrorNote error={logs.error} />
      <Card
        title="Request log (newest first, auto-refresh)"
        actions={
          <select value={key} onChange={(e) => setKey(e.target.value)}>
            <option value="">All keys</option>
            {SEED_KEYS.map((k) => <option key={k.key} value={k.key}>{k.team}</option>)}
          </select>
        }
      >
        <table className="clickable">
          <thead>
            <tr>
              <th>Time</th><th>Team</th><th>Model</th><th>Served by</th><th>Status</th><th>Cache</th>
              <th>Fallback</th><th className="num">Tokens</th><th className="num">Cost</th><th className="num">Latency</th><th>Route</th>
            </tr>
          </thead>
          <tbody>
            {(logs.data || []).map((l) => (
              <tr key={l.request_id} onClick={() => setSelected(l)} className={selected?.request_id === l.request_id ? 'sel' : ''}>
                <td className="mono tiny">{time(l.created_at)}</td>
                <td>{l.team || <span className="muted mono">{shortKey(l.virtual_key)}</span>}</td>
                <td className="mono">{l.requested_model}{l.stream && <span className="muted"> ⇢</span>}</td>
                <td className="mono">{l.resolved_provider ? `${l.resolved_provider}/${l.resolved_model}` : '—'}</td>
                <td><Badge>{l.status}</Badge></td>
                <td>{l.cache === 'hit' ? <Badge tone="info">hit</Badge> : <span className="muted">{l.cache}</span>}</td>
                <td>{l.fallback ? <Badge tone="warn">fallback</Badge> : <span className="muted">—</span>}</td>
                <td className="num">{l.prompt_tokens + l.completion_tokens}</td>
                <td className="num mono">{usd(l.cost_usd)}</td>
                <td className="num">{l.latency_ms} ms</td>
                <td className="tiny">{l.route_reason ? l.route_reason.split(' ')[0] : ''}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </Card>
      {selected && (
        <Card title={`Request ${selected.request_id}`} actions={<button onClick={() => setSelected(null)}>Close</button>}>
          <pre className="json">{JSON.stringify(selected, null, 2)}</pre>
        </Card>
      )}
    </>
  );
}
