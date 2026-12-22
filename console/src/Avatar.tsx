import type { Role } from './main'

export const PEOPLE: Record<Role, { name: string; job: string; can: string }> = {
  analyst: { name: 'Asha Menon', job: 'Fraud analyst', can: 'Watches money move, releases or rejects held payments, asks for model changes.' },
  admin: { name: 'Ravi Kulkarni', job: 'Operations head', can: 'Sees what Asha sees and approves changes that someone else asked for.' },
  customer: { name: 'Priya Sharma', job: 'Customer', can: 'Sends money from their own accounts. Never sees anyone else’s.' },
}

const LOOK = {
  analyst: { back: ['#8b7cf6', '#3b2f7d'], skin: '#c98e6a', hair: '#1c1417', top: '#efe9ff' },
  admin: { back: ['#3fbf9b', '#0f4f4a'], skin: '#a96f4d', hair: '#14100f', top: '#1d2a33' },
  customer: { back: ['#f2a766', '#8a3d2c'], skin: '#d9a07a', hair: '#2a1a14', top: '#fff1e4' },
}

/** Illustrated portraits, drawn here so no photograph of a real person is used. */
export function Avatar({ role, size = 40 }: { role: Role; size?: number }) {
  const l = LOOK[role], id = 'av-' + role
  return (
    <svg className="portrait" width={size} height={size} viewBox="0 0 80 80" aria-hidden="true">
      <defs>
        <linearGradient id={id} x1="0" y1="0" x2="1" y2="1"><stop offset="0" stopColor={l.back[0]} /><stop offset="1" stopColor={l.back[1]} /></linearGradient>
        <clipPath id={id + 'c'}><circle cx="40" cy="40" r="40" /></clipPath>
      </defs>
      <g clipPath={`url(#${id}c)`}>
        <rect width="80" height="80" fill={`url(#${id})`} />
        {role === 'analyst' && <path d="M19 36c0-15 9-23 21-23s21 8 21 23v27H19z" fill={l.hair} />}
        {role === 'customer' && <><path d="M20 35c0-14 8-22 20-22s20 8 20 22v18c0 6-4 9-8 9H28c-4 0-8-3-8-9z" fill={l.hair} /><circle cx="58" cy="20" r="8" fill={l.hair} /></>}
        <path d="M12 82c2-17 13-24 28-24s26 7 28 24z" fill={l.top} />
        <path d="M34 46h12v13c-3 4-9 4-12 0z" fill={l.skin} />
        <path d="M34 52c4 3 8 3 12 0v3c-4 3-8 3-12 0z" fill="#000" opacity=".12" />
        <ellipse cx="40" cy="36" rx="14.5" ry="17" fill={l.skin} />
        <circle cx="25.8" cy="38" r="3" fill={l.skin} /><circle cx="54.200" cy="38" r="3" fill={l.skin} />
        {role === 'analyst' && <path d="M25 34c2-13 9-16 15-16s14 4 15 17c-9-1-17-5-20-10-2 5-5 8-10 9z" fill={l.hair} />}
        {role === 'admin' && <><path d="M24.500 34c-1-14 8-19 17-18s15 6 14 18c-2-6-4-8-7-9-7 3-15 3-20 1-2 2-3 4-4 8z" fill={l.hair} /><path d="M27 42c1 10 7 13 13 13s12-3 13-13c-2 4-5 5-7 4-3-2-9-2-12 0-2 1-5 0-7-4z" fill={l.hair} opacity=".9" /></>}
        {role === 'customer' && <path d="M25.500 33c3-11 9-15 17-14 7 1 12 6 12 14-8-1-13-4-16-8-3 4-7 7-13 8z" fill={l.hair} />}
        <g fill="#1d1412"><circle cx="34" cy="37" r="1.700" /><circle cx="46" cy="37" r="1.700" /></g>
        <path d="M30.500 32.500q3.500-2 7 0M42.500 32.500q3.500-2 7 0" stroke="#1d1412" strokeWidth="1.400" fill="none" strokeLinecap="round" />
        <path d="M35 47.500q5 3.500 10 0" stroke={role === 'admin' ? '#f2d3c4' : '#7c2f2a'} strokeWidth="1.800" fill="none" strokeLinecap="round" />
        {role === 'analyst' && <g stroke="#1d1412" strokeWidth="1.200" fill="none"><rect x="28.500" y="33.500" width="10" height="7.500" rx="3" /><rect x="41.500" y="33.500" width="10" height="7.500" rx="3" /><path d="M38.500 36h3" /></g>}
        {role === 'customer' && <g fill="#f7d37a"><circle cx="25.800" cy="43" r="1.800" /><circle cx="54.200" cy="43" r="1.800" /></g>}
      </g>
    </svg>
  )
}
