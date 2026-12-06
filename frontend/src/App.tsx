
import { useState } from 'react'
import Overview from './components/Overview'
import Incidents from './components/Incidents'
import Experiments from './components/Experiments'
import Observability from './components/Observability'
import Traffic from './components/Traffic'
import Login from './components/Login'
import { getToken, getUser, logout } from './auth'

const TABS = [
  'Overview',
  'Incidents',
  'Observability',
  'Experiments',
  'Traffic'
] as const

type Tab = (typeof TABS)[number]

export default function App() {
  const [tab, setTab] = useState<Tab>('Overview')
  const [focusIncident, setFocusIncident] = useState<number | null>(null)

  const [token, setToken] = useState(() => getToken())
  const [user, setUser] = useState(() => getUser())

  function handleLoginSuccess() {
    setToken(getToken())
    setUser(getUser())
    setTab('Overview')
  }

  function handleLogout() {
    logout()
    setToken(null)
    setUser(null)
    setFocusIncident(null)
    setTab('Overview')
  }

  if (!token || !user) {
    return <Login onLoginSuccess={handleLoginSuccess} />
  }

  return (
    <div className="shell">
      <header className="topbar">
        <div className="brand">
          <span className="brand-mark" aria-hidden />
          <div>
            <h1>CloudRescue</h1>
            <p>
              Failure-aware recovery manager &middot; simulated regions
            </p>
          </div>
        </div>

        <div className="user-info">
          <span>{user.username} — {user.role}</span>

          <button className="btn" onClick={handleLogout}>
            Logout
          </button>
        </div>

        <nav className="tabs" role="tablist">
          {TABS.map((t) => (
            <button
              key={t}
              role="tab"
              aria-selected={tab === t}
              className={tab === t ? 'tab on' : 'tab'}
              onClick={() => setTab(t)}
            >
              {t}
            </button>
          ))}
        </nav>
      </header>

      <main>
        {tab === 'Overview' && (
          <Overview
            onOpenIncident={(id) => {
              setFocusIncident(id)
              setTab('Incidents')
            }}
          />
        )}

        {tab === 'Incidents' && (
          <Incidents focusId={focusIncident} />
        )}

        {tab === 'Observability' && <Observability />}

        {tab === 'Experiments' && <Experiments />}

        {tab === 'Traffic' && <Traffic />}
      </main>

      <footer className="foot">
        All regions, services and failures are simulated.
        Times are UTC. Cost values are assumptions, not measurements.
      </footer>
    </div>
  )
}
