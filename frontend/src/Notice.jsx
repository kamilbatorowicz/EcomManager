import { useEffect, useState } from 'react'

/** Komunikat z krzyżykiem do zamknięcia. Nowa treść pokazuje go ponownie. */
export default function Notice({ className = '', role, dismissible = true, children }) {
  const [hidden, setHidden] = useState(false)
  const text = typeof children === 'string' ? children : null
  useEffect(() => { setHidden(false) }, [text])
  if (hidden) return null
  return (
    <p className={`notice ${className}`.trim()} role={role}>
      <span className="notice-text">{children}</span>
      {dismissible && (
        <button type="button" className="notice-close" aria-label="Zamknij komunikat" onClick={() => setHidden(true)}>✕</button>
      )}
    </p>
  )
}
