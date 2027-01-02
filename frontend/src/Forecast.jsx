import { Fragment, useEffect, useState } from 'react'
import Notice from './Notice.jsx'
import NotificationsPanel from './NotificationsPanel.jsx'

async function call(path, options) {
  const response = await fetch(path, options)
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

const number = (value, digits = 1) =>
  value == null ? '—' : Number(value).toLocaleString('pl-PL', { minimumFractionDigits: 0, maximumFractionDigits: digits })

// Poziom ryzyka: etykieta i ton chipa (te same tony co statusy ofert, plus czerwony).
const RISKS = {
  OUT: ['Brak zapasu', 'bad', 0],
  HIGH: ['Wysokie', 'bad', 1],
  MEDIUM: ['Średnie', 'wait', 2],
  LOW: ['Niskie', 'ok', 3],
  UNKNOWN: ['Brak danych', 'off', 4],
}

function RiskChip({ risk }) {
  const [label, tone] = RISKS[risk] ?? RISKS.UNKNOWN
  return <span className={`status status-${tone}`}>{label}</span>
}

/** Linia stanu u dostawcy z odczytów (ostatni odczyt z każdego dnia); oś pionowa zaczyna się od zera. */
function StockLine({ points }) {
  if (!points?.length) return <span className="muted">—</span>
  const width = 120
  const height = 28
  const pad = 3
  const values = points.map((p) => p.quantity)
  const max = Math.max(...values, 1)
  const t0 = new Date(points[0].day).getTime()
  const span = new Date(points[points.length - 1].day).getTime() - t0
  const x = (p) => (span === 0 ? width - pad : pad + ((new Date(p.day).getTime() - t0) / span) * (width - 2 * pad))
  const y = (v) => height - pad - (v / max) * (height - 2 * pad)
  const path = points.map((p, i) => `${i === 0 ? 'M' : 'L'}${x(p).toFixed(1)} ${y(p.quantity).toFixed(1)}`).join(' ')
  const last = points[points.length - 1]
  return (
    <svg className="stockline" width={width} height={height} role="img"
      aria-label={`Stan u dostawcy z ${points.length} dni: od ${values[0]} do ${last.quantity} szt.`}>
      {points.length > 1 && <path d={path} className="stockline-path" fill="none" />}
      <circle cx={x(last)} cy={y(last.quantity)} r="2.5" className="stockline-dot" />
    </svg>
  )
}

/** Pasek "na ile dni starczy zapasu": znacznik pokazuje próg wysokiego ryzyka. */
function Runway({ days, riskDays, risk }) {
  if (days == null) return <span className="muted">{risk === 'UNKNOWN' ? '—' : 'bez limitu'}</span>
  const scale = riskDays * 3
  const percent = Math.min(100, (days / scale) * 100)
  return (
    <div className="runway-cell">
      <span className="runway-value">{number(days)} dni</span>
      <div className={`runway runway-${String(risk).toLowerCase()}`} aria-hidden="true">
        <div className="runway-fill" style={{ width: `${percent}%` }} />
        <div className="runway-mark" style={{ left: `${(riskDays / scale) * 100}%` }} title={`Próg wysokiego ryzyka: ${riskDays} dni`} />
      </div>
    </div>
  )
}

export default function Forecast() {
  const [data, setData] = useState(null)
  const [loading, setLoading] = useState(false)
  const [busy, setBusy] = useState('')
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  const [showGenerator, setShowGenerator] = useState(false)
  const [generator, setGenerator] = useState({ days: '60', base: '5', trend: '0' })
  const [backtests, setBacktests] = useState({})
  const [openRow, setOpenRow] = useState(null)

  const load = async () => {
    setLoading(true)
    try {
      setData(await call('/api/forecast'))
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
      setNotice(typeof message === 'function' ? message(result) : message)
      setBacktests({})
      setOpenRow(null)
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy('')
      await load()
    }
  }

  const importSales = () => run('import', () => call('/api/forecast/import', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ days: 30 }),
  }), (r) => `Pobrano ${r.lines} pozycji sprzedaży dla ${r.offers} ofert (30 dni). Wygenerowane wcześniej dni zastąpiły prawdziwe dane.${r.problems?.length ? ` Nie udało się pobrać: ${r.problems.join('; ')}.` : ''}`)

  const generatorValid = Number(generator.days) >= 1 && Number(generator.days) <= 365
    && generator.base !== '' && Number(generator.base) >= 0 && generator.trend !== '' && Number(generator.trend) >= -90 && Number(generator.trend) <= 500

  const generate = () => run('generate', () => call('/api/forecast/generate', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ days: Number(generator.days), baseUnitsPerDay: Number(generator.base), trendPercent: Number(generator.trend) }),
  }), (r) => `Wygenerowano dane testowe dla ${r.offers} ofert (${r.rows} dni${r.skipped ? `, pominięto ${r.skipped} dni z prawdziwą sprzedażą` : ''}).`)

  const toggleRow = async (forecast) => {
    const id = forecast.supplierOfferId
    if (openRow === id) {
      setOpenRow(null)
      return
    }
    setOpenRow(id)
    if (forecast.salesHistoryDays > 0 && !backtests[id]) {
      try {
        const result = await call(`/api/forecast/${id}/backtest`)
        setBacktests((current) => ({ ...current, [id]: result }))
      } catch (e) {
        setError(e.message)
      }
    }
  }

  const rows = [...(data?.forecasts ?? [])].sort((a, b) => {
    const byRisk = (RISKS[a.risk]?.[2] ?? 9) - (RISKS[b.risk]?.[2] ?? 9)
    if (byRisk !== 0) return byRisk
    return (a.daysToStockout ?? Infinity) - (b.daysToStockout ?? Infinity)
  })
  const counts = rows.reduce((acc, f) => ({ ...acc, [f.risk]: (acc[f.risk] ?? 0) + 1 }), {})
  const riskDays = data?.settings?.riskDays ?? 7

  return (
    <>
    <section className="panel" aria-labelledby="forecast-title">
      <header className="tile-head">
        <div>
          <h3 id="forecast-title">Prognoza zapasów u dostawcy</h3>
          <p className="muted">
            Na ile dni starczy towaru u dostawcy. Liczymy dwa tempa z ostatnich {data?.settings?.windowDays ?? 14} dni: spadek stanu z odczytów (uwzględnia wszystkich kupujących) i Twoją sprzedaż z powiązanych ofert (średnia ważona, najnowsze dni liczą się najbardziej). O ryzyku decyduje szybsze z nich.
          </p>
        </div>
        <div className="forecast-actions">
          <button type="button" className="btn" onClick={importSales} disabled={!!busy}>
            {busy === 'import' ? 'Pobieranie…' : 'Pobierz sprzedaż'}
          </button>
          {data?.generatorEnabled && (
            <button type="button" className="btn" aria-expanded={showGenerator} onClick={() => setShowGenerator((v) => !v)}>Dane testowe</button>
          )}
          <button type="button" className="btn" onClick={load} disabled={loading || !!busy}>{loading ? 'Odświeżanie…' : 'Odśwież'}</button>
        </div>
      </header>

      {showGenerator && data?.generatorEnabled && (
        <fieldset className="composer generator">
          <legend>Dane testowe sprzedaży</legend>
          <p className="muted">Sandbox nie ma prawdziwych zamówień, więc ten generator tworzy historię z lekkim trendem i niższą sprzedażą w weekendy. Dni z prawdziwym importem nie są nadpisywane.</p>
          <div className="generator-fields">
            <label className="field-inline">Dni wstecz
              <input type="number" min="1" max="365" className="qty" value={generator.days} onChange={(e) => setGenerator({ ...generator, days: e.target.value })} />
            </label>
            <label className="field-inline">Sztuk dziennie
              <input type="number" min="0" step="0.5" className="qty" value={generator.base} onChange={(e) => setGenerator({ ...generator, base: e.target.value })} />
            </label>
            <label className="field-inline">Trend (%)
              <input type="number" min="-90" max="500" className="qty" value={generator.trend} onChange={(e) => setGenerator({ ...generator, trend: e.target.value })} />
            </label>
            <button type="button" className="btn btn-wide" disabled={!generatorValid || !!busy} onClick={generate}>
              {busy === 'generate' ? 'Generowanie…' : 'Wygeneruj dla wszystkich ofert'}
            </button>
          </div>
        </fieldset>
      )}

      {notice && <Notice role="status">{notice}</Notice>}
      {error && <Notice className="error" role="alert">{error}</Notice>}
      {loading && !data && <p className="muted">Liczenie prognoz…</p>}

      {data && rows.length > 0 && (
        <div className="risk-summary" aria-label="Podsumowanie ryzyka braków">
          {['OUT', 'HIGH', 'MEDIUM', 'LOW', 'UNKNOWN'].filter((r) => counts[r]).map((r) => (
            <span key={r} className="fx-chip">{RISKS[r][0]} <strong>{counts[r]}</strong></span>
          ))}
        </div>
      )}

      {data && (rows.length === 0 ? (
        <p className="muted">Brak ofert źródłowych. Dodaj ofertę dostawcy w zakładce „Oferty źródłowe”.</p>
      ) : (
        <div className="table-wrap">
          <table className="stack forecast-table">
            <thead>
              <tr>
                <th>Oferta źródłowa</th>
                <th className="num">Zapas</th>
                <th>Stan w czasie</th>
                <th>Tempo dziennie</th>
                <th>Starczy na</th>
                <th aria-label="Akcje" />
              </tr>
            </thead>
            <tbody>
              {rows.map((f) => {
                const expandable = f.linked.length > 0
                return (
                  <Fragment key={f.supplierOfferId}>
                    <tr>
                      <td>
                        <div className="cell-title">{f.title ?? f.externalId}</div>
                        <div className="mono muted">{f.externalId}</div>
                        {f.message && <div className="forecast-note">{f.message}</div>}
                      </td>
                      <td className="num" data-label="Zapas">
                        <span>{f.stock == null ? '—' : `${number(f.stock, 0)} szt.`}</span>
                        {f.reserved > 0 && <div className="muted estimate">w tym zarezerwowane: {number(f.reserved, 0)}</div>}
                      </td>
                      <td data-label="Stan w czasie"><StockLine points={f.stockHistory} /></td>
                      <td data-label="Tempo dziennie">
                        <dl className="rates">
                          <dt title={f.supplierRate != null ? `Spadek stanu u dostawcy, obserwacja ${number(f.supplierObservedDays, 0)} dni` : 'Spadek stanu u dostawcy'}>u dostawcy</dt>
                          <dd>{f.supplierRate == null ? '—' : `${number(f.supplierRate, 2)} szt.`}</dd>
                          <dt title="Twoja sprzedaż z powiązanych ofert">Twoja</dt>
                          <dd>{f.ownRate == null ? '—' : `${number(f.ownRate, 2)} szt.`}</dd>
                        </dl>
                      </td>
                      <td data-label="Starczy na">
                        <Runway days={f.status === 'OK' ? f.daysToStockout : null} riskDays={riskDays} risk={f.risk} />
                        {f.status === 'OK' && f.driver && <div className="muted estimate">{f.driver === 'SUPPLIER' ? 'wg spadku u dostawcy' : 'wg Twojej sprzedaży'}</div>}
                        <div className="risk-line"><RiskChip risk={f.risk} /></div>
                      </td>
                      <td>
                        {expandable && (
                          <button type="button" className="btn btn-quiet" aria-expanded={openRow === f.supplierOfferId} onClick={() => toggleRow(f)}>
                            Szczegóły
                          </button>
                        )}
                      </td>
                    </tr>
                    {openRow === f.supplierOfferId && (
                      <tr>
                        <td colSpan={6}>
                          <SourceDetail forecast={f} backtest={backtests[f.supplierOfferId]} />
                        </td>
                      </tr>
                    )}
                  </Fragment>
                )
              })}
            </tbody>
          </table>
        </div>
      ))}
    </section>
    <NotificationsPanel />
    </>
  )
}

