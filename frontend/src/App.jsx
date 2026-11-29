import { useEffect, useState } from 'react'
import Integrations from './Integrations.jsx'
import SupplierOffers from './SupplierOffers.jsx'
import ChannelOffers from './ChannelOffers.jsx'
import BrandMark from './BrandMark.jsx'
import PlatformLogo from './PlatformLogo.jsx'
import { platforms } from './platforms.js'

const views = [
  ['start', 'Start'],
  ['integracje', 'Integracje'],
  ['produkty', 'Produkty'],
]

const validViews = views.map(([key]) => key)

function initialView() {
  // Powrót z autoryzacji Allegro (?allegro=...) otwiera Integracje.
  if (new URL(window.location.href).searchParams.has('allegro')) return 'integracje'
  const hash = window.location.hash.replace('#', '')
  return validViews.includes(hash) ? hash : 'start'
}

export default function App() {
  const [view, setView] = useState(initialView)

  useEffect(() => {
    const onHashChange = () => {
      const hash = window.location.hash.replace('#', '')
      if (validViews.includes(hash)) setView(hash)
      else if (!hash) setView('start')
    }
    window.addEventListener('hashchange', onHashChange)
    return () => window.removeEventListener('hashchange', onHashChange)
  }, [])

  const open = (key) => {
    window.location.hash = key
    setView(key)
  }

  return (
    <div className="app-shell">
      <header className="site-header">
        <a className="brand" href="#start" aria-label="EcomManager — strona główna"
          onClick={(event) => { event.preventDefault(); open('start') }}>
          <BrandMark />
          EcomManager
        </a>
        <nav className="main-nav" aria-label="Główne menu">
          {views.map(([key, label]) => (
            <button key={key} type="button" className={view === key ? 'nav-item active' : 'nav-item'}
              aria-current={view === key ? 'page' : undefined} onClick={() => open(key)}>{label}</button>
          ))}
        </nav>
        <span className="badge">Środowisko deweloperskie</span>
      </header>
      <main>
        {view === 'start' && (
          <section className="hero" aria-labelledby="page-title">
            <div className="hero-text">
              <p className="eyebrow">Twoje centrum sprzedaży</p>
              <h1 id="page-title">Wiele kanałów.<br />Jedno miejsce zarządzania.</h1>
              <p className="intro">Połącz źródła produktów ze swoimi ofertami. Tutaj powstanie panel automatyzacji cen, dostępności i synchronizacji.</p>
            </div>
            <ul className="hero-platforms" aria-label="Obsługiwane platformy">
              {platforms.map((p) => (
                <li key={p.key} className="hero-platform">
                  <PlatformLogo platform={p} height={38} />
                </li>
              ))}
            </ul>
          </section>
        )}
        {view === 'integracje' && <Integrations />}
        {view === 'produkty' && (
          <div className="page">
            <SupplierOffers />
            <ChannelOffers />
          </div>
        )}
      </main>
      <footer> EcomManager · Projekt inżynierski</footer>
    </div>
  )
}
