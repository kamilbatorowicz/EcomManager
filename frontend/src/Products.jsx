import { useState } from 'react'
import SupplierOffers from './SupplierOffers.jsx'
import ChannelOffers from './ChannelOffers.jsx'
import PriceRules from './PriceRules.jsx'
import Orders from './Orders.jsx'
import Forecast from './Forecast.jsx'

const tabs = [
  { key: 'zrodlowe', label: 'Oferty źródłowe' },
  { key: 'moje', label: 'Moje oferty' },
  { key: 'zamowienia', label: 'Zamówienia' },
  { key: 'ceny', label: 'Ustawienia cen' },
  { key: 'prognozy', label: 'Prognozy' },
]
const STORAGE_KEY = 'products-tab'

function initialTab() {
  try {
    const saved = window.localStorage.getItem(STORAGE_KEY)
    if (tabs.some((t) => t.key === saved)) return saved
  } catch { /* pamięć przeglądarki bywa niedostępna */ }
  return tabs[0].key
}

export default function Products() {
  const [version, setVersion] = useState(0)
  const [tab, setTab] = useState(initialTab)
  const changed = () => setVersion((v) => v + 1)

  const select = (key) => {
    setTab(key)
    try { window.localStorage.setItem(STORAGE_KEY, key) } catch { /* pomijamy */ }
  }

  return (
    <div className="page">
      <div className="sub-tabs" role="tablist" aria-label="Produkty">
        {tabs.map((t) => (
          <button key={t.key} type="button" role="tab" id={`tab-${t.key}`} aria-selected={tab === t.key}
            aria-controls="products-panel" className={tab === t.key ? 'sub-tab active' : 'sub-tab'} onClick={() => select(t.key)}>
            {t.label}
          </button>
        ))}
      </div>
      <div id="products-panel" role="tabpanel" aria-labelledby={`tab-${tab}`}>
        {tab === 'zrodlowe' && <SupplierOffers onChange={changed} />}
        {tab === 'moje' && <ChannelOffers onChange={changed} />}
        {tab === 'zamowienia' && <Orders />}
        {tab === 'ceny' && <PriceRules version={version} />}
        {tab === 'prognozy' && <Forecast />}
      </div>
    </div>
  )
}
