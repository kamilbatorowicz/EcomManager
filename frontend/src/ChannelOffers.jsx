import { Fragment, useEffect, useState } from 'react'
import Notice from './Notice.jsx'
import { useConfirm } from './ConfirmDialog.jsx'
import { PlatformFilter, PlatformTag, salesPlatforms } from './PlatformFilter.jsx'
import { platformOf } from './platforms.js'
import StatusChip from './StatusChip.jsx'
import { money } from './format.js'

async function call(path, options) {
  const response = await fetch(path, options)
  if (response.status === 204) return null
  const data = await response.json().catch(() => ({}))
  if (!response.ok) throw new Error(data.message || `Błąd ${response.status}`)
  return data
}

/** Stan, jaki oferta powinna mieć wg ostatniego odczytu oferty źródłowej (null, gdy nie da się go ustalić). */
export function wantedQuantity(latest) {
  if (!latest) return null
  if (latest.status === 'NOT_FOUND' || latest.status === 'UNAVAILABLE') return 0
  if (latest.status !== 'OK') return null
  if (latest.available === false) return 0
  return latest.quantity == null ? null : Math.max(0, latest.quantity)
}

/** Identyfikator wiersza: numer oferty jest unikalny tylko w obrębie kanału. */
const keyOf = (offer) => `${offer.channel}:${offer.externalId}`

/** Shopify pokazujemy tylko, gdy sklep jest skonfigurowany w .env. */
async function channelOffers(platform) {
  if (platform.key === 'shopify') {
    const status = await call('/api/integrations/shopify/status')
    if (!status.configured) return null
  }
  const offers = await call(`/api/sales-channels/${platform.key}/offers`)
  return offers.map((o) => ({ ...o, channel: platform.key.toUpperCase() }))
}

// Kolejność ważności ryzyka; UNKNOWN na końcu, żeby znane ryzyko wygrywało z brakiem danych.
const RISK_ORDER = ['OUT', 'HIGH', 'MEDIUM', 'LOW', 'UNKNOWN']
const RISK_TONE = { OUT: 'bad', HIGH: 'bad', MEDIUM: 'wait', LOW: 'ok', UNKNOWN: 'off' }

/** Najgorsza prognoza spośród źródeł, z których składa się oferta (dla zestawu: najszybciej kończący się składnik). */
function worstForecast(forecasts, salesOfferId) {
  const own = forecasts.filter((f) => f.linked?.some((l) => l.salesOfferId === salesOfferId))
  return own.sort((a, b) => RISK_ORDER.indexOf(a.risk) - RISK_ORDER.indexOf(b.risk)
    || (a.daysToStockout ?? Infinity) - (b.daysToStockout ?? Infinity))[0]
}

function SourceStockHint({ forecast }) {
  if (!forecast) return null
  let text
  if (forecast.stock == null) text = 'U źródła: brak danych o stanie'
  else if (forecast.risk === 'OUT') text = 'U źródła brak towaru'
  else if (forecast.daysToStockout == null) text = `U źródła ${forecast.stock} szt.`
  else text = `U źródła ${forecast.stock} szt., starczy na ${Number(forecast.daysToStockout).toLocaleString('pl-PL', { maximumFractionDigits: 1 })} dni`
  return <span className={`status status-${RISK_TONE[forecast.risk] ?? 'off'} source-hint`} title="Prognoza zapasu u dostawcy (zakładka Prognozy)">{text}</span>
}

