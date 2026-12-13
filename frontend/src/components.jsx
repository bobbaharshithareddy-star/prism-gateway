import React, { useEffect, useRef, useState } from 'react';

export const SEED_KEYS = [
  { key: 'prism-sk-search-1a2b3c', team: 'search' },
  { key: 'prism-sk-research-4d5e6f', team: 'research' },
  { key: 'prism-sk-free-7g8h9i', team: 'free-tier' },
  { key: 'prism-sk-budget-demo-0j1k2l', team: 'budget-demo' },
];

export function usePoll(fn, ms, deps = []) {
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const fnRef = useRef(fn);
  fnRef.current = fn;
  const reload = async () => {
    try {
      setData(await fnRef.current());
      setError(null);
    } catch (e) {
      setError(e.message);
    }
  };
  useEffect(() => {
    reload();
    if (!ms) return undefined;
    const id = setInterval(reload, ms);
    return () => clearInterval(id);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps);
  return { data, error, reload };
}

export function Card({ title, actions, children, className = '' }) {
  return (
    <section className={`card ${className}`}>
      {(title || actions) && (
        <header className="card-head">
          <h2>{title}</h2>
          <div className="card-actions">{actions}</div>
        </header>
      )}
      {children}
    </section>
  );
}

export function Stat({ label, value, sub, tone }) {
  return (
    <div className={`stat ${tone || ''}`}>
      <div className="stat-label">{label}</div>
      <div className="stat-value">{value}</div>
      {sub && <div className="stat-sub">{sub}</div>}
    </div>
  );
}

const STATUS_TONE = {
  ok: 'good',
  cache_hit: 'info',
  rejected_rate_limit: 'warn',
  rejected_budget: 'warn',
  rejected_allowlist: 'warn',
  rejected_auth: 'bad',
  rejected_unknown_model: 'warn',
  rejected_invalid: 'warn',
  upstream_error: 'bad',
  stream_error: 'bad',
  internal_error: 'bad',
};

export function Badge({ children, tone }) {
  return <span className={`badge ${tone || STATUS_TONE[children] || ''}`}>{children}</span>;
}

export function ErrorNote({ error }) {
  if (!error) return null;
  return <div className="error-note">{error}</div>;
}

export const usd = (v) => {
  const n = Number(v || 0);
  if (n === 0) return '$0';
  if (n < 0.01) return `$${n.toFixed(7).replace(/0+$/, '')}`;
  return `$${n.toFixed(4)}`;
};

export const shortKey = (k) => (k && k.length > 18 ? `${k.slice(0, 14)}…${k.slice(-4)}` : k || '—');

export const time = (iso) => (iso ? new Date(iso).toLocaleTimeString() : '—');
