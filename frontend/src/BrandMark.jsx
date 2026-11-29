// Znak EcomManager: torba na zakupy z literą E.
export default function BrandMark({ size = 36 }) {
  return (
    <svg className="brand-mark" width={size} height={size} viewBox="0 0 44 44" aria-hidden="true" focusable="false">
      <rect width="44" height="44" rx="11" fill="#245f49" />
      <path d="M17 17v-2.5a5 5 0 0 1 10 0V17" fill="none" stroke="#fff" strokeWidth="2.5" strokeLinecap="round" />
      <rect x="11" y="17" width="22" height="17" rx="3" fill="#fff" />
      <rect x="18" y="21" width="2.6" height="9" fill="#245f49" />
      <rect x="18" y="21" width="8" height="2.4" fill="#245f49" />
      <rect x="18" y="24.3" width="6" height="2.4" fill="#245f49" />
      <rect x="18" y="27.6" width="8" height="2.4" fill="#245f49" />
    </svg>
  )
}
