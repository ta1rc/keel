import { useCallback, useState } from 'react'
import { call, Keys, Overview } from './api'
import { usePoll } from './main'
import { Head, label } from './ui'

type Switches = { fraudDown: boolean; relayDown: boolean; partner: 'HEALTHY' | 'FLAKY' | 'DOWN' }

const SCENARIOS = [
  { path: 'duplicates', title: 'Retry storm', text: 'A phone with a bad signal sends the same rent payment 20 times at once.' },
  { path: 'double-spend', title: 'Double spend', text: '40 payments race for money that covers only 10.' },
  { path: 'mule-ring', title: 'Mule ring', text: 'Several victims send their savings to brand-new accounts. One note tries to trick the AI investigator.' },
  { path: 'external', title: 'Pay another bank', text: '8 transfers leave the bank. Break the partner bank first and watch what happens.' },
  { path: 'tamper', title: 'Rewrite history', text: 'Change every ledger amount, straight in the database.' },
]
const WORDS: Record<string, string> = {
  requests: 'Requests sent', distinctPayments: 'Payments made', recipientBalance: 'Recipient received (paise)', attempts: 'Attempts',
  moneyCovers: 'Money covers', accepted: 'Accepted', refused: 'Refused', finalBalance: 'Left over (paise)', payments: 'Payments sent',
  held: 'Held', sent: 'Transfers sent', database: 'Database replied', note: 'Next',
}

export function BreakIt({ keys, overview }: { keys: Keys; overview?: Overview }) {
  const [results, setResults] = useState<Record<string, Record<string, unknown>>>({})
  const [busy, setBusy] = useState('')
  const load = useCallback(() => call<Switches>(keys.admin, '/demo/switches'), [keys])
  const [s, error, refresh] = usePoll(load, 1500)
  if (!s) return <p className="empty">{error ? 'The lab is off. Start Keel with KEEL_DEMO=true.' : 'Loading'}</p>
  const set = async (change: Partial<Switches>) => { await call(keys.admin, '/demo/switches', { ...s, ...change }); refresh() }
  const run = async (path: string) => {
    setBusy(path)
    try { const out = await call<Record<string, unknown>>(keys.admin, '/demo/' + path, {}); setResults(r => ({ ...r, [path]: out })) }
    catch (e) { setResults(r => ({ ...r, [path]: { note: (e as Error).message } })) }
    setBusy('')
  }
  const toggle = (on: boolean, change: Partial<Switches>, title: string, effect: string) => (
    <label className="row"><span><b>{title}</b><small>{effect}</small></span>
      <input type="checkbox" role="switch" checked={on} onChange={() => set(change)} /></label>
  )
  return (
    <>
      <Head title="Stress lab" text="Break parts of the bank, then attack it. The check at the top of the page keeps running." />
      <section className="panel">
        <div className="title"><h2>Outages</h2><p className="counts">{overview?.states.map(x => <span key={x.state} className={'status ' + x.state}>{label(x.state)} {x.n}</span>)}</p></div>
        {toggle(s.fraudDown, { fraudDown: !s.fraudDown }, 'Take down fraud scoring', 'Simple rules take over')}
        {toggle(s.relayDown, { relayDown: !s.relayDown }, 'Take down the event stream', `${overview?.queues.queued_events ?? 0} events waiting to be delivered`)}
        <div className="row"><span><b>Partner bank</b><small>The other end of outgoing transfers</small></span>
          <div className="segments" role="group" aria-label="Partner bank">
            {([['HEALTHY', 'Healthy'], ['FLAKY', 'Loses replies'], ['DOWN', 'Down']] as const).map(([v, t]) =>
              <button key={v} aria-pressed={s.partner === v} onClick={() => set({ partner: v })}>{t}</button>)}
          </div></div>
      </section>
      <section className="panel">
        <div className="title"><h2>Attacks</h2></div>
        {SCENARIOS.map(a => (
          <div className="scenario" key={a.path}>
            <div className="row"><span><b>{a.title}</b><small>{a.text}</small></span>
              <button disabled={busy !== ''} onClick={() => run(a.path)}>{busy === a.path ? 'Running' : 'Run'}</button></div>
            {results[a.path] && <dl className="result" role="status">{Object.entries(results[a.path]).filter(([k]) => k !== 'refused' || a.path !== 'tamper').map(([k, v]) =>
              <div key={k}><dt>{WORDS[k] ?? k}</dt><dd>{String(v)}</dd></div>)}</dl>}
          </div>
        ))}
      </section>
    </>
  )
}
