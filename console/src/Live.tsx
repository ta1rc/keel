import { lazy, Suspense, useCallback, useState } from 'react'
import { call, Graph, Keys, Overview, rupees } from './api'
import type { Picked } from './Network3D'
import { usePoll } from './main'
import { Chart, Head, Money, Status } from './ui'

const Network3D = lazy(() => import('./Network3D'))

export function Live({ keys, overview, onOpen }: { keys: Keys; overview?: Overview; onOpen: (id: string) => void }) {
  const [picked, setPicked] = useState<Picked>(null)
  const load = useCallback(() => call<Graph>(keys.analyst, '/graph'), [keys])
  const [graph, error] = usePoll(load, 1500)
  if (!graph || !overview) return <p className="empty">{error || 'Loading'}</p>
  const names = new Map(graph.nodes.map(n => [n.id, n.name]))
  const shown = picked ? graph.payments.filter(p => p.fromAccount === picked.id || p.toAccount === picked.id) : graph.payments
  const moved = overview.daily.reduce((s, d) => s + d.amount, 0)
  return (
    <>
      <Head title="Overview" text="Every payment in the demo bank, as it happens." />
      <section className="panel summary">
        <dl>
          <div className="lead"><dt>Customer money held</dt><dd><Money paise={overview.money.held_for_customers} /></dd></div>
          <div><dt>Moved in 14 days</dt><dd>{rupees(moved)}</dd></div>
          <div><dt>Waiting on review</dt><dd>{rupees(overview.money.on_hold)}</dd></div>
          <div><dt>Accounts</dt><dd>{overview.money.accounts}</dd></div>
        </dl>
        <Chart days={overview.daily} />
      </section>
      <section className="panel">
        <div className="title"><h2>Money flow</h2><p className="legend"><i className="POSTED" />Completed<i className="HELD" />Held<i className="SENDING" />In flight</p></div>
        <Suspense fallback={<div className="space" />}><Network3D graph={graph} picked={picked} onPick={setPicked} /></Suspense>
      </section>
      <section className="panel">
        <div className="title"><h2>{picked ? `Payments for ${picked.name}` : 'Latest payments'}</h2>{picked ? <button className="quiet" onClick={() => setPicked(null)}>Show everyone</button> : <p className="soft">Select a row to see its journey</p>}</div>
        <div className="scroll"><table>
          <thead><tr><th>Time</th><th>From</th><th>To</th><th>Status</th><th className="num">Amount</th></tr></thead>
          <tbody>{shown.slice(0, 12).map(p => (
            <tr key={p.id} className="open" tabIndex={0} onClick={() => onOpen(p.id)} onKeyDown={e => e.key === 'Enter' && onOpen(p.id)}>
              <td className="soft">{new Date(p.createdAt).toLocaleString('en-IN', { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit' })}</td>
              <td>{names.get(p.fromAccount)}</td>
              <td>{p.beneficiary ?? names.get(p.toAccount)}</td>
              <td><Status state={p.state} /></td>
              <td className="num">{rupees(p.amount)}</td>
            </tr>))}
          </tbody>
        </table></div>
      </section>
    </>
  )
}
