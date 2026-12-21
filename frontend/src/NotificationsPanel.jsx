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

  const load = useCallback(async () => {
    try {
      setData(await call('/api/notifications'))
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

  const enabled = data?.enabled
  return (
    <section className="panel" aria-labelledby="notify-title">
      <header className="tile-head">
        <div>
          <h3 id="notify-title">Powiadomienia e-mail</h3>
          <p className="muted">
            Po każdej synchronizacji dostajesz jeden mail, gdy prognoza pokazuje wysokie ryzyko braku (zapas u dostawcy na nie więcej niż tyle dni, ile ustawiono jako próg ryzyka w prognozach) albo towaru zabrakło. Rezerwacje są odjęte od stanu. Ten sam alert wysyłamy raz, kolejny po uzupełnieniu zapasu i ponownym spadku.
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
