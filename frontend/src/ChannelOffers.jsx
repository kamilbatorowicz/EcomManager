import { useEffect, useState } from 'react'

async function call(path, options) {
  const response = await fetch(path, options)
  if (response.status === 204) return null
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

export default function ChannelOffers() {
  const [offers, setOffers] = useState(null)
  const [links, setLinks] = useState([])
  const [suppliers, setSuppliers] = useState([])
  const [choice, setChoice] = useState({})
  const [loading, setLoading] = useState(false)
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')

  const load = async () => {
    setLoading(true)
    setError('')
    try {
      const [channelOffers, salesOffers, supplierOffers] = await Promise.all([
        call('/api/sales-channels/allegro/offers'),
        call('/api/sales-offers'),
        call('/api/supplier-offers'),
      ])
      setOffers(channelOffers)
      setLinks(salesOffers)
      setSuppliers(supplierOffers)
    } catch (e) {
      setError(e.message)
    } finally {
      setLoading(false)
    }
  }

  const act = async (action, message) => {
    setError('')
    setNotice('')
    try {
      await action()
      setNotice(message)
      await load()
    } catch (e) {
      setError(e.message)
    }
  }

  useEffect(() => { load() }, [])

  const link = (externalId) =>
    act(() => call('/api/sales-offers', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ supplierOfferId: Number(choice[externalId]), externalId }),
    }), 'Oferty zostały powiązane.')

  const unlink = (id) => act(() => call(`/api/sales-offers/${id}`, { method: 'DELETE' }), 'Powiązanie zostało usunięte.')

  return (
    <section className="panel" aria-labelledby="channel-title">
      <div className="section-heading">
        <div>
          <h2 id="channel-title">Moje oferty (Allegro Sandbox)</h2>
          <p className="muted">Powiąż swoją ofertę z ofertą źródłową</p>
        </div>
        <button type="button" className="btn" onClick={load} disabled={loading}>{loading ? 'Odświeżanie…' : 'Odśwież'}</button>
      </div>
      {notice && <p className="notice" role="status">{notice}</p>}
      {error && <p className="notice error" role="alert">{error}</p>}
      {loading && !offers && <p className="muted">Pobieranie ofert…</p>}
      {offers && (offers.length === 0 ? <p className="muted">Konto nie ma jeszcze żadnych ofert.</p> : (
        <div className="table-wrap">
          <table>
            <thead><tr><th>Oferta</th><th>ID</th><th>Cena</th><th>Stan</th><th>Status</th><th>Powiązanie</th></tr></thead>
            <tbody>
              {offers.map((o) => {
                const linked = links.find((l) => l.externalId === o.externalId)
                return (
                  <tr key={o.externalId}>
                    <td>{o.title}</td>
                    <td>{o.externalId}</td>
                    <td>{o.price != null ? `${o.price} ${o.currency ?? ''}` : '—'}</td>
                    <td>{o.quantity ?? '—'}</td>
                    <td>{o.status ?? '—'}</td>
                    <td><div className="actions">
                      {linked ? (
                        <>
                          <span>{linked.supplierTitle ?? `oferta źródłowa #${linked.supplierOfferId}`}</span>
                          <button type="button" className="btn btn-quiet" onClick={() => unlink(linked.id)}>Rozłącz</button>
                        </>
                      ) : suppliers.length === 0 ? (
                        <span className="muted">Dodaj ofertę źródłową</span>
                      ) : (
                        <>
                          <select aria-label="Oferta źródłowa" value={choice[o.externalId] ?? ''}
                            onChange={(e) => setChoice({ ...choice, [o.externalId]: e.target.value })}>
                            <option value="">Wybierz ofertę źródłową</option>
                            {suppliers.map((s) => <option key={s.id} value={s.id}>{s.title}</option>)}
                          </select>
                          <button type="button" className="btn" disabled={!choice[o.externalId]} onClick={() => link(o.externalId)}>Powiąż</button>
                        </>
                      )}
                    </div></td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
      ))}
    </section>
  )
}
