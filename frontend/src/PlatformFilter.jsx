import { platforms } from './platforms.js'

// Filtr platform nad listą ofert. Pokazuje tylko platformy, które są kanałem sprzedaży.
export const salesPlatforms = platforms.filter((p) => p.ready)

export function PlatformFilter({ value, onChange }) {
  const options = [{ key: 'all', name: 'Wszystkie' }, ...salesPlatforms]
  return (
    <div className="platform-filter" role="tablist" aria-label="Platforma">
      {options.map((p) => (
        <button key={p.key} type="button" role="tab" aria-selected={value === p.key}
          className={value === p.key ? 'chip-filter active' : 'chip-filter'} onClick={() => onChange(p.key)}>
          {p.color && <span className="dot" style={{ background: p.color }} aria-hidden="true" />}
          {p.name}
        </button>
      ))}
    </div>
  )
}

// Mała etykieta platformy przy ofercie.
export function PlatformTag({ platform }) {
  if (!platform) return null
  return (
    <span className="platform-tag">
      <span className="dot" style={{ background: platform.color }} aria-hidden="true" />
      {platform.name}
    </span>
  )
}
