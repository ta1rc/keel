import { useCallback, useState } from 'react'
import { call, Keys, Payment, rupees } from './api'
import { usePoll } from './main'
import { Head, Money, Status } from './ui'

type Account = { id: number; name: string; balance: number; reserved: number }

export function Customer({ keys }: { keys: Keys }) {
  const load = useCallback(() => call<Account[]>(keys.customer, '/accounts'), [keys])
  const [accounts, error, refresh] = usePoll(load, 3000)
  const [from, setFrom] = useState<number>()
  const [to, setTo] = useState<number>()
  const [amount, setAmount] = useState('500')
  const [sent, setSent] = useState<Payment[]>([])
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  if (!accounts) return <p className="empty">{error || 'Loading'}</p>
  const mine = accounts.slice(0, 14)
  const source = mine.find(a => a.id === from) ?? mine[0]
  const target = mine.find(a => a.id === to) ?? mine.find(a => a.id !== source.id)!
  const send = async () => {
    setBusy(true); setMessage('')
    try {
      const response = await fetch('/api/payments', {
        method: 'POST',
        headers: { Authorization: 'Bearer ' + keys.customer, 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() },
        body: JSON.stringify({ fromAccount: source.id, toAccount: target.id, amount: Math.round(Number(amount) * 100) }),
      })
      const body = await response.json()
      if (!response.ok) throw new Error(body.message ?? 'The payment was not accepted.')
      setSent(list => [body, ...list].slice(0, 6))
      setMessage(body.state === 'HELD' ? 'Your payment is being checked. The money is set aside until then.' : 'Payment sent.')
      refresh()
    } catch (e) { setMessage((e as Error).message) }
    setBusy(false)
  }
  const options = mine.map(a => <option key={a.id} value={a.id}>{a.name}</option>)
  return (
    <>
      <Head title="Send money" text="Priya looks after these accounts. Nothing else in the bank is visible to them." />
      <div className="pair">
        <form className="panel send" onSubmit={e => { e.preventDefault(); send() }}>
          <label>From<select value={source.id} onChange={e => setFrom(+e.target.value)}>{options}</select></label>
          <label>To<select value={target.id} onChange={e => setTo(+e.target.value)}>{options}</select></label>
          <label>Amount in rupees<input type="number" min="1" step="0.01" value={amount} onChange={e => setAmount(e.target.value)} required /></label>
          <button className="primary" disabled={busy || source.id === target.id}>{busy ? 'Sending' : 'Send money'}</button>
          <p className="note" role="status">{message}</p>
        </form>
        <section className="panel">
          <p className="soft">Available in {source.name}</p>
          <p className="big"><Money paise={source.balance - source.reserved} /></p>
          {source.reserved > 0 && <p className="soft">{rupees(source.reserved)} set aside for payments being checked.</p>}
          <table><tbody>{sent.map(p => <tr key={p.id}><td>{mine.find(a => a.id === p.toAccount)?.name}</td><td><Status state={p.state} /></td><td className="num">{rupees(p.amount)}</td></tr>)}</tbody></table>
        </section>
      </div>
    </>
  )
}
