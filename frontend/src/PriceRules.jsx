import { useCallback, useEffect, useRef, useState } from 'react'
import { PlatformFilter, PlatformTag } from './PlatformFilter.jsx'
import { platformOf } from './platforms.js'
import { money } from './format.js'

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
  if (overview.calculationError) return <p className="notice error">{overview.calculationError}</p>
  if (!c) return null
  return (
    <>
      <p className="rule-price">{money(c.price, currency)}<span> wyliczona cena sprzedaży</span></p>
      <dl>
        <dt>Cena zakupu (dostawca)</dt><dd>{money(c.purchasePrice, currency)}</dd>
        <dt>Koszty dodatkowe</dt><dd>{money(c.additionalCosts, currency)}</dd>
        <dt>Koszt razem</dt><dd>{money(c.cost, currency)}</dd>
        <dt>Prowizja ({percent(c.commissionRate)})</dt><dd>{money(c.commissionAmount, currency)}</dd>
        <dt>Zysk</dt><dd>{money(c.profit, currency)} ({percent(c.effectiveMarginRate)})</dd>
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
    <article className="rule-card">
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
          {notice && <p className="notice" role="status">{notice}</p>}
          {error && <p className="notice error" role="alert">{error}</p>}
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
          {error && <p className="notice error" role="alert">{error}</p>}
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

export default function PriceRules({ version = 0 }) {
  const [defaults, setDefaults] = useState(null)
  const [rows, setRows] = useState(null)
  const [query, setQuery] = useState('')
  const [platform, setPlatform] = useState('all')
  const [page, setPage] = useState(0)
  const [editing, setEditing] = useState(null)
  const [error, setError] = useState('')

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
    <section className="panel" aria-labelledby="rules-title">
      <div className="section-heading">
        <div>
          <h2 id="rules-title" className="sr-only">Ustawienia cen</h2>
          <p className="muted">Cena Twojej oferty liczona z ceny dostawcy. To tylko podgląd, nic nie jest wysyłane do Allegro.</p>
        </div>
      </div>
      {error && <p className="notice error" role="alert">{error}</p>}
      {defaults && <DefaultsForm defaults={defaults} onSaved={load} />}

      {rows && rows.length === 0 && <p className="muted">Najpierw powiąż swoją ofertę z ofertą źródłową.</p>}
      {rows && rows.length > 0 && (
        <>
          <div className="table-toolbar">
            <PlatformFilter value={platform} onChange={(key) => { setPlatform(key); setPage(0) }} />
            <input type="search" value={query} onChange={(e) => { setQuery(e.target.value); setPage(0) }}
              placeholder="Szukaj produktu" aria-label="Szukaj produktu" />
            <span className="muted">{filtered.length} z {rows.length}</span>
          </div>
          <div className="table-wrap">
            <table>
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
                    <td className="num">{money(r.purchasePrice, r.currency)}</td>
                    <td className="num">
                      {r.calculation ? <strong>{money(r.calculation.price, r.currency)}</strong>
                        : <span className="muted" title={r.calculationError}>—</span>}
                    </td>
                    <td className="num">{money(r.currentPrice, r.currency)}</td>
                    <td className="num">{r.calculation ? `${money(r.calculation.profit, r.currency)} (${percent(r.calculation.effectiveMarginRate)})` : '—'}</td>
                    <td><span className={r.customized ? 'tag tag-custom' : 'tag'}>{r.customized ? 'Własne' : 'Domyślne'}</span></td>
                    <td><button type="button" className="btn" onClick={() => setEditing(r)}>Edytuj</button></td>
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
      {editing && <EditDialog key={editing.salesOfferId} row={editing} defaults={defaults} onClose={() => setEditing(null)} onChanged={load} />}
    </section>
  )
}