/** Rozwinięcie wiersza: które oferty własne zasilają to źródło i trafność prognozy ich sprzedaży. */
function SourceDetail({ forecast, backtest }) {
  return (
    <div className="backtest">
      <p>Oferty własne korzystające z tego źródła. Sprzedaż jest przeliczona na sztuki źródła (zestaw razy liczba sztuk w zestawie).</p>
      <ul className="linked-list">
        {forecast.linked.map((l) => (
          <li key={l.salesOfferId}>
            <span className="cell-title">{l.title ?? l.externalId}</span>
            <span className="mono muted"> {l.externalId}{l.bundle ? ` · zestaw, ${l.quantityPerSale} szt. źródła w zestawie` : ''}</span>
            <span> {l.dailyRate == null ? ' — brak historii sprzedaży' : ` — ${number(l.dailyRate, 2)} szt. dziennie (${number(l.unitsPerDay, 2)} szt. źródła)`}</span>
          </li>
        ))}
      </ul>
      {forecast.salesHistoryDays > 0 && <BacktestDetail result={backtest} />}
    </div>
  )
}

function BacktestDetail({ result }) {
  if (!result) return <p className="muted">Sprawdzanie trafności prognozy sprzedaży…</p>
  const { backtest, windowDays, historyDays } = result
  if (backtest.samples === 0) {
    return <p className="muted">Za mało historii ({historyDays} dni), żeby sprawdzić trafność. Potrzeba więcej niż {windowDays} dni.</p>
  }
  const better = result.improvementPercent
  return (
    <div>
      <p>
        Trafność prognozy Twojej sprzedaży: dla każdego dnia z historii prognoza powstała wyłącznie z dni wcześniejszych (bez zaglądania w przyszłość), a potem porównano ją ze sprzedażą, która faktycznie się zdarzyła. Próba: {backtest.samples} dni.
      </p>
      <dl>
        <dt>Średni błąd WMA</dt><dd>{number(backtest.maeWma, 2)} szt. dziennie</dd>
        <dt>Średni błąd zwykłej średniej</dt><dd>{number(backtest.maeSma, 2)} szt. dziennie</dd>
        <dt>Różnica</dt>
        <dd>{better > 0 ? `WMA myli się o ${number(better, 0)}% mniej` : better < 0 ? `WMA myli się o ${number(-better, 0)}% więcej` : 'bez różnicy'}</dd>
      </dl>
    </div>
  )
}
