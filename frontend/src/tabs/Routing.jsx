import React, { useState } from 'react';
import { api } from '../api.js';
import { Badge, Card, ErrorNote } from '../components.jsx';

export default function Routing() {
  const [file, setFile] = useState('routing_eval.jsonl');
  const [report, setReport] = useState(null);
  const [error, setError] = useState(null);
  const [prompt, setPrompt] = useState('Why can adding a cache increase p99 latency in a distributed system?');
  const [decision, setDecision] = useState(null);

  async function run() {
    try {
      setError(null);
      setReport(await api.routingEval(file));
    } catch (e) {
      setError(e.message);
    }
  }

  async function classify() {
    try {
      setDecision(await api.classify(prompt));
    } catch (e) {
      setError(e.message);
    }
  }

  return (
    <>
      <h1>Smart routing <span className="muted">· the <code>auto</code> alias</span></h1>
      <ErrorNote error={error} />
      <Card title="Try the classifier">
        <textarea rows={3} value={prompt} onChange={(e) => setPrompt(e.target.value)} />
        <div className="form-row">
          <button className="primary" onClick={classify}>Classify</button>
          {decision && (
            <span>
              → <Badge tone={decision.tier === 'smart' ? 'info' : 'good'}>{decision.tier}</Badge>{' '}
              <span className="mono tiny">{decision.reason}</span>
            </span>
          )}
        </div>
      </Card>
      <Card
        title="Routing eval"
        actions={
          <>
            <select value={file} onChange={(e) => setFile(e.target.value)}>
              <option value="routing_eval.jsonl">routing_eval.jsonl (provided, 20)</option>
              <option value="routing_eval_holdout.jsonl">routing_eval_holdout.jsonl (ours, 12)</option>
            </select>
            <button className="primary" onClick={run}>Run eval</button>
          </>
        }
      >
        {report && (
          <>
            <div className="stats">
              <div className="stat good"><div className="stat-label">Accuracy</div><div className="stat-value">{(report.accuracy * 100).toFixed(1)}%</div><div className="stat-sub">{report.correct}/{report.total}</div></div>
              <div className="stat"><div className="stat-label">Length-only baseline</div><div className="stat-value">{(report.length_baseline_accuracy * 100).toFixed(1)}%</div></div>
            </div>
            <table>
              <thead><tr><th>Case</th><th>Expected</th><th>Actual</th><th></th><th>Reason</th><th>Label note</th></tr></thead>
              <tbody>
                {report.cases.map((c) => (
                  <tr key={c.id} className={c.correct ? '' : 'miss'}>
                    <td className="mono">{c.id}</td>
                    <td>{c.expected}</td>
                    <td><Badge tone={c.actual === 'smart' ? 'info' : 'good'}>{c.actual}</Badge></td>
                    <td>{c.correct ? '✓' : '✗'}</td>
                    <td className="tiny mono">{c.reason}</td>
                    <td className="tiny muted">{c.note}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </>
        )}
        {!report && <p className="muted">Runs every labeled prompt through the classifier only (no upstream call). Labels are used for scoring, never for routing.</p>}
      </Card>
    </>
  );
}
