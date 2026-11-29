import { useState } from 'react'

export default function PlatformLogo({ platform, height = 36 }) {
  const [missing, setMissing] = useState(false)
  if (missing) return <span className="platform-name">{platform.name}</span>
  return (
    <img className="platform-logo" src={`/logos/${platform.key}-logo.webp`} alt={platform.name} height={height}
      style={{ height }} onError={() => setMissing(true)} />
  )
}
