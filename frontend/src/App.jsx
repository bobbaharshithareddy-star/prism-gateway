import React, { useState } from 'react';
import Overview from './tabs/Overview.jsx';
import Requests from './tabs/Requests.jsx';
import Playground from './tabs/Playground.jsx';
import Routing from './tabs/Routing.jsx';
import Providers from './tabs/Providers.jsx';
import { getAdminToken, setAdminToken } from './api.js';

const TABS = [
  ['overview', 'Overview', Overview],
  ['requests', 'Requests', Requests],
  ['playground', 'Playground', Playground],
  ['routing', 'Smart routing', Routing],
  ['providers', 'Providers & failover', Providers],
];

export default function App() {
  const [tab, setTab] = useState('overview');
  const [token, setToken] = useState(getAdminToken());
  const Active = TABS.find(([id]) => id === tab)[2];
  return (
    <div className="shell">
      <aside className="sidebar">
        <div className="brand">
          <svg viewBox="0 0 32 32" width="26" height="26" aria-hidden="true">
            <path d="M16 3 29 27H3Z" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinejoin="round" />
            <path d="M16 12v15" stroke="var(--accent-2)" strokeWidth="2" />
          </svg>
          <div>
            <div className="brand-name">Prism</div>
            <div className="brand-sub">LLM gateway · ops</div>
          </div>
        </div>
        <nav>
          {TABS.map(([id, label]) => (
            <button key={id} className={tab === id ? 'nav active' : 'nav'} onClick={() => setTab(id)}>
              {label}
            </button>
          ))}
        </nav>
        <label className="token">
          Admin token
          <input
            value={token}
            onChange={(e) => {
              setToken(e.target.value);
              setAdminToken(e.target.value);
            }}
          />
        </label>
      </aside>
      <main className="content">
        <Active />
      </main>
    </div>
  );
}
