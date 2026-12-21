import { useEffect, useRef, useState } from 'react'
import Notice from './Notice.jsx'
import { money } from './format.js'

async function call(path) {
  const response = await fetch(path)
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

const when = (iso) => new Date(iso).toLocaleString('pl-PL', { dateStyle: 'short', timeStyle: 'short' })

/** Łączy odczyty ceny dostawcy oraz wysyłki ceny i stanu na Allegro w jedną oś czasu (od najstarszych). */
export function buildTimeline(observations, pushes, stockPushes = []) {
  const supplier = [...observations]
    .sort((a, b) => new Date(a.observedAt) - new Date(b.observedAt) || a.id - b.id)
    .map((o) => ({ kind: 'supplier', key: `o${o.id}`, at: o.observedAt, status: o.status, price: o.price, currency: o.currency }))
  let previous = null
  for (const e of supplier) {
    if (e.status === 'OK' && e.price != null) {
      e.previous = previous
      previous = Number(e.price)
    }
  }
  const sent = pushes.map((p) => ({
    kind: 'push', key: `p${p.id}`, at: p.createdAt, status: p.status, price: p.price, previous: p.previousPrice,
    currency: p.currency, error: p.error,
  }))
  // Wysyłki, po których stan się nie zmienił (np. stare kliknięcia), nie są zdarzeniem wartym historii.
  const stock = stockPushes.filter((p) => p.status !== 'SUCCESS' || (p.action ?? 'QUANTITY') !== 'QUANTITY' || p.previousQuantity !== p.quantity).map((p) => ({
    kind: 'stock', key: `s${p.id}`, at: p.createdAt, status: p.status, quantity: p.quantity,
    previousQuantity: p.previousQuantity, error: p.error, action: p.action ?? 'QUANTITY',
  }))
  return [...supplier, ...sent, ...stock].sort((a, b) => new Date(a.at) - new Date(b.at))
}

/** Wykres schodkowy jednej serii: cena obowiązuje do następnej zmiany. Każda seria ma własną skalę. */
function Chart({ title, series, color, currency }) {
  if (series.length < 2) return null
  const times = series.map((e) => new Date(e.at).getTime())
  const t0 = Math.min(...times)
  const span = Math.max(Math.max(...times) - t0, 1)
  const prices = series.map((e) => Number(e.price))
  const lo = Math.min(...prices)
  const hi = Math.max(...prices)
  const range = Math.max(hi - lo, 1)
  const W = 600
  const H = 110
  const pad = 14
  const x = (e) => pad + ((new Date(e.at).getTime() - t0) / span) * (W - 2 * pad)
  const y = (e) => H - pad - ((Number(e.price) - lo) / range) * (H - 2 * pad)
  const steps = series.flatMap((e, i) => (i === 0 ? [[x(e), y(e)]] : [[x(e), y(series[i - 1])], [x(e), y(e)]]))
  steps.push([W - pad, y(series[series.length - 1])])
  return (
    <figure className="history-chart">
      <figcaption>
        <strong>{title}</strong>
        <span className="muted">{money(lo, currency)} – {money(hi, currency)}</span>
      </figcaption>
      <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label={title}>
        <polyline points={steps.map((p) => p.join(',')).join(' ')} fill="none" stroke={color} strokeWidth="2.5" strokeLinejoin="round" />
        {series.map((e) => <circle key={e.key} cx={x(e)} cy={y(e)} r="4.5" fill={color} stroke="#fff" strokeWidth="2" />)}
      </svg>
    </figure>
  )
}

function Charts({ timeline }) {
  const supplier = timeline.filter((e) => e.kind === 'supplier' && e.status === 'OK' && e.price != null)
  const sent = timeline.filter((e) => e.kind === 'push' && e.status === 'SUCCESS')
  return (
    <div className="history-charts">
      <Chart title="Cena dostawcy" series={supplier} color="#2f6f58" currency={supplier[0]?.currency ?? 'PLN'} />
      <Chart title="Cena wysłana na Allegro" series={sent} color="#e8590c" currency={sent[0]?.currency ?? 'PLN'} />
    </div>
  )
}

function Entry({ e }) {
  const currency = e.currency ?? 'PLN'
  let text
  if (e.kind === 'stock' && e.action === 'END') {
    text = e.status === 'SUCCESS'
      ? <>Zakończono ofertę na Allegro: brakuje składnika zestawu</>
      : <>Nie udało się zakończyć oferty: {e.error}</>
  } else if (e.kind === 'stock' && e.action === 'ACTIVATE') {
    text = e.status === 'SUCCESS'
      ? <>Wznowiono ofertę na Allegro</>
      : <>Nie udało się wznowić oferty: {e.error}</>
  } else if (e.kind === 'stock') {
    text = e.status === 'SUCCESS'
      ? <>Wysłano stan na Allegro: {e.previousQuantity ?? '?'} → <strong>{e.quantity} szt.</strong></>
      : <>Nie udało się wysłać stanu {e.quantity} szt.: {e.error}</>
  } else if (e.kind === 'push') {
    text = e.status === 'SUCCESS'
      ? <>Wysłano na Allegro: {money(e.previous, currency)} → <strong>{money(e.price, currency)}</strong></>
      : <>Nie udało się wysłać {money(e.price, currency)}: {e.error}</>
  } else if (e.status === 'OK') {
    text = e.previous == null
      ? <>Dostawca: pierwszy odczyt <strong>{money(e.price, currency)}</strong></>
      : <>Dostawca zmienił cenę: {money(e.previous, currency)} → <strong>{money(e.price, currency)}</strong></>
  } else {
    text = <>Dostawca: oferta niedostępna</>
  }
  return (
    <li className={`history-entry history-${e.kind}${e.status === 'FAILED' ? ' history-failed' : ''}`}>
      <time dateTime={e.at}>{when(e.at)}</time>
      <span>{text}</span>
    </li>
  )
}

export default function PriceHistory({ row, onClose }) {
  const ref = useRef(null)
  const [timeline, setTimeline] = useState(null)
  const [error, setError] = useState('')

  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) dialog.showModal()
    Promise.all([
      row.supplierOfferId == null ? [] : call(`/api/supplier-offers/${row.supplierOfferId}/observations`),
      call(`/api/sales-offers/${row.salesOfferId}/price-pushes`),
      call(`/api/sales-offers/${row.salesOfferId}/stock-pushes`),
    ]).then(([observations, pushes, stockPushes]) => setTimeline(buildTimeline(observations, pushes, stockPushes)))
      .catch((e) => setError(e.message))
  }, [row.supplierOfferId, row.salesOfferId])

  return (
    <dialog ref={ref} className="rule-dialog" onClose={onClose} onCancel={onClose}>
      <header className="dialog-head">
        <div>
          <h3>Historia cen i stanów</h3>
          <p className="muted">{row.title}</p>
        </div>
        <button type="button" className="btn btn-quiet btn-icon" onClick={onClose} aria-label="Zamknij okno">✕</button>
      </header>
      {error && <Notice className="error" role="alert">{error}</Notice>}
      {!timeline && !error && <p className="muted">Ładowanie historii…</p>}
      {timeline && timeline.length === 0 && <p className="muted">Brak historii. Odśwież ofertę źródłową albo wyślij cenę lub stan na Allegro.</p>}
      {timeline && timeline.length > 0 && (
        <>
          <Charts timeline={timeline} />
          <ol className="history-list">
            {[...timeline].reverse().map((e) => <Entry key={e.key} e={e} />)}
          </ol>
        </>
      )}
    </dialog>
  )
}
