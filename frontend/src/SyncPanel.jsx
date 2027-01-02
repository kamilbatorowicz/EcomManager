import { useCallback, useEffect, useState } from 'react'
import Notice from './Notice.jsx'

async function call(path, options) {
  const response = await fetch(path, options)
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

const when = (iso) => (iso ? new Date(iso).toLocaleString('pl-PL', { dateStyle: 'short', timeStyle: 'medium' }) : '—')

const PREVIEW_RUNS = 3

function Switch({ checked, onChange, disabled, children }) {
  return (
    <label className="switch">
      <input type="checkbox" role="switch" checked={checked} disabled={disabled} onChange={(e) => onChange(e.target.checked)} />
      <span className="switch-track" aria-hidden="true"><span className="switch-thumb" /></span>
      <span>{children}</span>
    </label>
  )
}

/** Odstęp w sekundach zapisany jako „30 min” albo „45 s”. */
export function intervalLabel(seconds) {
  return seconds >= 60 && seconds % 60 === 0 ? `${seconds / 60} min` : `${seconds} s`
}

/** Synchronizacja w tle: odświeżanie ofert źródłowych i (opcjonalnie) wysyłka zmian do sklepów. */
export default function SyncPanel({ onRan }) {
  const [status, setStatus] = useState(null)
  const [runs, setRuns] = useState([])
  const [expanded, setExpanded] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState(null)
  const [amount, setAmount] = useState('')
  const [unit, setUnit] = useState('min')

  const load = useCallback(async () => {
    try {
      const [s, r] = await Promise.all([call('/api/sync'), call('/api/sync/executions')])
      setStatus(s)
      const whole = s.intervalSeconds >= 60 && s.intervalSeconds % 60 === 0
      setAmount(String(whole ? s.intervalSeconds / 60 : s.intervalSeconds))
      setUnit(whole ? 'min' : 's')
      setRuns(r)
    } catch (e) {
      setMessage({ ok: false, text: e.message })
    }
  }, [])

  useEffect(() => { load() }, [load])

  const save = async (patch) => {
    setMessage(null)
    try {
      setStatus(await call('/api/sync', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ enabled: status.enabled, autoPush: status.autoPush, ...patch }),
      }))
    } catch (e) {
      setMessage({ ok: false, text: e.message })
    }
  }

  const seconds = Number(amount) * (unit === 'min' ? 60 : 1)
  const valid = Number.isInteger(seconds) && seconds >= 10 && seconds <= 86400
  const unchanged = status != null && seconds === status.intervalSeconds

  const saveInterval = (event) => {
    event.preventDefault()
    if (valid) save({ intervalSeconds: seconds })
  }

  const run = async () => {
    setBusy(true)
    setMessage(null)
    try {
      const result = await call('/api/sync/run', { method: 'POST' })
      setMessage({ ok: !result.skipped && result.errors === 0, text: result.message })
      onRan?.()
    } catch (e) {
      setMessage({ ok: false, text: e.message })
    } finally {
      setBusy(false)
      load()
    }
  }

  if (!status) return null
  const visibleRuns = expanded ? runs : runs.slice(0, PREVIEW_RUNS)

  return (
    <section className="panel sync-panel" aria-labelledby="sync-title">
      <div className="sync-head">
        <div>
          <h3 id="sync-title">Synchronizacja w tle</h3>
          <p className="muted">Co {intervalLabel(status.intervalSeconds)} odświeża oferty źródłowe i przelicza ceny. Ostatni przebieg: {when(status.lastRunAt)}.</p>
        </div>
        <button type="button" className="btn" disabled={busy || status.running} onClick={run}>{busy || status.running ? 'Trwa synchronizacja…' : 'Uruchom teraz'}</button>
      </div>

      <div className="sync-switches">
        <Switch checked={status.enabled} onChange={(enabled) => save({ enabled })}>Włączona</Switch>
        <Switch checked={status.autoPush} onChange={(autoPush) => save({ autoPush })}>
          Wysyłaj zmiany do sklepów automatycznie
        </Switch>
      </div>

      {status.autoPush
        ? <Notice className="sync-warning" dismissible={false}>Zmienione ceny i stany będą wysyłane do sklepów bez potwierdzenia.</Notice>
        : <p className="muted sync-hint">Bez wysyłki: system tylko odświeża dane i przelicza ceny. Wysyłasz je sam przyciskiem „Zaktualizuj cenę”.</p>}

      <form className="sync-interval" onSubmit={saveInterval}>
        <div className="sync-interval-field">
          <label htmlFor="sync-interval-amount">Odstęp między przebiegami</label>
          <div className="sync-interval-controls">
            <input id="sync-interval-amount" type="number" min="1" inputMode="numeric" required value={amount}
              onChange={(e) => setAmount(e.target.value)} />
            <select aria-label="Jednostka odstępu" value={unit} onChange={(e) => setUnit(e.target.value)}>
              <option value="s">sekund</option>
              <option value="min">minut</option>
            </select>
            <button type="submit" className="btn" disabled={!valid || unchanged}>Zapisz</button>
          </div>
        </div>
        <p className="muted sync-interval-hint">
          {valid ? `Obecnie co ${intervalLabel(status.intervalSeconds)}.` : 'Wpisz wartość od 10 s do 24 h.'} Ustawienie obowiązuje do restartu.
        </p>
      </form>

      {message && <Notice className={message.ok ? 'success' : 'error'} role="status">{message.text}</Notice>}

      {runs.length > 0 && (
        <div className="sync-runs-block">
          <h4 className="sync-runs-title">Ostatnie przebiegi</h4>
          <ul className="sync-runs">
            {visibleRuns.map((r) => (
              <li key={r.id} className={r.status === 'FAILED' ? 'run-failed' : ''}>
                <time dateTime={r.startedAt}>{when(r.startedAt)}</time>
                <span>{r.status === 'RUNNING' ? 'Trwa…' : r.message}</span>
              </li>
            ))}
          </ul>
          {runs.length > PREVIEW_RUNS && (
            <button type="button" className="sync-more" aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>
              {expanded ? 'Pokaż mniej' : `Pokaż więcej (${runs.length - PREVIEW_RUNS})`}
            </button>
          )}
        </div>
      )}
    </section>
  )
}
