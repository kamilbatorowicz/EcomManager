import { useCallback, useEffect, useState } from 'react'
import Notice from './Notice.jsx'

async function call(path, options) {
  const response = await fetch(path, options)
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

const when = (iso) => (iso ? new Date(iso).toLocaleString('pl-PL', { dateStyle: 'short', timeStyle: 'medium' }) : '—')

function Switch({ checked, onChange, disabled, children }) {
  return (
    <label className="switch">
      <input type="checkbox" role="switch" checked={checked} disabled={disabled} onChange={(e) => onChange(e.target.checked)} />
      <span className="switch-track" aria-hidden="true"><span className="switch-thumb" /></span>
      <span>{children}</span>
    </label>
  )
}

/** Synchronizacja w tle: odświeżanie ofert źródłowych i (opcjonalnie) wysyłka zmian na Allegro. */
export default function SyncPanel({ onRan }) {
  const [status, setStatus] = useState(null)
  const [runs, setRuns] = useState([])
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState(null)

  const load = useCallback(async () => {
    try {
      const [s, r] = await Promise.all([call('/api/sync'), call('/api/sync/executions')])
      setStatus(s)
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
  return (
    <section className="sync-panel" aria-labelledby="sync-title">
      <div className="sync-head">
        <div>
          <h3 id="sync-title">Synchronizacja w tle</h3>
          <p className="muted">Co {status.intervalMinutes} min odświeża oferty źródłowe i przelicza ceny. Ostatni przebieg: {when(status.lastRunAt)}.</p>
        </div>
        <button type="button" className="btn" disabled={busy || status.running} onClick={run}>{busy || status.running ? 'Trwa synchronizacja…' : 'Uruchom teraz'}</button>
      </div>
      <div className="sync-switches">
        <Switch checked={status.enabled} onChange={(enabled) => save({ enabled })}>Włączona</Switch>
        <Switch checked={status.autoPush} onChange={(autoPush) => save({ autoPush })}>
          Wysyłaj zmiany na Allegro automatycznie
        </Switch>
      </div>
      {status.autoPush
        ? <Notice className="sync-warning" dismissible={false}>Zmienione ceny i stany będą wysyłane na Allegro bez potwierdzenia.</Notice>
        : <p className="muted sync-hint">Bez wysyłki: system tylko odświeża dane i przelicza ceny. Wysyłasz je sam przyciskiem „Zaktualizuj cenę”.</p>}
      {message && <Notice className={message.ok ? 'success' : 'error'} role="status">{message.text}</Notice>}
      {runs.length > 0 && (
        <ul className="sync-runs">
          {runs.slice(0, 5).map((r) => (
            <li key={r.id} className={r.status === 'FAILED' ? 'run-failed' : ''}>
              <time dateTime={r.startedAt}>{when(r.startedAt)}</time>
              <span>{r.status === 'RUNNING' ? 'Trwa…' : r.message}</span>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