export default function ChannelOffers({ onChange }) {
  const [offers, setOffers] = useState(null)
  const [links, setLinks] = useState([])
  const [suppliers, setSuppliers] = useState([])
  const [forecasts, setForecasts] = useState([])
  const [choice, setChoice] = useState({})
  const [loading, setLoading] = useState(false)
  const [platform, setPlatform] = useState('all')
  const [notice, setNotice] = useState('')
  const [confirm, confirmDialog] = useConfirm()
  const [error, setError] = useState('')
  // Kanały, z których udało się pobrać listę, i błędy pozostałych (jeden sklep nie blokuje drugiego).
  const [loaded, setLoaded] = useState([])
  const [channelErrors, setChannelErrors] = useState([])

  const load = async () => {
    setLoading(true)
    setError('')
    try {
      const [channels, salesOffers, supplierOffers, forecast] = await Promise.all([
        Promise.allSettled(salesPlatforms.map(channelOffers)),
        call('/api/sales-offers'),
        call('/api/supplier-offers'),
        // Prognoza jest dodatkiem: jej błąd nie może zablokować listy ofert.
        call('/api/forecast').catch(() => ({ forecasts: [] })),
      ])
      setForecasts(forecast.forecasts ?? [])
      setOffers(channels.flatMap((result) => result.value ?? []))
      setLoaded(salesPlatforms.filter((_, i) => channels[i].value).map((p) => p.key.toUpperCase()))
      setChannelErrors(channels.map((result, i) => result.status === 'rejected'
        ? `${salesPlatforms[i].name}: ${result.reason.message}` : null).filter(Boolean))
      setLinks(salesOffers)
      setSuppliers(supplierOffers)
    } catch (e) {
      setError(e.message)
    } finally {
      setLoading(false)
    }
  }

  const act = async (action, message) => {
    setError('')
    setNotice('')
    try {
      await action()
      setNotice(message)
      await load()
      onChange?.()
    } catch (e) {
      setError(e.message)
    }
  }

  useEffect(() => { load() }, [])

  // Nowe powiązanie od razu dostaje stan ze źródła, żeby sklep nie sprzedał więcej, niż ma dostawca. Ceny nie
  // wysyłamy: ta wymaga potwierdzenia w ustawieniach cen.
  const linkAndPushStock = async (create, message) => {
    setError('')
    setNotice('')
    let created
    try {
      created = await create()
    } catch (e) {
      setError(e.message)
      return
    }
    let sent = null
    let failure = ''
    try {
      sent = await call(`/api/sales-offers/${created.id}/push-quantity`, { method: 'POST' })
    } catch (e) {
      failure = `${message} Nie udało się jednak wysłać stanu do sklepu: ${e.message}`
    }
    await load()
    onChange?.()
    if (sent) setNotice(`${message} Stan w sklepie: ${sent.quantity} szt.`)
    else setError(failure)
  }

  const link = (offer) =>
    linkAndPushStock(() => call('/api/sales-offers', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ supplierOfferId: Number(choice[keyOf(offer)]), externalId: offer.externalId, channel: offer.channel }),
    }), 'Oferty zostały powiązane.')

  const [pushing, setPushing] = useState(null)
  const pushStock = async (linked) => {
    setError('')
    setNotice('')
    setPushing(linked.id)
    try {
      const result = await call(`/api/sales-offers/${linked.id}/push-quantity`, { method: 'POST' })
      setNotice(`Stan oferty „${linked.title}” zmieniony na ${result.quantity} szt.`)
    } catch (e) {
      setError(`Nie udało się zmienić stanu „${linked.title}”: ${e.message}`)
    } finally {
      setPushing(null)
      await load()
    }
  }

  // Zestaw: jedna oferta własna złożona z kilku ofert źródłowych (każda w podanej liczbie sztuk).
  const [composer, setComposer] = useState(null)
  const openComposer = (offer) => setComposer({ key: keyOf(offer), externalId: offer.externalId, channel: offer.channel, discount: '', rows: [{ supplierOfferId: '', quantity: 1 }, { supplierOfferId: '', quantity: 1 }] })
  const setRow = (index, patch) => setComposer({ ...composer, rows: composer.rows.map((row, i) => (i === index ? { ...row, ...patch } : row)) })
  const composerValid = composer && composer.rows.length >= 2
    && composer.rows.every((row) => row.supplierOfferId && Number(row.quantity) >= 1)
    && new Set(composer.rows.map((row) => row.supplierOfferId)).size === composer.rows.length
    && discountValid(composer.discount)
  const createBundle = async () => {
    await linkAndPushStock(() => call('/api/sales-offers/bundle', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        externalId: composer.externalId,
        channel: composer.channel,
        components: composer.rows.map((row) => ({ supplierOfferId: Number(row.supplierOfferId), quantity: Number(row.quantity) })),
        discountRate: percentToRate(composer.discount),
      }),
    }), 'Zestaw został utworzony.')
    setComposer(null)
  }

  const resume = async (linked) => {
    setError('')
    setNotice('')
    setPushing(linked.id)
    try {
      await call(`/api/sales-offers/${linked.id}/resume`, { method: 'POST' })
      setNotice(`Oferta „${linked.title}” została wznowiona.`)
    } catch (e) {
      setError(`Nie udało się wznowić „${linked.title}”: ${e.message}`)
    } finally {
      setPushing(null)
      await load()
    }
  }

  // Rabat zestawu: wpisywany w procentach, w API jest ułamkiem (10% = 0.1).
  const discountValid = (text) => text === '' || (Number(text) >= 0 && Number(text) < 100)
  const percentToRate = (text) => (text === '' ? 0 : Number((Number(text) / 100).toFixed(4)))
  const [discountDraft, setDiscountDraft] = useState({})
  const saveDiscount = (linked) => {
    const text = discountDraft[linked.id]
    return act(() => call(`/api/sales-offers/${linked.id}/discount`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ rate: percentToRate(text) }),
    }), 'Rabat zestawu został zapisany. Nowa cena trafi do sklepu po wysłaniu ceny albo synchronizacji.')
      .then(() => setDiscountDraft(({ [linked.id]: _removed, ...rest }) => rest))
  }

  const setAutoResume = (linked, enabled) => act(() => call(`/api/sales-offers/${linked.id}/auto-resume`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ enabled }),
  }), enabled ? 'Automatyczne wznawianie włączone.' : 'Automatyczne wznawianie wyłączone.')

  // Ręczne zakończenie oferty w kanale. Nie wymaga powiązania; aplikacja nie wznawia takiej oferty.
  const [ending, setEnding] = useState(null)
  const endOffer = async (offer) => {
    const platformInfo = platformOf(offer.channel)
    const ok = await confirm({
      title: `Zakończyć ofertę w ${platformInfo.name}?`,
      message: `„${offer.title}” przestanie być aktywna.`,
      details: `Aplikacja nie wznowi tej oferty. Wznowisz ją tylko ręcznie w ${platformInfo.name}.`,
      confirmLabel: 'Zakończ ofertę',
      danger: true,
    })
    if (!ok) return
    setError('')
    setNotice('')
    setEnding(keyOf(offer))
    try {
      await call(`/api/sales-channels/${platformInfo.key}/offers/${offer.externalId}/end`, { method: 'POST' })
      setNotice(`Oferta „${offer.title}” została zakończona w ${platformInfo.name}.`)
    } catch (e) {
      setError(`Nie udało się zakończyć „${offer.title}”: ${e.message}`)
    } finally {
      setEnding(null)
      await load()
    }
  }

  const unlink = (id) => act(() => call(`/api/sales-offers/${id}`, { method: 'DELETE' }), 'Powiązanie zostało usunięte.')

  const inFilter = (channel) => platform === 'all' || platformOf(channel)?.key === platform
  const shown = (offers ?? []).filter((o) => inFilter(o.channel))
  // Powiązania z ofertami, których sklep już nie zwraca (np. wyczyszczone przez sandbox).
  const orphans = offers
    ? links.filter((l) => inFilter(l.channel) && loaded.includes(l.channel)
        && !offers.some((o) => keyOf(o) === keyOf(l)))
    : []

  return (
    <section className="panel" aria-labelledby="channel-title">
      <header className="tile-head">
        <div>
          <h3 id="channel-title">Moje oferty</h3>
          <p className="muted">Oferty z Twoich kont sprzedażowych. Powiąż je z ofertą źródłową albo złóż z kilku źródeł zestaw.</p>
        </div>
        <button type="button" className="btn" onClick={load} disabled={loading}>{loading ? 'Odświeżanie…' : 'Odśwież'}</button>
      </header>
      <PlatformFilter value={platform} onChange={setPlatform} />
      {notice && <Notice role="status">{notice}</Notice>}
      {error && <Notice className="error" role="alert">{error}</Notice>}
      {channelErrors.map((message) => <Notice key={message} className="error" role="alert">{message}</Notice>)}
      {loading && !offers && <p className="muted">Pobieranie ofert…</p>}
      {offers && (shown.length === 0 && orphans.length === 0 ? <p className="muted">Brak ofert na tej platformie.</p> : (
        <div className="table-wrap">
          <table className="stack">
            <thead><tr><th>Oferta</th><th className="num">Cena</th><th className="num">Stan</th><th>Status</th><th>Powiązanie</th></tr></thead>
            <tbody>
              {shown.map((o) => {
                const linked = links.find((l) => keyOf(l) === keyOf(o))
                const target = platformOf(o.channel)
                const bundle = linked?.components?.length > 0
                const wanted = linked && !bundle ? wantedQuantity(suppliers.find((s) => s.id === linked.supplierOfferId)?.latest) : null
                const inSync = wanted != null && o.quantity != null && wanted === o.quantity
                return (
                  <Fragment key={keyOf(o)}>
                  <tr>
                    <td>
                      <div className="cell-title">{o.title}</div>
                      <div className="offer-meta"><PlatformTag platform={target} /><span className="mono">{o.externalId}</span></div>
                    </td>
                    <td className="num" data-label="Cena"><span>{money(o.price, o.currency)}</span></td>
                    <td className="num" data-label="Stan"><span>{o.quantity ?? '—'}</span></td>
                    <td data-label="Status"><StatusChip status={o.status} /></td>
                    <td className="link-col"><div className="link-cell">
                      {linked ? (
                        <>
                          {bundle ? (
                            <span className="link-title">
                              Zestaw: {linked.components.map((c) => `${c.title} × ${c.quantity}`).join(' + ')}
                              {linked.endedBySystem && <span className="muted"> — zakończona, brakuje składnika</span>}
                            </span>
                          ) : (
                            <span className="link-title">{linked.supplierTitle ?? `oferta źródłowa #${linked.supplierOfferId}`}</span>
                          )}
                          <SourceStockHint forecast={worstForecast(forecasts, linked.id)} />
                          {bundle && linked.endedBySystem && (
                            <button type="button" className="btn" disabled={pushing === linked.id} onClick={() => resume(linked)}
                              title={`Aktywuj ofertę w ${target.name} i ustaw stan z dostępnych składników`}>Wznów</button>
                          )}
                          {bundle && (() => {
                            const current = String(Number(((linked.discountRate ?? 0) * 100).toFixed(2)))
                            const draft = discountDraft[linked.id] ?? current
                            return (
                              <span className="discount-edit">
                                <label className="muted" htmlFor={`discount-${linked.id}`}>Rabat</label>
                                <input id={`discount-${linked.id}`} type="number" min="0" max="99.99" step="0.5" className="qty"
                                  value={draft} onChange={(e) => setDiscountDraft({ ...discountDraft, [linked.id]: e.target.value })} />
                                <span className="muted">%</span>
                                {draft !== current && (
                                  <button type="button" className="btn" disabled={!discountValid(draft)} onClick={() => saveDiscount(linked)}>Zapisz</button>
                                )}
                              </span>
                            )
                          })()}
                          {bundle && (
                            <label className="check" title="Wznów ofertę po dwóch kolejnych synchronizacjach, w których wszystkie składniki są dostępne">
                              <input type="checkbox" checked={linked.autoResume} onChange={(e) => setAutoResume(linked, e.target.checked)} />
                              Wznawiaj automatycznie
                            </label>
                          )}
                        </>
                      ) : suppliers.length === 0 ? (
                        <span className="muted link-title">Dodaj ofertę źródłową</span>
                      ) : (
                        <>
                          <select className="link-title" aria-label="Oferta źródłowa" value={choice[keyOf(o)] ?? ''}
                            onChange={(e) => setChoice({ ...choice, [keyOf(o)]: e.target.value })}>
                            <option value="">Wybierz ofertę źródłową</option>
                            {suppliers.map((s) => <option key={s.id} value={s.id}>{s.title}</option>)}
                          </select>
                        </>
                      )}
                      <div className="link-actions">
                        {!linked && suppliers.length > 0 && (
                          <>
                          <button type="button" className="btn btn-primary" disabled={!choice[keyOf(o)]} onClick={() => link(o)}>Powiąż</button>
                          {suppliers.length >= 2 && (
                            <button type="button" className="btn" onClick={() => openComposer(o)}>Złóż zestaw</button>
                          )}
                          </>
                        )}
                        {linked && (
                          <>
                          <button type="button" className="btn" disabled={pushing === linked.id || inSync || (bundle && linked.endedBySystem)}
                            title={inSync ? 'Stan w sklepie jest już zgodny z ofertą źródłową' : `Wyślij do ${target.name} stan z oferty źródłowej`} onClick={() => pushStock(linked)}>
                            {pushing === linked.id ? 'Wysyłanie…' : 'Zaktualizuj stan'}
                          </button>
                          <button type="button" className="btn" onClick={() => unlink(linked.id)}>Rozłącz</button>
                          </>
                        )}
                      {o.status === 'ACTIVE' && (
                        <button type="button" className="btn btn-quiet link-end" disabled={ending === keyOf(o)} onClick={() => endOffer(o)}>
                          {ending === keyOf(o) ? 'Kończenie…' : 'Zakończ ofertę'}
                        </button>
                      )}
                      </div>
                    </div></td>
                  </tr>
                  {composer?.key === keyOf(o) && !linked && (
                    <tr key={`composer-${keyOf(o)}`}>
                      <td colSpan={5}>
                        <fieldset className="composer">
                          <legend>Zestaw „{o.title}” — z czego się składa</legend>
                          {composer.rows.map((row, index) => (
                            <div className="link-actions" key={index}>
                              <select className="link-title" aria-label={`Składnik ${index + 1}`} value={row.supplierOfferId}
                                onChange={(e) => setRow(index, { supplierOfferId: e.target.value })}>
                                <option value="">Wybierz ofertę źródłową</option>
                                {suppliers.map((s) => <option key={s.id} value={s.id}>{s.title}</option>)}
                              </select>
                              <input type="number" min="1" className="qty" aria-label={`Liczba sztuk składnika ${index + 1}`} value={row.quantity}
                                onChange={(e) => setRow(index, { quantity: e.target.value })} />
                              <span className="muted">szt.</span>
                              {composer.rows.length > 2 && (
                                <button type="button" className="btn" onClick={() => setComposer({ ...composer, rows: composer.rows.filter((_, i) => i !== index) })}>Usuń</button>
                              )}
                            </div>
                          ))}
                          <div className="link-actions">
                            <label className="muted" htmlFor="composer-discount">Rabat zestawu</label>
                            <input id="composer-discount" type="number" min="0" max="99.99" step="0.5" className="qty" placeholder="0"
                              value={composer.discount} onChange={(e) => setComposer({ ...composer, discount: e.target.value })} />
                            <span className="muted">% (cena nie spadnie poniżej progu opłacalności)</span>
                          </div>
                          <div className="link-actions">
                            <button type="button" className="btn" onClick={() => setComposer({ ...composer, rows: [...composer.rows, { supplierOfferId: '', quantity: 1 }] })}>Dodaj składnik</button>
                            <button type="button" className="btn btn-primary" disabled={!composerValid} onClick={createBundle}>Utwórz zestaw</button>
                            <button type="button" className="btn" onClick={() => setComposer(null)}>Anuluj</button>
                          </div>
                        </fieldset>
                      </td>
                    </tr>
                  )}
                  </Fragment>
                )
              })}
              {orphans.map((l) => (
                <tr key={`orphan-${l.id}`}>
                  <td>
                    <div className="cell-title">{l.title}</div>
                    <div className="offer-meta"><PlatformTag platform={platformOf(l.channel)} /><span className="mono">{l.externalId}</span></div>
                  </td>
                  <td className="num" data-label="Cena"><span>{money(l.lastPrice, l.currency)}</span></td>
                  <td className="num" data-label="Stan"><span>{l.lastQuantity ?? '—'}</span></td>
                  <td data-label="Status"><StatusChip status="REMOVED" /></td>
                  <td className="link-col"><div className="link-cell">
                    <span className="link-title">{l.supplierTitle ?? `oferta źródłowa #${l.supplierOfferId}`}</span>
                    <span className="muted link-title">Tej oferty nie ma już w {platformOf(l.channel)?.name}.</span>
                    <button type="button" className="btn" onClick={() => unlink(l.id)}>Rozłącz</button>
                  </div></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ))}
      {confirmDialog}
    </section>
  )
}
