import { rupees } from './api'

const PATHS = {
  overview: 'M3 12h4l3-8 4 16 3-8h4',
  lab: 'M13 2 4 14h7l-1 8 9-12h-7l1-8z',
  review: 'M12 3 4 6v6c0 5 3.5 8 8 9 4.5-1 8-4 8-9V6l-8-3zm-3 9 2 2 4-4',
  models: 'M5 4v16M5 8h8a3 3 0 0 1 3 3v9M13 17l3 3 3-3',
  hood: 'm8 6-6 6 6 6M16 6l6 6-6 6',
  about: 'M12 11v6m0-10v.5M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z',
  check: 'm4 12 5 5L20 6',
  cross: 'M6 6l12 12M18 6 6 18',
}
export function Icon({ name }: { name: keyof typeof PATHS }) {
  return <svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><path d={PATHS[name]} /></svg>
}

export const Mark = () => (
  <svg className="mark" viewBox="0 0 24 24" aria-hidden="true"><path d="M3 7h18c-1 8-5 12-9 14C8 19 4 15 3 7z" /><path d="M12 2v19" /></svg>
)

/** Large figures show the paise smaller, the way a statement does. */
export function Money({ paise }: { paise: number }) {
  const [whole, part] = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' }).format(paise / 100).split('.')
  return <span className="money">{whole}<small>.{part}</small></span>
}

const LABELS: Record<string, string> = {
  POSTED: 'Completed', HELD: 'Held', REJECTED: 'Rejected', SENDING: 'Sending', UNKNOWN: 'Awaiting bank', FAILED: 'Failed',
}
export const Status = ({ state }: { state: string }) => <span className={'status ' + state}>{LABELS[state] ?? state}</span>
export const label = (state: string) => LABELS[state] ?? state

export function Head({ title, text }: { title: string; text: string }) {
  return <div className="head"><h1>{title}</h1><p>{text}</p></div>
}

export function Chart({ days }: { days: { day: string; amount: number; n: number }[] }) {
  const W = 700, H = 150, top = Math.max(1, ...days.map(d => d.amount))
  const x = (i: number) => (i * W) / Math.max(1, days.length - 1)
  const y = (v: number) => H - 6 - (v / top) * (H - 20)
  const line = days.map((d, i) => `${i ? 'L' : 'M'}${x(i).toFixed(1)} ${y(d.amount).toFixed(1)}`).join('')
  return (
    <figure className="chart">
      <svg viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" role="img" aria-label="Money moved per day over the last 14 days">
        <path className="area" d={`${line}L${W} ${H}L0 ${H}Z`} />
        <path className="line" d={line} />
        {days.map((d, i) => <rect key={d.day} x={x(i) - W / 28} width={W / 14} y="0" height={H}><title>{`${d.day}: ${rupees(d.amount)} in ${d.n} payments`}</title></rect>)}
      </svg>
      <figcaption><span>{days[0]?.day}</span><span>{days[Math.floor(days.length / 2)]?.day}</span><span>{days.at(-1)?.day}</span></figcaption>
    </figure>
  )
}
