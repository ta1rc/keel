import { StrictMode, useCallback, useEffect, useState } from 'react'
import { createRoot } from 'react-dom/client'
import '@fontsource-variable/manrope'
import '@fontsource/instrument-serif'
import { ThemeToggle } from './theme'
import { Avatar, PEOPLE } from './Avatar'
import { About } from './About'
import { call, Keys, Audit, Overview } from './api'
import { Live } from './Live'
import { Review } from './Review'
import { Models } from './Models'
import { BreakIt } from './BreakIt'
import { Icon, Mark } from './ui'
import { Login } from './Login'
import { Customer } from './Customer'
import { Hood } from './Hood'
import { Drawer } from './Drawer'

export type Role = 'analyst' | 'admin' | 'customer'
import './style.css'

export function usePoll<T>(load: () => Promise<T>, ms: number): [T | undefined, string, () => void] {
  const [data, setData] = useState<T>()
  const [error, setError] = useState('')
  const [tick, setTick] = useState(0)
  useEffect(() => {
    let live = true
    let timer: number
    const run = async () => {
      try {
        const next = await load()
        if (live) { setData(next); setError('') }
      } catch (e) {
        if (live) setError((e as Error).message)
      }
      if (live) timer = window.setTimeout(run, ms)
    }
    run()
    return () => { live = false; clearTimeout(timer) }
  }, [load, ms, tick])
  return [data, error, useCallback(() => setTick(t => t + 1), [])]
}

const PAGES = [
  ['overview', 'Overview'], ['hood', 'Under the hood'], ['lab', 'Stress lab'], ['review', 'Review'], ['models', 'Models'], ['about', 'About'],
] as const
type Page = (typeof PAGES)[number][0]
const fromHash = (): Page => PAGES.find(p => '#' + p[0] === location.hash)?.[0] ?? 'overview'

/** The one thing every screen carries: the books, re-checked while you watch. */
function Proof({ keys }: { keys: Keys }) {
  const load = useCallback(() => call<Audit>(keys.analyst, '/audit'), [keys])
  const [a, error] = usePoll(load, 3000)
  if (!a) return <div className="proof">{error || 'Checking the books'}</div>
  const checks: [string, boolean][] = [
    ['Balances add to zero', a.sumOfBalances === 0],
    ['Balances match the ledger', a.driftedAccounts === 0 && a.unbalancedPayments === 0],
    ['Held money is reserved', a.wrongReservations === 0],
    ['History is unaltered', a.editedPayments === 0 && a.brokenSeal === null],
  ]
  return (
    <details className={'proof ' + (a.ok ? 'ok' : 'bad')}>
      <summary><Icon name={a.ok ? 'check' : 'cross'} />{a.ok ? 'Books verified' : 'Books do not balance'}</summary>
      <div>
        <ul>{checks.map(([name, ok]) => <li key={name} className={ok ? '' : 'bad'}><Icon name={ok ? 'check' : 'cross'} />{name}</li>)}</ul>
        <p>{a.sealedItems.toLocaleString('en-IN')} records sealed. Latest hash <code>{a.head.slice(0, 16)}</code></p>
      </div>
    </details>
  )
}

