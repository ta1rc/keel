import { useCallback, useState } from 'react'
import { call, Keys, Payment, rupees } from './api'
import { usePoll } from './main'
import { Head, Money } from './ui'

type Queue = {
  total: number; items: Payment[]; accounts: { id: number; name: string }[]
  recommendations: { payment_id: string; verdict: string; rationale: string; author: string }[]
}

export function Review({ keys }: { keys: Keys }) {
  const [page, setPage] = useState(0)
  const [chosen, setChosen] = useState<string>()
  const [message, setMessage] = useState('')
  const load = useCallback(() => call<Queue>(keys.analyst, `/review/queue?page=${page}`), [keys, page])
  const [queue, error, refresh] = usePoll(load, 2500)
  if (!queue) return <p className="empty">{error || 'Loading'}</p>
  const name = (id: number) => queue.accounts.find(a => a.id === id)?.name ?? `Account ${id}`
  const p = queue.items.find(i => i.id === chosen) ?? queue.items[0]
  const advice = p && queue.recommendations.find(r => r.payment_id === p.id)
  const strongest = Math.max(1, ...(p?.reasons.map(r => r.weight) ?? []))
  const decide = async (approve: boolean) => {
    try { await call(keys.analyst, `/payments/${p.id}/decision`, { approve }); setMessage(approve ? 'Payment released.' : 'Payment rejected. The money is available again.') }
    catch (e) { setMessage((e as Error).message) }
    refresh()
  }
  return (
    <>
      <Head title="Review" text={`${queue.total} held ${queue.total === 1 ? 'payment' : 'payments'} waiting for a person to decide.`} />
      <p className="note" role="status">{message}</p>
      {!p ? <section className="panel empty">Nothing is waiting. Run the mule ring in the Stress lab to see a hold.</section> : (
        <div className="review">
          <section className="panel queue">
            {queue.items.map(i => (
              <button key={i.id} aria-current={i.id === p.id} onClick={() => setChosen(i.id)}>
                <span>{name(i.fromAccount)}<small>to {name(i.toAccount)}</small></span>
                <span className="num">{rupees(i.amount)}<small>{Math.round((i.riskScore ?? 0) * 100)}% risk</small></span>
              </button>))}
            {queue.total > 20 && <div className="pager">
              <button className="quiet" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
              <button className="quiet" disabled={(page + 1) * 20 >= queue.total} onClick={() => setPage(page + 1)}>Next</button></div>}
          </section>
          <section className="panel detail">
            <p className="soft">{name(p.fromAccount)} to {name(p.toAccount)}</p>
            <p className="big"><Money paise={p.amount} /></p>
            <dl className="facts">
              <div><dt>Sent</dt><dd>{new Date(p.createdAt).toLocaleString('en-IN')}</dd></div>
              <div><dt>Risk score</dt><dd>{Math.round((p.riskScore ?? 0) * 100)}%</dd></div>
              <div><dt>Model</dt><dd>{p.model}</dd></div>
              {p.description && <div><dt>Sender wrote</dt><dd>{p.description}</dd></div>}
            </dl>
            <h2>Why it was held</h2>
            <ul className="reasons">{p.reasons.map(r => (
              <li key={r.feature}><span>{r.why}</span><i style={{ width: `${(r.weight / strongest) * 100}%` }} /></li>))}
            </ul>
            {advice && <p className="advice"><b>{advice.author} suggests: {advice.verdict}.</b> {advice.rationale}</p>}
            <div className="actions">
              <button className="primary" onClick={() => decide(true)}>Release payment</button>
              <button className="danger" onClick={() => decide(false)}>Reject payment</button>
            </div>
          </section>
        </div>
      )}
    </>
  )
}
