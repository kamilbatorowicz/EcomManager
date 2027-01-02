import { useEffect, useState } from 'react'
import Notice from './Notice.jsx'
import { PlatformTag } from './PlatformFilter.jsx'
import { platformOf } from './platforms.js'

async function call(path, options) {
  const response = await fetch(path, options)
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

const STATES = {
  PENDING: ['Do zakupu', 'wait'],
  PURCHASED: ['Kupione', 'ok'],
  EXPIRED: ['Rezerwacja wygasła', 'off'],
}

const when = (value) =>
  new Date(value).toLocaleString('pl-PL', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' })

// Adres oferty źródłowej pochodzi z zewnątrz: link otwieramy tylko dla http(s).
const safeUrl = (url) => (/^https?:\/\//i.test(url ?? '') ? url : null)

export default function Orders() {
  const [data, setData] = useState(null)
  const [loading, setLoading] = useState(false)
  const [busy, setBusy] = useState('')
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')

  const load = async () => {
    setLoading(true)
    try {
      setData(await call('/api/orders'))
    } catch (e) {
      setError(e.message)
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { load() }, [])

  const run = async (name, action, message) => {
    setError('')
    setNotice('')
    setBusy(name)
    try {
      const result = await action()
      const problems = result.problems?.length ? ` Nie wszystko się udało: ${result.problems.join('; ')}.` : ''
      setNotice(`${message(result)}${problems}`)
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy('')
      await load()
    }
  }

  const importOrders = () => run('import', () => call('/api/orders/import', { method: 'POST' }),
    (r) => `Pobrano zamówienia: nowych ${r.added}${r.removed ? `, anulowanych ${r.removed}` : ''}. Wysłano stan ofert: ${r.stocksSent}.`)

  const setPurchased = (order, purchased) => run(`order-${order.id}`,
    () => call(`/api/orders/${order.id}/purchase`, { method: purchased ? 'POST' : 'DELETE' }),
    () => (purchased ? 'Oznaczono jako kupione u dostawcy. Rezerwacja zdjęta.' : 'Cofnięto zakup. Sztuki są znowu zarezerwowane.'))

  const rows = [...(data?.orders ?? [])].sort((a, b) => (a.state === 'PENDING' ? 0 : 1) - (b.state === 'PENDING' ? 0 : 1))

  return (
    <section className="panel" aria-labelledby="orders-title">
      <header className="tile-head">
        <div>
          <h3 id="orders-title">Zamówienia do zakupu u dostawcy</h3>
          <p className="muted">
            Sztuki sprzedane u Ciebie, które trzeba jeszcze kupić u dostawcy. Do czasu zakupu są zarezerwowane i pomniejszają stan oferty,
            żeby nie sprzedać towaru, którego nie masz. Bez oznaczenia rezerwacja wygasa po {data?.reservationHours ?? 24} godzinach.
          </p>
        </div>
        <div className="forecast-actions">
          <button type="button" className="btn" onClick={importOrders} disabled={!!busy}>
            {busy === 'import' ? 'Pobieranie…' : 'Pobierz zamówienia'}
          </button>
          <button type="button" className="btn" onClick={load} disabled={loading || !!busy}>{loading ? 'Odświeżanie…' : 'Odśwież'}</button>
        </div>
      </header>

      {notice && <Notice role="status">{notice}</Notice>}
      {error && <Notice className="error" role="alert">{error}</Notice>}
      {loading && !data && <p className="muted">Wczytywanie zamówień…</p>}

      {data && (
        <div className="risk-summary" aria-label="Podsumowanie zamówień">
          <span className="fx-chip">Do zakupu <strong>{data.pending}</strong></span>
        </div>
      )}

      {data && (rows.length === 0 ? (
        <p className="muted">Brak zamówień z ostatnich 14 dni. Kliknij „Pobierz zamówienia”, żeby je wczytać.</p>
      ) : (
        <div className="table-wrap">
          <table className="stack">
            <thead>
              <tr>
                <th>Zamówiono</th>
                <th>Twoja oferta</th>
                <th className="num">Sztuk</th>
                <th>Kup u dostawcy</th>
                <th>Rezerwacja</th>
                <th aria-label="Akcje" />
              </tr>
            </thead>
            <tbody>
              {rows.map((o) => {
                const [label, tone] = STATES[o.state] ?? STATES.EXPIRED
                return (
                  <tr key={o.id}>
                    <td data-label="Zamówiono"><span>{when(o.orderedAt)}</span></td>
                    <td>
                      <div className="cell-title">{o.title ?? o.externalId}</div>
                      <div className="offer-meta"><PlatformTag platform={platformOf(o.channel)} /><span className="mono">{o.externalId}</span></div>
                    </td>
                    <td className="num" data-label="Sztuk"><span>{o.quantity}</span></td>
                    <td data-label="Kup u dostawcy">
                      <ul className="order-components">
                        {o.components.map((c) => (
                          <li key={c.supplierOfferId}>
                            {safeUrl(c.url)
                              ? <a href={safeUrl(c.url)} target="_blank" rel="noopener noreferrer">{c.title ?? c.externalId}</a>
                              : <span>{c.title ?? c.externalId}</span>}
                            <span className="muted"> × {c.units} szt.</span>
                          </li>
                        ))}
                      </ul>
                    </td>
                    <td data-label="Rezerwacja">
                      <span className={`status status-${tone}`}>{label}</span>
                      {o.state === 'PENDING' && <div className="muted estimate">do {when(o.expiresAt)}</div>}
                      {o.state === 'PURCHASED' && <div className="muted estimate">{when(o.purchasedAt)}</div>}
                    </td>
                    <td>
                      {o.purchasedAt == null ? (
                        <button type="button" className="btn" disabled={!!busy} onClick={() => setPurchased(o, true)}>
                          {busy === `order-${o.id}` ? 'Zapisywanie…' : 'Kupiłem u źródła'}
                        </button>
                      ) : (
                        <button type="button" className="btn btn-quiet" disabled={!!busy} onClick={() => setPurchased(o, false)}>Cofnij</button>
                      )}
                    </td>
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
