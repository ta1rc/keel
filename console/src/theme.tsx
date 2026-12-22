import { useState } from 'react'

export type Theme = 'dark' | 'light'
const asked = new URLSearchParams(location.search).get('theme')
export const startTheme: Theme = (asked ?? localStorage.getItem('keel-theme')) === 'dark' ? 'dark' : 'light'
document.documentElement.dataset.theme = startTheme

export function ThemeToggle() {
  const [theme, setTheme] = useState<Theme>(() => document.documentElement.dataset.theme as Theme)
  const flip = () => {
    const next = theme === 'dark' ? 'light' : 'dark'
    document.documentElement.dataset.theme = next
    localStorage.setItem('keel-theme', next)
    setTheme(next)
    dispatchEvent(new Event('themechange')) // the 3D scene repaints its own colours
  }
  return (
    <button className="theme" onClick={flip} aria-label={`Switch to ${theme === 'dark' ? 'light' : 'dark'} theme`}>
      <svg className="icon" viewBox="0 0 24 24" aria-hidden="true">
        {theme === 'dark'
          ? <><circle cx="12" cy="12" r="4" /><path d="M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.500 1.500m11 11L19 19M19 5l-1.500 1.500m-11 11L5 19" /></>
          : <path d="M20 14.500A8 8 0 0 1 9.500 4 8 8 0 1 0 20 14.500z" />}
      </svg>
    </button>
  )
}
