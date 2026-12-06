import { useCallback, useEffect, useState } from 'react'
import Notice from './Notice.jsx'
import StatusChip from './StatusChip.jsx'
import { money } from './format.js'

const outcomes = {
  CHANGED: 'Wykryto zmianę danych.',
  UNCHANGED: 'Bez zmian.',
  UNAVAILABLE: 'Oferta niedostępna u dostawcy.',
}

async function call(path, options) {
  const response = await fetch(path, options)
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

const json = (body) => ({
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify(body),
})

export default function SupplierOffers({ onChange }) {
  const [offers, setOffers] = useState([])
  const [url, setUrl] = useState('')
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')

  const load = useCallback(async () => {
    try {
      setOffers(await call('/api/supplier-offers'))
    } catch (e) {
      setError(e.message)
    }
  }, [])

  useEffect(() => { load() }, [load])

  const run = async (action, message) => {
    setError('')
    setNotice('')
    try {
      const result = await action()
      setNotice(typeof message === 'function' ? message(result) : message)
      await load()
      onChange?.()
    } catch (e) {
      setError(e.message)
    }
  }

  const add = (event) => {
    event.preventDefault()
    run(() => call('/api/supplier-offers', json({ url })), 'Oferta została dodana.').then(() => setUrl(''))
  }


  return (
    <section className="panel" aria-labelledby="supplier-title">
      <div className="section-heading">
        <div>
          <h2 id="supplier-title" className="sr-only">Oferty źródłowe</h2>
          <p className="muted">Wklej link do oferty dostawcy, aby ją dodać</p>
        </div>
      </div>
      <form className="supplier-form" onSubmit={add}>
        <input type="url" required value={url} onChange={(e) => setUrl(e.target.value)}
          placeholder="https://allegro.pl/oferta/nazwa-oferty-1234567890" aria-label="Adres oferty" />
        <button type="submit" className="btn btn-primary">Dodaj ofertę</button>
      </form>
      {notice && <Notice role="status">{notice}</Notice>}
      {error && <Notice className="error" role="alert">{error}</Notice>}
      {offers.length === 0 ? <p className="muted">Brak ofert. Dodaj pierwszą linkiem.</p> : (
        <div className="table-wrap">
          <table>
            <thead>
              <tr><th>Oferta</th><th className="num">Cena</th><th className="num">Stan</th><th>Czas dostawy</th><th>Status</th><th>Akcje</th></tr>
            </thead>
            <tbody>
              {offers.map((offer) => (
                <tr key={offer.id}>
                  <td>
                    {offer.title}
                    {offer.simulated && <span className="badge sim">symulacja</span>}
                  </td>
                  <td className="num">{money(offer.latest?.price, offer.currency)}</td>
                  <td className="num">{offer.latest?.quantity ?? '—'}</td>
                  <td>{offer.latest?.handlingTimeDays != null ? `${offer.latest.handlingTimeDays} dni rob.` : '—'}</td>
                  <td><StatusChip status={offer.status} /></td>
                  <td><div className="actions">
                    <button type="button" className="btn" onClick={() => run(() => call(`/api/supplier-offers/${offer.id}/refresh`, { method: 'POST' }), (r) => outcomes[r.outcome])}>Odśwież</button>
                  </div></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}
