import { useCallback, useEffect } from 'react'
import { call, Keys, Payment, rupees } from './api'
import { usePoll } from './main'
import { label, Money, Status } from './ui'

export type Journey = {
  payment: Payment; names: { sender: string; recipient: string }
  events: { state: string; actor: string; at: string; sealed: boolean }[]
  entries: { name: string; amount: number }[]
  messages: { queued: number; delivered: number }
}

export function Drawer({ keys, id, onClose }: { keys: Keys; id: string; onClose: () => void }) {
  const load = useCallback(() => call<Journey>(keys.analyst, `/review/journey/${id}`), [keys, id])
  const [j, error] = usePoll(load, 2000)
  useEffect(() => {
    const close = (e: KeyboardEvent) => e.key === 'Escape' && onClose()
    addEventListener('keydown', close)
    return () => removeEventListener('keydown', close)
  }, [onClose])
  return (
    <div className="scrim" onClick={onClose}>
      <aside className="drawer" onClick={e => e.stopPropagation()} role="dialog" aria-label="Payment details" aria-modal="true">
        <button className="quiet close" onClick={onClose} autoFocus>Close</button>
        {!j || j.payment.id !== id ? <p className="empty">{error || 'Loading'}</p> : <>
          <p className="soft">{j.names.sender} to {j.payment.beneficiary ?? j.names.recipient}</p>
          <p className="big"><Money paise={j.payment.amount} /></p>
          <Status state={j.payment.state} />
          <h2>What happened</h2>
          <ol className="timeline">{j.events.map((e, i) => (
            <li key={i} className={e.state}><b>{label(e.state)}</b><small>{e.at}, by {e.actor}. {e.sealed ? 'Sealed in the audit chain.' : 'Waiting to be sealed.'}</small></li>))}
          </ol>
          <h2>Ledger</h2>
          {j.entries.length === 0 ? <p className="soft">No money has moved.</p>
            : <table><tbody>{j.entries.map(e => <tr key={e.name}><td>{e.name}</td><td className="num">{e.amount > 0 ? '+' : ''}{rupees(e.amount)}</td></tr>)}</tbody></table>}
          <h2>Risk</h2>
          <p className="soft">{j.payment.model ? `${j.payment.model} scored it ${Math.round((j.payment.riskScore ?? 0) * 100)}%.` : 'Not scored.'}</p>
          <ul>{j.payment.reasons.map(r => <li key={r.feature}>{r.why}</li>)}</ul>
          <h2>Messages</h2>
          <p className="soft">{j.messages.delivered} of {j.messages.queued} events delivered to other systems.</p>
        </>}
      </aside>
    </div>
  )
}
