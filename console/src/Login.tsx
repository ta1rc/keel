import { Avatar, PEOPLE } from './Avatar'
import { ThemeToggle } from './theme'
import { Mark } from './ui'
import type { Role } from './main'

export function Login({ onPick }: { onPick: (role: Role) => void }) {
  return (
    <div className="welcome">
      <header><p className="brand"><Mark />Keel</p><span><a href="#about">About this project</a><ThemeToggle /></span></header>
      <div className="login">
        <div className="pitch">
          <h1>Money that stays right, even when everything else goes wrong.</h1>
          <p>A demo bank with made-up people and money. Choose who to sign in as.</p>
        </div>
        <div className="people">
          {(Object.keys(PEOPLE) as Role[]).map((role, i) => (
            <button key={role} className="person" style={{ animationDelay: `${0.12 + i * 0.09}s` }} onClick={() => onPick(role)}>
              <Avatar role={role} size={58} />
              <span><b>{PEOPLE[role].name}</b><i>{PEOPLE[role].job}</i><small>{PEOPLE[role].can}</small></span>
            </button>
          ))}
        </div>
      </div>
    </div>
  )
}
