import { useCallback, useEffect, useState } from 'react'
import Notice from './Notice.jsx'

async function call(path, options) {
  const response = await fetch(path, options)
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

const when = (iso) =>
  iso ? new Date(iso).toLocaleString('pl-PL', { dateStyle: 'short', timeStyle: 'short' }) : '—'

const LEVELS = { OUT: 'brak towaru', LOW: 'niski stan' }

/** Powiadomienia e-mail o niskim stanie u dostawcy: stan kanału, wiadomość próbna i otwarte alerty. */
export default function NotificationsPanel() {
  const [data, setData] = useState(null)
  const [busy, setBusy] = useState('')
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  const [units, setUnits] = useState('')
  const [days, setDays] = useState('')
  const [saved, setSaved] = useState(null)

  const load = useCallback(async () => {
    try {
      const result = await call('/api/notifications')
      setData(result)
      setUnits(String(result.lowStockUnits))
      setDays(String(result.riskDays))
    } catch (e) {
      setError(e.message)
    }
  }, [])

  useEffect(() => { load() }, [load])

  async function run(kind, path, done) {
    setBusy(kind)
    setNotice('')
    setError('')
    try {
      const result = await call(path, { method: 'POST' })
      setNotice(done(result))
      await load()
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy('')
    }
  }

  const unitsValid = /^\d+$/.test(units) && Number(units) <= 100000
  const daysValid = /^\d+$/.test(days) && Number(days) >= 1 && Number(days) <= 365
  const unchanged = data && Number(units) === data.lowStockUnits && Number(days) === data.riskDays

  async function saveThresholds(event) {
    event.preventDefault()
    setBusy('save')
    setSaved(null)
    try {
      await call('/api/notifications/settings', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ lowStockUnits: Number(units), riskDays: Number(days) }),
      })
      setSaved({ ok: true, text: 'Zapisano. Progi obowiązują od najbliższej synchronizacji i dla prognoz.' })
      await load()
    } catch (e) {
      setSaved({ ok: false, text: e.message })
    } finally {
      setBusy('')
    }
  }

  const enabled = data?.enabled
  return (
    <section className="panel" aria-labelledby="notify-title">
      <header className="tile-head">
        <div>
          <h3 id="notify-title">Powiadomienia e-mail</h3>
          <p className="muted">
            Po każdej synchronizacji dostajesz jeden mail, gdy prognoza pokazuje wysokie ryzyko braku (zapas u dostawcy na nie więcej niż ustawiona liczba dni) albo towaru zabrakło. Rezerwacje są odjęte od stanu. Ten sam alert wysyłamy raz, kolejny po uzupełnieniu zapasu i ponownym spadku.
          </p>
        </div>
        <div className="forecast-actions">
          <button type="button" className="btn" disabled={!enabled || !!busy}
            onClick={() => run('test', '/api/notifications/test', (r) => r.message)}>
            {busy === 'test' ? 'Wysyłanie…' : 'Wyślij wiadomość próbną'}
          </button>
          <button type="button" className="btn" disabled={!enabled || !!busy}
            onClick={() => run('check', '/api/notifications/check', (r) => (r.sent > 0 ? `Wysłano powiadomienie (${r.sent}).` : 'Nie ma nowych alertów do wysłania.'))}>
            {busy === 'check' ? 'Sprawdzanie…' : 'Sprawdź teraz'}
          </button>
        </div>
      </header>
      {data && (
        <p>
          {enabled
            ? <>Włączone, odbiorca: <span className="mono">{data.recipient}</span>.</>
            : <>Wyłączone. {data.disabledReason} Ustawienia wpisz w pliku <span className="mono">.env</span> i uruchom backend ponownie.</>}
        </p>
      )}
      {data && (
        <form className="sync-interval" onSubmit={saveThresholds}>
          <div className="notify-thresholds">
            <div className="sync-interval-field">
              <label htmlFor="notify-days">Alert, gdy zapasu starczy na (dni)</label>
              <div className="sync-interval-controls">
                <input id="notify-days" type="number" min="1" max="365" inputMode="numeric" required value={days}
                  onChange={(e) => setDays(e.target.value)} />
              </div>
            </div>
            <div className="sync-interval-field">
              <label htmlFor="notify-units">Albo gdy zostanie nie więcej niż (szt.)</label>
              <div className="sync-interval-controls">
                <input id="notify-units" type="number" min="0" max="100000" inputMode="numeric" required value={units}
                  onChange={(e) => setUnits(e.target.value)} />
                <button type="submit" className="btn" disabled={!unitsValid || !daysValid || unchanged || busy === 'save'}>Zapisz</button>
              </div>
            </div>
          </div>
          <p className="muted sync-interval-hint">
            Liczba dni to też próg wysokiego ryzyka w zakładce Prognozy (średnie ryzyko: do dwukrotności). W sztukach wpisz 0, aby wyłączyć ten próg.
          </p>
          {saved && <Notice className={saved.ok ? 'success' : 'error'} role="status">{saved.text}</Notice>}
        </form>
      )}
      {notice && <Notice role="status">{notice}</Notice>}
      {error && <Notice className="error" role="alert">{error}</Notice>}
      {data && data.open.length > 0 && (
        <ul className="linked-list" aria-label="Otwarte alerty">
          {data.open.map((a) => (
            <li key={a.id}>
              <span className="cell-title">{a.title ?? a.externalId}</span>
              <span> — {LEVELS[a.level]}, dostępne {a.stock} szt., od {when(a.detectedAt)}. </span>
              <span className="muted">
                {a.lastError ? `Nie wysłano: ${a.lastError}` : a.notifiedAt ? `Powiadomiono ${when(a.notifiedAt)}.` : 'Czeka na wysyłkę.'}
              </span>
            </li>
          ))}
        </ul>
      )}
      {data && data.open.length === 0 && <p className="muted">Brak otwartych alertów: zapas u dostawców jest w normie.</p>}
    </section>
  )
}
