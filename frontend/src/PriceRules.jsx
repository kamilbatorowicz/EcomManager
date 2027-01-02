import { useCallback, useEffect, useRef, useState } from 'react'
import Notice from './Notice.jsx'
import { PlatformFilter, PlatformTag } from './PlatformFilter.jsx'
import { platformOf } from './platforms.js'
import { money } from './format.js'
import PriceHistory from './PriceHistory.jsx'
import SyncPanel from './SyncPanel.jsx'

const PAGE_SIZE = 20

async function call(path, options) {
  const response = await fetch(path, options)
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

const send = (method, payload) => ({
  method,
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify(payload),
})

const num = (text) => {
  const value = String(text ?? '').trim().replace(',', '.')
  return value === '' || Number.isNaN(Number(value)) ? null : Number(value)
}


const percent = (rate) => (rate == null ? '—' : `${(Number(rate) * 100).toLocaleString('pl-PL', { maximumFractionDigits: 2 })}%`)

const fxRate = (rate) => Number(rate).toLocaleString('pl-PL', { minimumFractionDigits: 4, maximumFractionDigits: 4 })
const day = (iso) => new Date(`${iso}T00:00:00`).toLocaleDateString('pl-PL')

/** Kursy NBP używane do przeliczania cen dostawców w obcych walutach. */
function FxRates({ onRefreshed }) {
  const [rates, setRates] = useState(null)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState(null)

  const load = useCallback(() => call('/api/fx-rates').then(setRates).catch(() => setRates([])), [])
  useEffect(() => { load() }, [load])

  const refresh = async () => {
    setBusy(true)
    setMessage(null)
    try {
      const result = await call('/api/fx-rates/refresh', { method: 'POST' })
      setRates(result.rates)
      setMessage(result.errors.length > 0 ? { ok: false, text: result.errors.join(' ') } : { ok: true, text: 'Kursy zostały odświeżone.' })
      onRefreshed?.()
    } catch (e) {
      setMessage({ ok: false, text: e.message })
    } finally {
      setBusy(false)
    }
  }

  return (
    <article className="panel">
      <header className="tile-head">
        <div>
          <h3>Kursy NBP</h3>
          <p className="muted">Średnie kursy z tabeli A NBP. Służą do przeliczania cen dostawców w obcych walutach na złotówki.</p>
        </div>
        <button type="button" className="btn" disabled={busy} onClick={refresh}>{busy ? 'Pobieranie…' : 'Odśwież kursy'}</button>
      </header>
      <div className="fx-rates">
        {rates === null ? <span className="muted">Ładowanie…</span> : rates.length === 0
          ? <span className="muted">Brak kursów. Ceny dostawców w obcych walutach nie będą przeliczane.</span>
          : rates.map((r) => (
            <span key={r.currency} className={r.stale ? 'fx-chip fx-stale' : 'fx-chip'} title={r.stale ? 'Kurs jest za stary, więc ceny w tej walucie nie są przeliczane.' : 'Kurs średni NBP'}>
              {r.currency} {fxRate(r.rate)} <small>{day(r.effectiveDate)}</small>
            </span>
          ))}
      </div>
      {message && <Notice className={message.ok ? 'success fx-message' : 'error fx-message'} role="status">{message.text}</Notice>}
    </article>
  )
}

const roundingLabel = { NONE: 'Do grosza (w górę)', X_99: 'Do ,99 (w górę)' }

const toForm = (s) => ({
  margin: s?.marginPercent == null ? '' : String(s.marginPercent),
  commission: s?.commissionPercent == null ? '' : String(s.commissionPercent),
  costs: s?.additionalCosts == null ? '' : String(s.additionalCosts),
  floor: s?.floorPrice == null ? '' : String(s.floorPrice),
  rounding: s?.rounding ?? '',
})

const toBody = (f) => ({
  marginPercent: num(f.margin),
  commissionPercent: num(f.commission),
  additionalCosts: num(f.costs),
  floorPrice: num(f.floor),
  rounding: f.rounding || null,
})

function Breakdown({ overview, currency, showCurrent = true }) {
  const c = overview?.calculation
  if (!overview) return null
  if (overview.calculationError) return <Notice className="error" dismissible={false}>{overview.calculationError}</Notice>
  if (!c) return null
  return (
    <>
      <p className="rule-price">{money(c.price, currency)}<span> wyliczona cena sprzedaży</span></p>
      <dl>
        {overview.fx && (<><dt>Cena u dostawcy</dt><dd>{money(overview.fx.originalPrice, overview.fx.currency)} × {fxRate(overview.fx.rate)}</dd></>)}
        <dt>Cena zakupu (dostawca)</dt><dd>{money(c.purchasePrice, currency)}</dd>
        <dt>Koszty dodatkowe</dt><dd>{money(c.additionalCosts, currency)}</dd>
        <dt>Koszt razem</dt><dd>{money(c.cost, currency)}</dd>
        <dt>Prowizja ({percent(c.commissionRate)})</dt><dd>{money(c.commissionAmount, currency)}</dd>
        <dt>Zysk</dt><dd>{money(c.profit, currency)} ({percent(c.effectiveMarginRate)})</dd>
        {Number(c.discountRate) > 0 && (<><dt>Rabat zestawu</dt><dd>{percent(c.discountRate)}{c.discountLimited && ' (ograniczony do progu opłacalności)'}</dd></>)}
        {c.floorApplied && (<><dt>Cena minimalna</dt><dd>zastosowana ({money(c.floorPrice, currency)})</dd></>)}
        {showCurrent && (<><dt>Teraz w Twojej ofercie</dt><dd>{money(overview.currentPrice, currency)}</dd></>)}
      </dl>
    </>
  )
}

function DefaultsForm({ defaults, onSaved }) {
  const [form, setForm] = useState(toForm(defaults))
  const [sample, setSample] = useState('100')
  const [preview, setPreview] = useState(null)
  const [saving, setSaving] = useState(false)
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')

  useEffect(() => {
    setForm({ ...toForm(defaults), rounding: defaults?.rounding ?? 'X_99' })
  }, [defaults])

  const payload = (f) => ({ ...toBody(f), additionalCosts: 0, floorPrice: null, rounding: f.rounding || 'X_99' })

  // Podgląd wyliczenia na przykładowej cenie zakupu (bez zapisu).
  useEffect(() => {
    const timer = setTimeout(() => {
      call('/api/price-defaults/preview', send('POST', { ...payload(form), purchasePrice: num(sample) }))
        .then((data) => { setPreview({ calculation: data.calculation, calculationError: data.calculationError }); setError('') })
        .catch((e) => { setPreview(null); setError(e.message) })
    }, 300)
    return () => clearTimeout(timer)
  }, [form, sample])

  const set = (key) => (e) => { setNotice(''); setForm({ ...form, [key]: e.target.value }) }

  const save = async () => {
    setSaving(true)
    setError('')
    setNotice('')
    try {
      await call('/api/price-defaults', send('PUT', payload(form)))
      setNotice('Ustawienia domyślne zostały zapisane.')
      await onSaved()
    } catch (e) {
      setError(e.message)
    } finally {
      setSaving(false)
    }
  }

  return (
    <article className="panel">
      <header className="rule-head">
        <h3>Ustawienia domyślne</h3>
        <p className="muted">Dotyczą wszystkich produktów, które nie mają własnych ustawień.</p>
      </header>
      <div className="rule-body">
        <div className="rule-form">
          <div className="field-pair">
            <label>Marża (%)<input inputMode="decimal" value={form.margin} onChange={set('margin')} placeholder="np. 20" /></label>
            <label>Prowizja kanału (%)<input inputMode="decimal" value={form.commission} onChange={set('commission')} placeholder="np. 10" /></label>
          </div>
          <label>Zaokrąglenie
            <select value={form.rounding || 'X_99'} onChange={set('rounding')}>
              <option value="NONE">{roundingLabel.NONE}</option>
              <option value="X_99">{roundingLabel.X_99}</option>
            </select>
          </label>
          <p className="field-hint">Koszty dodatkowe i cenę minimalną ustawiasz osobno dla każdego produktu.</p>
          <div className="rule-actions">
            <button type="button" className="btn btn-primary" disabled={saving} onClick={save}>{saving ? 'Zapisywanie…' : 'Zapisz ustawienia domyślne'}</button>
          </div>
        </div>
        <div className="rule-result" aria-live="polite">
          <label className="sample-field">Przykład dla ceny zakupu (zł)
            <input inputMode="decimal" value={sample} onChange={(e) => setSample(e.target.value)} />
          </label>
          <Breakdown overview={preview} currency="PLN" showCurrent={false} />
          {notice && <Notice role="status">{notice}</Notice>}
          {error && <Notice className="error" role="alert">{error}</Notice>}
        </div>
      </div>
    </article>
  )
}

function EditDialog({ row, defaults, onClose, onChanged }) {
  const ref = useRef(null)
  const [form, setForm] = useState(toForm(null))
  const [overview, setOverview] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [fetching, setFetching] = useState(false)
  const [fetched, setFetched] = useState('')
  const base = `/api/sales-offers/${row.salesOfferId}/price-rule`
  const currency = row.currency ?? 'PLN'

  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) dialog.showModal()
    call(base).then((data) => { setOverview(data); setForm(toForm(data.rule)) }).catch((e) => setError(e.message))
  }, [base])

  const first = useRef(true)
  useEffect(() => {
    if (first.current) { first.current = false; return }
    const timer = setTimeout(() => {
      call(`${base}/preview`, send('POST', toBody(form)))
        .then((data) => { setOverview(data); setError('') })
        .catch((e) => setError(e.message))
    }, 300)
    return () => clearTimeout(timer)
  }, [form, base])

  const set = (key) => (e) => setForm({ ...form, [key]: e.target.value })
  const hint = (value, suffix = '') => (value == null ? 'brak' : `domyślnie: ${value}${suffix}`)

  /** Pobiera prowizję z Allegro i od razu zapisuje ją jako stawkę dla tego powiązania. */
  const fetchCommission = async () => {
    setFetching(true)
    setError('')
    setFetched('')
    try {
      const data = await call(`${base}/fetch-commission`, { method: 'POST' })
      setOverview(data.overview)
      setForm((current) => ({ ...current, commission: String(data.commissionPercent) }))
      setFetched(`Allegro nalicza ${money(data.feeAmount, currency)} prowizji, czyli ${data.commissionPercent}% ceny. Stawka została zapisana.`)
      await onChanged()
    } catch (e) {
      setError(e.message)
    } finally {
      setFetching(false)
    }
  }

  const run = async (action) => {
    setBusy(true)
    setError('')
    try {
      await action()
      await onChanged()
      onClose()
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  return (
    <dialog ref={ref} className="rule-dialog" onClose={onClose} onCancel={onClose}>
      <header className="dialog-head">
        <div>
          <h3>Ustawienia ceny</h3>
          <p className="muted">{row.title}</p>
        </div>
        <button type="button" className="btn btn-quiet btn-icon" onClick={onClose} aria-label="Zamknij okno">✕</button>
      </header>
      <p className="muted dialog-note">Puste pole oznacza ustawienie domyślne. Wpisz wartość tylko tam, gdzie ten produkt ma się różnić.</p>
      <div className="rule-body">
        <div className="rule-form">
          <div className="field-pair">
            <label>Marża (%)<input inputMode="decimal" value={form.margin} onChange={set('margin')} placeholder={hint(defaults?.marginPercent, '%')} /></label>
            <label>Prowizja kanału (%)<input inputMode="decimal" value={form.commission} onChange={set('commission')} placeholder={hint(defaults?.commissionPercent, '%')} /></label>
          </div>
          {row.channel === 'ALLEGRO' ? (
            <div className="row-actions">
              <button type="button" className="btn" disabled={fetching || busy} onClick={fetchCommission}
                title="Pyta Allegro o prowizję dla tej oferty i zapisuje stawkę (dla zapisanych wcześniej ustawień)">
                {fetching ? 'Pobieranie…' : 'Pobierz prowizję z Allegro'}
              </button>
            </div>
          ) : (
            <p className="muted">Ten sklep nie podaje prowizji. Wpisz ją ręcznie.</p>
          )}
          {fetched && <Notice role="status">{fetched}</Notice>}
          <div className="field-pair">
            <label>Koszty dodatkowe ({currency})<input inputMode="decimal" value={form.costs} onChange={set('costs')} placeholder={hint(defaults?.additionalCosts)} /></label>
            <label>Cena minimalna ({currency})<input inputMode="decimal" value={form.floor} onChange={set('floor')} placeholder={defaults?.floorPrice == null ? 'brak' : hint(defaults.floorPrice)} /></label>
          </div>
          <label>Zaokrąglenie
            <select value={form.rounding} onChange={set('rounding')}>
              <option value="">Domyślne ({roundingLabel[defaults?.rounding ?? 'X_99']})</option>
              <option value="NONE">{roundingLabel.NONE}</option>
              <option value="X_99">{roundingLabel.X_99}</option>
            </select>
          </label>
        </div>
        <div className="rule-result" aria-live="polite">
          <Breakdown overview={overview} currency={currency} />
          {error && <Notice className="error" role="alert">{error}</Notice>}
        </div>
      </div>
      <footer className="dialog-actions">
        {row.customized && (
          <button type="button" className="btn btn-quiet" disabled={busy} onClick={() => run(() => call(base, { method: 'DELETE' }))}>Przywróć domyślne</button>
        )}
        <span className="spacer" />
        <button type="button" className="btn" onClick={onClose}>Anuluj</button>
        <button type="button" className="btn btn-primary" disabled={busy} onClick={() => run(() => call(base, send('PUT', toBody(form))))}>Zapisz</button>
      </footer>
    </dialog>
  )
}

const SECTIONS = [
  { key: 'produkty', label: 'Produkty' },
  { key: 'domyslne', label: 'Ustawienia domyślne' },
  { key: 'kursy', label: 'Kursy NBP' },
  { key: 'synchronizacja', label: 'Synchronizacja' },
]
const SECTION_KEY = 'price-settings-section'

function initialSection() {
  try {
    const saved = window.localStorage.getItem(SECTION_KEY)
    if (SECTIONS.some((x) => x.key === saved)) return saved
  } catch { /* pamięć przeglądarki bywa niedostępna */ }
  return SECTIONS[0].key
}

export default function PriceRules({ version = 0 }) {
  const [section, setSection] = useState(initialSection)
  const selectSection = (key) => {
    setSection(key)
    try { window.localStorage.setItem(SECTION_KEY, key) } catch { /* pomijamy */ }
  }
  const [defaults, setDefaults] = useState(null)
  const [rows, setRows] = useState(null)
  const [query, setQuery] = useState('')
  const [platform, setPlatform] = useState('all')
  const [page, setPage] = useState(0)
  const [editing, setEditing] = useState(null)
  const [history, setHistory] = useState(null)
  const [error, setError] = useState('')
  const [confirmId, setConfirmId] = useState(null)
  const [pushingId, setPushingId] = useState(null)
  const [pushNotice, setPushNotice] = useState(null)

  const push = async (row) => {
    setPushingId(row.salesOfferId)
    setConfirmId(null)
    setPushNotice(null)
    try {
      const result = await call(`/api/sales-offers/${row.salesOfferId}/push-price`, { method: 'POST' })
      setPushNotice({ ok: true, text: `Cena „${row.title}” zmieniona na ${money(result.price, result.currency)}.` })
    } catch (e) {
      setPushNotice({ ok: false, text: `Nie udało się zmienić ceny „${row.title}”: ${e.message}` })
    } finally {
      setPushingId(null)
      load()
    }
  }

  const load = useCallback(async () => {
    try {
      setError('')
      const [d, r] = await Promise.all([call('/api/price-defaults'), call('/api/price-rules')])
      setDefaults(d)
      setRows(r)
    } catch (e) {
      setError(e.message)
    }
  }, [])

  useEffect(() => { load() }, [load, version])

  const q = query.trim().toLowerCase()
  const filtered = (rows ?? []).filter((r) => (platform === 'all' || platformOf(r.channel)?.key === platform) && (!q || `${r.title ?? ''} ${r.supplierTitle ?? ''}`.toLowerCase().includes(q)))
  const pages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE))
  const current = Math.min(page, pages - 1)
  const visible = filtered.slice(current * PAGE_SIZE, (current + 1) * PAGE_SIZE)

  return (
    <section aria-labelledby="rules-title">
      <h2 id="rules-title" className="sr-only">Ustawienia cen</h2>
      {error && <Notice className="error" role="alert">{error}</Notice>}
      <div className="seg-tabs" role="tablist" aria-label="Sekcje ustawień cen">
        {SECTIONS.map((x) => (
          <button key={x.key} type="button" role="tab" id={`price-tab-${x.key}`} aria-selected={section === x.key}
            aria-controls="price-section-panel" className="seg-tab" onClick={() => selectSection(x.key)}>
            {x.label}
          </button>
        ))}
      </div>
      <div id="price-section-panel" role="tabpanel" aria-labelledby={`price-tab-${section}`}>
      {section === 'domyslne' && defaults && <DefaultsForm defaults={defaults} onSaved={load} />}
      {section === 'kursy' && <FxRates onRefreshed={load} />}
      {section === 'synchronizacja' && <SyncPanel onRan={load} />}

      {section === 'produkty' && <article className="panel">
      <header className="tile-head">
        <div>
          <h3>Ceny produktów</h3>
          <p className="muted">Cena Twojej oferty liczona z ceny dostawcy. Trafia do sklepu dopiero po kliknięciu „Zaktualizuj cenę” i potwierdzeniu.</p>
        </div>
      </header>
      {rows && rows.length === 0 && <p className="muted">Najpierw powiąż swoją ofertę z ofertą źródłową.</p>}
      {rows && rows.length > 0 && (
        <>
          <div className="table-toolbar">
            <PlatformFilter value={platform} onChange={(key) => { setPlatform(key); setPage(0) }} />
            <input type="search" value={query} onChange={(e) => { setQuery(e.target.value); setPage(0) }}
              placeholder="Szukaj produktu" aria-label="Szukaj produktu" />
            <span className="muted">{filtered.length} z {rows.length}</span>
          </div>
          {pushNotice && <Notice className={pushNotice.ok ? 'success' : 'error'} role="status">{pushNotice.text}</Notice>}
          <div className="table-wrap">
            <table className="stack">
              <thead>
                <tr><th>Produkt</th><th className="num">Zakup</th><th className="num">Cena wyliczona</th><th className="num">Teraz u Ciebie</th><th className="num">Zysk</th><th>Ustawienia</th><th><span className="sr-only">Akcje</span></th></tr>
              </thead>
              <tbody>
                {visible.map((r) => (
                  <tr key={r.salesOfferId}>
                    <td>
                      <div className="cell-title">{r.title}</div>
                      <div className="muted cell-sub">{r.supplierTitle}</div>
                      <PlatformTag platform={platformOf(r.channel)} />
                    </td>
                    <td className="num" data-label="Zakup">
                      <span>{money(r.purchasePrice, r.currency)}</span>
                      {r.fx && <div className="muted cell-sub">{money(r.fx.originalPrice, r.fx.currency)} × {fxRate(r.fx.rate)}</div>}
                    </td>
                    <td className="num" data-label="Cena wyliczona">
                      {r.calculation ? <strong>{money(r.calculation.price, r.currency)}</strong>
                        : <span className="muted" title={r.calculationError}>—</span>}
                    </td>
                    <td className="num" data-label="Teraz u Ciebie"><span>{money(r.currentPrice, r.currency)}</span></td>
                    <td className="num" data-label="Zysk"><span>{r.calculation ? `${money(r.calculation.profit, r.currency)} (${percent(r.calculation.effectiveMarginRate)})` : '—'}</span></td>
                    <td data-label="Ustawienia"><span className={r.customized ? 'tag tag-custom' : 'tag'}>{r.customized ? 'Własne' : 'Domyślne'}</span></td>
                    <td><div className="row-actions">
                      {confirmId === r.salesOfferId ? (
                        <>
                          <span className="confirm-text">Wysłać {money(r.calculation?.price, r.currency)}?</span>
                          <button type="button" className="btn btn-primary" onClick={() => push(r)}>Wyślij</button>
                          <button type="button" className="btn" onClick={() => setConfirmId(null)}>Anuluj</button>
                        </>
                      ) : (
                        <>
                          <button type="button" className="btn" onClick={() => setEditing(r)}>Edytuj</button>
                          <button type="button" className="btn" onClick={() => setHistory(r)}>Historia</button>
                          <button type="button" className="btn btn-wide" disabled={!r.calculation || pushingId === r.salesOfferId
                            || Number(r.calculation?.price) === Number(r.currentPrice)}
                            title={!r.calculation ? r.calculationError : 'Wyślij wyliczoną cenę do sklepu'}
                            onClick={() => setConfirmId(r.salesOfferId)}>
                            {pushingId === r.salesOfferId ? 'Wysyłanie…' : 'Zaktualizuj cenę'}
                          </button>
                        </>
                      )}
                      </div></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {rows.some((r) => r.calculationError) && (
            <p className="muted hint">Przy pozycjach z „—” najedź na myślnik, aby zobaczyć powód (np. brak marży albo ceny dostawcy).</p>
          )}
          {pages > 1 && (
            <div className="pager">
              <button type="button" className="btn" disabled={current === 0} onClick={() => setPage(current - 1)}>Poprzednia</button>
              <span className="muted">Strona {current + 1} z {pages}</span>
              <button type="button" className="btn" disabled={current >= pages - 1} onClick={() => setPage(current + 1)}>Następna</button>
            </div>
          )}
        </>
      )}
      </article>}
      </div>
      {history && <PriceHistory key={history.salesOfferId} row={history} onClose={() => setHistory(null)} />}
      {editing && <EditDialog key={editing.salesOfferId} row={editing} defaults={defaults} onClose={() => setEditing(null)} onChanged={load} />}
    </section>
  )
}
