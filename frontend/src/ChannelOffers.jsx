import { useEffect, useState } from 'react'
import { PlatformFilter, PlatformTag } from './PlatformFilter.jsx'
import { platforms } from './platforms.js'
import StatusChip from './StatusChip.jsx'
import { money } from './format.js'

async function call(path, options) {
  const response = await fetch(path, options)
  if (response.status === 204) return null
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

export default function ChannelOffers({ onChange }) {
  const [offers, setOffers] = useState(null)
  const [links, setLinks] = useState([])
  const [suppliers, setSuppliers] = useState([])
  const [choice, setChoice] = useState({})
  const [loading, setLoading] = useState(false)
  const [platform, setPlatform] = useState('all')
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
      onChange?.()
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

  // Ta lista pochodzi z konta Allegro; kolejne platformy dołożą swoje oferty tutaj.
  const allegro = platforms.find((p) => p.key === 'allegro')
  const shown = (offers ?? []).filter(() => platform === 'all' || platform === 'allegro')

  return (
    <section className="panel" aria-labelledby="channel-title">
      <div className="section-heading">
        <div>
          <h2 id="channel-title" className="sr-only">Moje oferty</h2>
          <p className="muted">Powiąż swoją ofertę z ofertą źródłową</p>
        </div>
        <button type="button" className="btn" onClick={load} disabled={loading}>{loading ? 'Odświeżanie…' : 'Odśwież'}</button>
      </div>
      <PlatformFilter value={platform} onChange={setPlatform} />
      {notice && <p className="notice" role="status">{notice}</p>}
      {error && <p className="notice error" role="alert">{error}</p>}
      {loading && !offers && <p className="muted">Pobieranie ofert…</p>}
      {offers && (shown.length === 0 ? <p className="muted">Brak ofert na tej platformie.</p> : (
        <div className="table-wrap">
          <table>
            <thead><tr><th>Oferta</th><th>ID</th><th className="num">Cena</th><th className="num">Stan</th><th>Status</th><th>Powiązanie</th></tr></thead>
            <tbody>
              {shown.map((o) => {
                const linked = links.find((l) => l.externalId === o.externalId)
                return (
                  <tr key={o.externalId}>
                    <td>
                      <div className="cell-title">{o.title}</div>
                      <PlatformTag platform={allegro} />
                    </td>
                    <td className="mono">{o.externalId}</td>
                    <td className="num">{money(o.price, o.currency)}</td>
                    <td className="num">{o.quantity ?? '—'}</td>
                    <td><StatusChip status={o.status} /></td>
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
