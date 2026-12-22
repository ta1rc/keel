import { useCallback, useEffect, useState } from 'react'
import { call, Keys } from './api'
import { usePoll } from './main'
import type { Journey } from './Drawer'
import { Head, label, Money } from './ui'

type Step = { system: string; title: string; detail: string; ms: number }
type Run = { id?: string; steps: Step[]; amount: number; n: number }

const SYSTEMS: Record<string, [string, number, number, string]> = {
  you: ['Priya’s phone', 70, 150, 'Sends the request'],
  api: ['Payments API', 250, 150, 'Java, Spring Boot'],
  db: ['Database', 450, 150, 'PostgreSQL'],
  fraud: ['Fraud scoring', 450, 42, 'Python models'],
  kafka: ['Event stream', 650, 80, 'Kafka'],
  audit: ['Audit chain', 650, 220, 'Hash seals'],
  partner: ['Other bank', 450, 258, 'Simulated'],
}
const WIRES = [['you', 'api'], ['api', 'db'], ['api', 'fraud'], ['db', 'kafka'], ['db', 'audit'], ['db', 'partner']]
const SCENARIOS = [
  ['normal', 'An ordinary payment'], ['risky', 'A suspicious one'], ['retry', 'The same request twice'],
  ['bank', 'To another bank'], ['broke', 'Not enough money'],
]

export function Hood({ keys }: { keys: Keys }) {
  const [scenario, setScenario] = useState('normal')
  const [run, setRun] = useState<Run>()
  const [shown, setShown] = useState(0)
  const [error, setError] = useState('')
  const load = useCallback(async () => (run?.id ? call<Journey>(keys.analyst, `/review/journey/${run.id}`) : undefined), [keys, run])
  const [journey] = usePoll(load, 800)
  const j = journey && journey.payment.id === run?.id ? journey : undefined

  // What happens after the reply comes from the live record, so it appears only once it has really happened.
  const later: Step[] = []
  if (run && j && scenario !== 'retry') {
    if (j.payment.beneficiary && j.payment.state !== 'SENDING') later.push({ system: 'partner', title: 'Asked the other bank', detail: `Answer: ${label(j.payment.state).toLowerCase()}. No reply would mean “unknown”, never “failed”.`, ms: 0 })
    if (j.messages.delivered > 0) later.push({ system: 'kafka', title: 'Told other systems', detail: 'The event left the queue after the commit, so it can never describe a payment that was rolled back', ms: 0 })
    if (j.events.every(e => e.sealed)) later.push({ system: 'audit', title: 'Sealed the history', detail: 'Each batch is hashed together with the one before it, so an edit shows', ms: 0 })
  }
  const steps: Step[] = run ? [{ system: 'you', title: 'Sent a payment request', detail: 'With a unique key, so a retry is recognised', ms: 0 }, ...run.steps, ...later] : []
  const current = steps[Math.min(shown, steps.length) - 1]

  useEffect(() => {
    if (shown >= steps.length) return
    const t = setTimeout(() => setShown(n => n + 1), 750)
    return () => clearTimeout(t)
  }, [shown, steps.length])

  const send = async () => {
    setError('')
    try {
      const out = await call<Omit<Run, 'n'>>(keys.admin, `/demo/trace/${scenario}`, {})
      setShown(0); setRun({ ...out, n: (run?.n ?? 0) + 1 })
    } catch (e) { setError((e as Error).message) }
  }
  useEffect(() => {
    const play = new URLSearchParams(location.search).get('play')
    if (!play || !SCENARIOS.some(s => s[0] === play)) return
    setScenario(play)
    const t = setTimeout(() => call<Omit<Run, 'n'>>(keys.admin, `/demo/trace/${play}`, {}).then(out => { setShown(0); setRun({ ...out, n: 1 }) }).catch(e => setError(e.message)), 400)
    return () => clearTimeout(t)
  }, [keys])
  const visited = new Set(steps.slice(0, shown).map(s => s.system))
  const took = run?.steps.reduce((s, x) => s + x.ms, 0) ?? 0
  return (
    <>
      <Head title="Under the hood" text="Send a real payment and follow it through the backend, one step at a time." />
      <section className="panel">
        <div className="title">
          <div className="segments wrap" role="group" aria-label="Kind of payment">
            {SCENARIOS.map(([v, t]) => <button key={v} aria-pressed={scenario === v} onClick={() => { setScenario(v); setRun(undefined); setShown(0) }}>{t}</button>)}
          </div>
          <button className="primary" onClick={send}>{run ? 'Send again' : 'Send payment'}</button>
        </div>
        {error && <p className="note">{error}</p>}
        <svg className="map" viewBox="0 0 720 300" role="img" aria-label="The parts of the system a payment passes through">
          {WIRES.map(([a, b]) => <line key={a + b} className={visited.has(a) && visited.has(b) ? 'used' : ''} x1={SYSTEMS[a][1]} y1={SYSTEMS[a][2]} x2={SYSTEMS[b][1]} y2={SYSTEMS[b][2]} />)}
          {Object.entries(SYSTEMS).map(([id, [name, x, y, tech]]) => (
            <g key={id} transform={`translate(${x} ${y})`} className={current?.system === id ? 'on' : visited.has(id) ? 'done' : ''}>
              <rect x="-64" y="-25" width="128" height="50" rx="12" />
              <text y="-3">{name}</text><text className="tech" y="14">{tech}</text>
            </g>))}
          {current && <circle className="packet" r="7" style={{ transform: `translate(${SYSTEMS[current.system][1]}px, ${SYSTEMS[current.system][2] - 25}px)` }} />}
        </svg>
      </section>
      {run && <section className="panel">
        <div className="title"><h2><Money paise={run.amount} /></h2><p className="soft">The request took {took.toFixed(0)} ms. Shown slowed down.</p></div>
        <ol className="timeline steps" aria-live="polite">{steps.slice(0, shown).map((s, i) => (
          <li key={i + s.title}><b>{s.title}</b>{s.ms > 0 && <em>{s.ms < 10 ? s.ms.toFixed(1) : s.ms.toFixed(0)} ms</em>}<small>{s.detail}</small></li>))}
        </ol>
      </section>}
    </>
  )
}
