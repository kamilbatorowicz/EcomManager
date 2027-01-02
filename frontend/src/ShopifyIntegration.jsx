import { useEffect, useState } from 'react'
import PlatformLogo from './PlatformLogo.jsx'

/** Połączenie ze sklepem Shopify. Nie ma logowania: backend używa danych aplikacji z pliku .env. */
export default function ShopifyIntegration({ platform }) {
  const [status, setStatus] = useState(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')

  const check = async () => {
    setLoading(true)
    setError('')
    try {
      const response = await fetch('/api/integrations/shopify/status', { cache: 'no-store' })
      if (!response.ok) throw new Error()
      setStatus(await response.json())
    } catch {
      setError('Nie udało się sprawdzić połączenia. Sprawdź, czy backend działa.')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { check() }, [])

  let text = 'Sprawdzanie połączenia…'
  if (!loading && status) {
    text = status.connected ? `Połączono ze sklepem „${status.shopName}”.` : status.message
  }

  return (
    <section className="integration-section" aria-label={platform.name}>
      <div className="integration-card platform-card">
        <div className="platform-card-header">
          <PlatformLogo platform={platform} />
          <div>
            <h3 className="platform-card-title">Sklep</h3>
            <p className="muted">Aplikacja zmienia w sklepie ceny i stany. Zamówienia z Shopify nie są jeszcze pobierane.</p>
          </div>
        </div>
        <div className="shop-status">
          <p className={error || status?.connected === false ? 'shop-status-bad' : 'muted'} role="status">{error || text}</p>
          <button type="button" className="btn" onClick={check} disabled={loading}>{loading ? 'Sprawdzanie…' : 'Sprawdź połączenie'}</button>
        </div>
      </div>
    </section>
  )
}
