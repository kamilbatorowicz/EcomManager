import { Fragment, useEffect, useState } from 'react'
import Notice from './Notice.jsx'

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

/** Słupki sprzedaży z ostatnich dni; wysokość względem największego dnia. */
function Sparkline({ values }) {
  if (!values?.length) return <span className="muted">—</span>
  const max = Math.max(...values, 1)
  const width = 3
  const gap = 1
  const height = 22
  return (
    <svg className="sparkline" width={values.length * (width + gap)} height={height} role="img"
      aria-label={`Sprzedaż z ostatnich ${values.length} dni, łącznie ${values.reduce((a, b) => a + b, 0)} szt.`}>
      {values.map((v, i) => {
        const h = v === 0 ? 1 : Math.max(2, Math.round((v / max) * height))
        return <rect key={i} x={i * (width + gap)} y={height - h} width={width} height={h} rx="1" className={v === 0 ? 'spark-zero' : 'spark-bar'} />
      })}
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
  const [openBacktest, setOpenBacktest] = useState(null)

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
      setOpenBacktest(null)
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
  }), (r) => `Pobrano ${r.lines} pozycji sprzedaży z Allegro dla ${r.offers} ofert (30 dni). Wygenerowane wcześniej dni zastąpiły prawdziwe dane.`)

  const generatorValid = Number(generator.days) >= 1 && Number(generator.days) <= 365
    && generator.base !== '' && Number(generator.base) >= 0 && generator.trend !== '' && Number(generator.trend) >= -90 && Number(generator.trend) <= 500

  const generate = () => run('generate', () => call('/api/forecast/generate', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ days: Number(generator.days), baseUnitsPerDay: Number(generator.base), trendPercent: Number(generator.trend) }),
  }), (r) => `Wygenerowano dane testowe dla ${r.offers} ofert (${r.rows} dni${r.skipped ? `, pominięto ${r.skipped} dni z prawdziwą sprzedażą` : ''}).`)

  const toggleBacktest = async (id) => {
    if (openBacktest === id) {
      setOpenBacktest(null)
      return
    }
    setOpenBacktest(id)
    if (!backtests[id]) {
      try {
        const result = await call(`/api/forecast/${id}/backtest`)
        setBacktests((current) => ({ ...current, [id]: result }))
      } catch (e) {
        setError(e.message)
        setOpenBacktest(null)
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
    <section className="panel" aria-labelledby="forecast-title">
      <header className="tile-head">
        <div>
          <h3 id="forecast-title">Prognozy sprzedaży</h3>
          <p className="muted">
            Na ile dni starczy zapasu przy dotychczasowej sprzedaży. Dzienna sprzedaż to średnia ważona z ostatnich {data?.settings?.windowDays ?? 14} dni, najnowsze dni liczą się najbardziej.
          </p>
        </div>
        <div className="forecast-actions">
          <button type="button" className="btn" onClick={importSales} disabled={!!busy}>
            {busy === 'import' ? 'Pobieranie…' : 'Pobierz sprzedaż z Allegro'}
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
        <p className="muted">Brak ofert do prognozy. Powiąż ofertę z Allegro z ofertą źródłową w zakładce „Moje oferty”.</p>
      ) : (
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Oferta</th>
                <th className="num">Sprzedaż dziennie</th>
                <th>Ostatnie dni</th>
                <th className="num">Zapas</th>
                <th>Starczy na</th>
                <th>Ryzyko braków</th>
                <th aria-label="Akcje" />
              </tr>
            </thead>
            <tbody>
              {rows.map((f) => (
                <Fragment key={f.salesOfferId}>
                  <tr>
                    <td>
                      <div className="cell-title">{f.title ?? f.externalId}</div>
                      <div className="mono muted">{f.externalId}{f.bundle ? ' · zestaw' : ''}</div>
                      {f.message && <div className="forecast-note">{f.message}</div>}
                    </td>
                    <td className="num">{f.dailyRate == null ? '—' : `${number(f.dailyRate, 2)} szt.`}</td>
                    <td><Sparkline values={f.recent} /></td>
                    <td className="num">
                      {f.stock == null ? '—' : `${number(f.stock, 0)} szt.`}
                      {f.stock != null && f.estimated && <div className="muted estimate" title="Zapas u dostawcy, nie w magazynie. To szacunek.">szacunkowy</div>}
                    </td>
                    <td><Runway days={f.status === 'OK' ? f.daysToStockout : null} riskDays={riskDays} risk={f.risk} /></td>
                    <td><RiskChip risk={f.risk} /></td>
                    <td>
                      {f.historyDays > 0 && (
                        <button type="button" className="btn btn-quiet" aria-expanded={openBacktest === f.salesOfferId} onClick={() => toggleBacktest(f.salesOfferId)}>
                          Trafność
                        </button>
                      )}
                    </td>
                  </tr>
                  {openBacktest === f.salesOfferId && (
                    <tr>
                      <td colSpan={7}>
                        <BacktestDetail result={backtests[f.salesOfferId]} />
                      </td>
                    </tr>
                  )}
                </Fragment>
              ))}
            </tbody>
          </table>
        </div>
      ))}
    </section>
  )
}

function BacktestDetail({ result }) {
  if (!result) return <p className="muted">Sprawdzanie trafności…</p>
  const { backtest, windowDays, historyDays } = result
  if (backtest.samples === 0) {
    return <p className="muted">Za mało historii ({historyDays} dni), żeby sprawdzić trafność. Potrzeba więcej niż {windowDays} dni.</p>
  }
  const better = result.improvementPercent
  return (
    <div className="backtest">
      <p>
        Dla każdego dnia z historii prognoza powstała wyłącznie z dni wcześniejszych (bez zaglądania w przyszłość), a potem porównano ją ze sprzedażą, która faktycznie się zdarzyła. Próba: {backtest.samples} dni.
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
