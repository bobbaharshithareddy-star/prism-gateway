import React from 'react';
import { api } from '../api.js';
import { Badge, Card, ErrorNote, Stat, shortKey, usd, usePoll } from '../components.jsx';

export default function Overview() {
  const usage = usePoll(() => api.usage(), 3000);
  const keys = usePoll(() => api.keys(), 3000);
  const cache = usePoll(() => api.cacheStats(), 3000);
  const providers = usePoll(() => api.providers(), 3000);

  const rows = usage.data || [];
  const total = rows.reduce(
    (a, r) => ({
      requests: a.requests + r.requests,
      cost: a.cost + Number(r.cost_usd),
      tokens: a.tokens + r.prompt_tokens + r.completion_tokens,
      rejected: a.rejected + r.rejected,
    }),
    { requests: 0, cost: 0, tokens: 0, rejected: 0 },
  );
  const overall = cache.data?.overall;
  const keyInfo = Object.fromEntries((keys.data || []).map((k) => [k.virtual_key, k]));
  const healthy = (providers.data || []).filter((p) => p.healthy).length;

  return (
    <>
      <h1>Overview <span className="muted">· this calendar month</span></h1>
      <ErrorNote error={usage.error || keys.error} />
      <div className="stats">
        <Stat label="Served requests" value={total.requests} sub={`${total.rejected} rejected`} />
        <Stat label="Spend" value={usd(total.cost)} sub={`${total.tokens.toLocaleString()} tokens`} />
        <Stat
          label="Cache hit rate"
          value={overall ? `${(overall.hit_rate * 100).toFixed(1)}%` : '—'}
          sub={overall ? `${overall.hits} hits · ${overall.misses} misses · ${overall.entries} entries` : ''}
          tone="info"
        />
        <Stat
          label="Providers healthy"
          value={providers.data ? `${healthy}/${providers.data.length}` : '—'}
          tone={providers.data && healthy < providers.data.length ? 'warn' : 'good'}
        />
      </div>

      <Card title="Usage by key">
        <table>
          <thead>
            <tr>
              <th>Team</th><th>Key</th><th className="num">Requests</th><th className="num">Prompt tok</th>
              <th className="num">Completion tok</th><th className="num">Cost</th><th>Budget</th>
              <th className="num">Cache hits</th><th className="num">Rejected</th><th>Allowlist</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((r) => {
              const k = keyInfo[r.key] || {};
              const spent = Number(k.spent_this_month_usd || 0);
              const budget = Number(k.monthly_budget_usd || 0);
              const pct = budget > 0 ? Math.min(100, (spent / budget) * 100) : 0;
              return (
                <tr key={r.key}>
                  <td><strong>{k.team || r.team}</strong></td>
                  <td className="mono">{shortKey(r.key)}</td>
                  <td className="num">{r.requests}</td>
                  <td className="num">{r.prompt_tokens}</td>
                  <td className="num">{r.completion_tokens}</td>
                  <td className="num mono">{usd(r.cost_usd)}</td>
                  <td>
                    <div className="meter" title={`${usd(spent)} of ${usd(budget)}`}>
                      <div className={`meter-fill ${k.budget_exhausted ? 'bad' : ''}`} style={{ width: `${pct}%` }} />
                    </div>
                    <div className="tiny">{usd(spent)} / {usd(budget)} {k.budget_exhausted && <Badge tone="bad">exhausted</Badge>}</div>
                  </td>
                  <td className="num">{r.cache_hits}</td>
                  <td className="num">{r.rejected}</td>
                  <td className="tiny">{(k.model_allowlist || []).join(', ')} · {k.requests_per_minute} rpm</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </Card>

      <div className="grid-2">
        <Card title="Semantic cache by key">
          <table>
            <thead><tr><th>Key</th><th className="num">Hits</th><th className="num">Misses</th><th className="num">Hit rate</th><th className="num">Entries</th></tr></thead>
            <tbody>
              {(cache.data?.per_key || []).map((c) => (
                <tr key={c.key}>
                  <td className="mono">{shortKey(c.key)}</td>
                  <td className="num">{c.hits}</td>
                  <td className="num">{c.misses}</td>
                  <td className="num">{(c.hit_rate * 100).toFixed(1)}%</td>
                  <td className="num">{c.entries}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="tiny muted">Matcher: {cache.data?.embedder}. Entries are scoped per key and alias.</p>
        </Card>
        <Card title="Providers">
          <table>
            <thead><tr><th>Provider</th><th>Status</th><th className="num">Error rate</th><th className="num">p95 ms</th><th>Last error</th></tr></thead>
            <tbody>
              {(providers.data || []).map((p) => (
                <tr key={p.name}>
                  <td><strong>{p.name}</strong></td>
                  <td><Badge tone={p.healthy ? 'good' : 'bad'}>{p.healthy ? 'healthy' : 'degraded'}</Badge></td>
                  <td className="num">{(p.error_rate * 100).toFixed(0)}% <span className="muted">({p.samples})</span></td>
                  <td className="num">{p.p95_latency_ms}</td>
                  <td className="tiny">{p.last_error || '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </Card>
      </div>
    </>
  );
}