function Shell({ keys, role, signOut }: { keys: Keys; role: Role; signOut?: () => void }) {
  const [page, setPage] = useState<Page>(fromHash)
  const [open, setOpen] = useState<string>()
  const close = useCallback(() => setOpen(undefined), [])
  useEffect(() => {
    const change = () => setPage(fromHash())
    addEventListener('hashchange', change)
    return () => removeEventListener('hashchange', change)
  }, [])
  const load = useCallback(() => call<Overview>(keys.analyst, '/overview'), [keys])
  const [overview] = usePoll(load, 2000)
  const held = overview?.states.find(s => s.state === 'HELD')?.n
  return (
    <div className="shell">
      <nav aria-label="Main">
        <a className="brand" href="#overview"><Mark />Keel</a>
        {PAGES.map(([id, name]) => (
          <a key={id} href={'#' + id} aria-current={page === id ? 'page' : undefined}>
            <Icon name={id} />{name}{id === 'review' && held ? <b>{held}</b> : null}
          </a>
        ))}
        <Me role={role} signOut={signOut} />
      </nav>
      <div className="content">
        <header><Proof keys={keys} /><ThemeToggle /></header>
        <main key={page}>
          {page === 'overview' && <Live keys={keys} overview={overview} onOpen={setOpen} />}
          {page === 'hood' && <Hood keys={keys} />}
          {page === 'lab' && <BreakIt keys={keys} overview={overview} />}
          {page === 'review' && <Review keys={keys} />}
          {page === 'models' && <Models keys={keys} role={role} />}
          {page === 'about' && <About />}
        </main>
      </div>
      {open && <Drawer keys={keys} id={open} onClose={close} />}
    </div>
  )
}

/** The signed-in person, with a menu to switch. */
function Me({ role, signOut }: { role: Role; signOut?: () => void }) {
  return (
    <details className="me">
      <summary><Avatar role={role} size={38} /><span><b>{PEOPLE[role].name}</b><small>{PEOPLE[role].job}</small></span></summary>
      <div><p>Demo profile. No real person or money.</p>{signOut && <button onClick={signOut}>Switch person</button>}</div>
    </details>
  )
}

/** A customer gets their own, much smaller screen: the API refuses them everything else. */
function CustomerShell({ keys, signOut }: { keys: Keys; signOut: () => void }) {
  return (
    <div className="content alone">
      <header className="bar"><span className="brand"><Mark />Keel</span><span className="tools"><ThemeToggle /><Me role="customer" signOut={signOut} /></span></header>
      <main><Customer keys={keys} /></main>
    </div>
  )
}

function App() {
  const [keys, setKeys] = useState<Keys>()
  const [role, setRole] = useState<Role | null>(() => {
    // ?as=analyst opens the demo already signed in, for sharing a direct link.
    const asked = new URLSearchParams(location.search).get('as') as Role | null
    return asked && asked in PEOPLE ? asked : sessionStorage.getItem('keel-role') as Role | null
  })
  const [typed, setTyped] = useState('')
  useEffect(() => { call<Keys>(undefined, '/demo/session').then(setKeys).catch(() => setKeys({})) }, [])
  const signIn = (next: Role | null) => {
    if (next) sessionStorage.setItem('keel-role', next); else sessionStorage.removeItem('keel-role')
    history.replaceState(null, '', location.pathname)
    setRole(next)
  }
  const [hash, setHash] = useState(location.hash)
  useEffect(() => {
    const change = () => setHash(location.hash)
    addEventListener('hashchange', change)
    return () => removeEventListener('hashchange', change)
  }, [])
  // The About page is open to anyone, signed in or not.
  if (hash === '#about' && !role) return <div className="content alone"><header className="bar"><a className="brand" href="#"><Mark />Keel</a><span className="tools"><a href="#">Try the demo</a><ThemeToggle /></span></header><main><About /></main></div>
  if (!keys) return null
  if (keys.customer) {
    if (!role) return <Login onPick={signIn} />
    return role === 'customer' ? <CustomerShell keys={keys} signOut={() => signIn(null)} /> : <Shell keys={keys} role={role} signOut={() => signIn(null)} />
  }
  if (keys.analyst) return <Shell keys={keys} role="analyst" />
  return (
    <form className="signin" onSubmit={e => { e.preventDefault(); setKeys({ analyst: typed, admin: typed }) }}>
      <h1><Mark />Keel</h1>
      <label htmlFor="key">Staff API key</label>
      <input id="key" type="password" value={typed} onChange={e => setTyped(e.target.value)} />
      <button className="primary">Sign in</button>
    </form>
  )
}

createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>)
