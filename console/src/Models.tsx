import { useCallback, useState } from 'react'
import { call, Keys } from './api'
import { usePoll } from './main'
import { Head } from './ui'

type State = {
  roles: { champion: string; challenger: string }
  shadow: Record<string, number>
  pending: { id: number; champion: string; requested_by: string }[]
}
const NAMES: Record<string, string> = { logistic: 'Logistic regression', boosted: 'Gradient boosting' }

export function Models({ keys, role }: { keys: Keys; role: string }) {
  const [message, setMessage] = useState('')
  const load = useCallback(() => call<State>(keys.analyst, '/models'), [keys])
  const [m, error, refresh] = usePoll(load, 3000)
  if (!m) return <p className="empty">{error || 'Loading'}</p>
  const act = async (key: string | undefined, path: string, body: unknown, done: string) => {
    try { await call(key, path, body, 'POST'); setMessage(done) } catch (e) { setMessage((e as Error).message) }
    refresh()
  }
  const rows: [string, string][] = [
    ['Payments scored by both', 'scored'], ['Both would hold', 'both_flag'], ['Only the live model held', 'only_champion'],
    ['Only the shadow model would hold', 'only_challenger'], ['Rejected by an analyst', 'confirmed_bad'], ['Rejected ones the shadow model also flagged', 'challenger_caught'],
  ]
  return (
    <>
      <Head title="Models" text="A new model scores real traffic without touching it until two people agree to switch." />
      <div className="pair">
        <section className="panel"><p className="soft">Deciding now</p><p className="model">{NAMES[m.roles.champion]}</p></section>
        <section className="panel"><p className="soft">Watching in shadow</p><p className="model">{NAMES[m.roles.challenger]}</p></section>
      </div>
      <section className="panel">
        <div className="title"><h2>How they compare on live payments</h2></div>
        <table><tbody>{rows.map(([text, k]) => <tr key={k}><td>{text}</td><td className="num">{m.shadow[k]}</td></tr>)}</tbody></table>
      </section>
      <section className="panel">
        <div className="title"><h2>Switch the deciding model</h2></div>
        <p className="soft">An analyst asks and a different person, an administrator, approves.</p>
        {m.pending.length === 0
          ? <button className="primary" onClick={() => act(role === 'admin' ? keys.admin : keys.analyst, '/models/promotions', { champion: m.roles.challenger }, 'Requested. It now needs approval.')}>Request the switch</button>
          : <ul className="pending">{m.pending.map(p => <li key={p.id}><span>Make {NAMES[p.champion]} the deciding model, asked by {p.requested_by}</span>
              {role === 'admin'
                ? <button className="primary" onClick={() => act(keys.admin, `/models/promotions/${p.id}/approve`, {}, 'Approved. The new model is deciding.')}>Approve</button>
                : <span className="soft">Sign in as Ravi to approve</span>}</li>)}</ul>}
        <p className="note" role="status">{message}</p>
      </section>
    </>
  )
}
