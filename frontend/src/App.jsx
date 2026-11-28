import { useEffect, useState } from 'react'
import AllegroIntegration from './AllegroIntegration.jsx'
import SupplierOffers from './SupplierOffers.jsx'

const modules = [
  ['01', 'Produkty i źródła', 'Powiązania produktów dostawców z Twoimi ofertami.'],
  ['02', 'Reguły cenowe', 'Marże, prowizje i bezpieczna cena minimalna.'],
  ['03', 'Synchronizacja', 'Cykliczne sprawdzanie zmian i aktualizacja ofert.'],
  ['04', 'Zapasy i zestawy', 'Dostępność składników i prognozowanie zapasów.'],
]

const views = [
  ['integracje', 'Integracje'],
  ['produkty', 'Produkty'],
]

function initialView() {
  // Powrót z autoryzacji Allegro (?allegro=...) otwiera Integracje.
  if (new URL(window.location.href).searchParams.has('allegro')) return 'integracje'
  const hash = window.location.hash.replace('#', '')
  return views.some(([key]) => key === hash) ? hash : 'produkty'
}

export default function App() {
  const [view, setView] = useState(initialView)

  useEffect(() => {
    const onHashChange = () => {
      const hash = window.location.hash.replace('#', '')
      if (views.some(([key]) => key === hash)) setView(hash)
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
        <a className="brand" href="/" aria-label="EcomManager — strona główna">
          <span className="brand-mark" aria-hidden="true">E</span>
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
        <section className="hero" aria-labelledby="page-title">
          <p className="eyebrow">Twoje centrum sprzedaży</p>
          <h1 id="page-title">Wiele kanałów.<br />Jedno miejsce zarządzania.</h1>
          <p className="intro">Połącz źródła produktów ze swoimi ofertami. Tutaj powstanie panel automatyzacji cen, dostępności i synchronizacji.</p>
        </section>
        {view === 'integracje' && (
          <>
            <AllegroIntegration />
            <section className="planned-integrations" aria-labelledby="planned-title">
              <div className="section-heading">
                <h2 id="planned-title">Kolejne integracje</h2>
                <p>Planowane</p>
              </div>
              <p className="muted">eBay (źródło), Shopify (kanał sprzedaży).</p>
            </section>
          </>
        )}
        {view === 'produkty' && <SupplierOffers />}
        <section className="modules" aria-labelledby="modules-title">
          <div className="section-heading">
            <h2 id="modules-title">Planowane moduły</h2>
            <p>Podstawa gotowa do dalszej rozbudowy</p>
          </div>
          <div className="module-grid">
            {modules.map(([number, title, description]) => (
              <article className="module-card" key={number}>
                <span className="module-number">{number}</span>
                <h3>{title}</h3>
                <p>{description}</p>
                <span className="module-label">W planach</span>
              </article>
            ))}
          </div>
        </section>
      </main>
      <footer> EcomManager · Projekt inżynierski</footer>
    </div>
  )
}
