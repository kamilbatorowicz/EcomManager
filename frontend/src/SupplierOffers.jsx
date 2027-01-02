import { useCallback, useEffect, useState } from 'react'
import Notice from './Notice.jsx'
import { useConfirm } from './ConfirmDialog.jsx'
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
  const [confirm, confirmDialog] = useConfirm()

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

  const remove = async (offer) => {
    const ok = await confirm({
      title: 'Usunąć ofertę źródłową?',
      message: `„${offer.title}” zostanie usunięta razem z historią odczytów.`,
      details: 'Oferty powiązanej z Twoją ofertą lub użytej w zestawie nie da się usunąć.',
      confirmLabel: 'Usuń ofertę',
      danger: true,
    })
    if (!ok) return
    run(() => call(`/api/supplier-offers/${offer.id}`, { method: 'DELETE' }), 'Oferta źródłowa została usunięta.')
  }


  return (
    <section className="panel" aria-labelledby="supplier-title">
      <header className="tile-head">
        <div>
          <h3 id="supplier-title">Oferty źródłowe</h3>
          <p className="muted">Wklej link do oferty dostawcy, aby ją dodać. Aplikacja będzie odczytywać jej cenę i stan.</p>
        </div>
      </header>
      <form className="supplier-form" onSubmit={add}>
        <input type="url" required value={url} onChange={(e) => setUrl(e.target.value)}
          placeholder="https://allegro.pl/oferta/nazwa-oferty-1234567890" aria-label="Adres oferty" />
        <button type="submit" className="btn btn-primary">Dodaj ofertę</button>
      </form>
      {notice && <Notice role="status">{notice}</Notice>}
      {error && <Notice className="error" role="alert">{error}</Notice>}
      {offers.length === 0 ? <p className="muted">Brak ofert. Dodaj pierwszą linkiem.</p> : (
        <div className="table-wrap">
          <table className="stack">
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
                  <td className="num" data-label="Cena"><span>{money(offer.latest?.price, offer.currency)}</span></td>
                  <td className="num" data-label="Stan"><span>{offer.latest?.quantity ?? '—'}</span></td>
                  <td data-label="Czas dostawy"><span>{offer.latest?.handlingTimeDays != null ? `${offer.latest.handlingTimeDays} dni rob.` : '—'}</span></td>
                  <td data-label="Status"><StatusChip status={offer.status} /></td>
                  <td><div className="actions">
                    <button type="button" className="btn" onClick={() => run(() => call(`/api/supplier-offers/${offer.id}/refresh`, { method: 'POST' }), (r) => outcomes[r.outcome])}>Odśwież</button>
                    <button type="button" className="btn" onClick={() => remove(offer)}>Usuń</button>
                  </div></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {confirmDialog}
    </section>
  )
}
