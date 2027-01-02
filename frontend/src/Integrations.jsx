import { useState } from 'react'
import AllegroIntegration from './AllegroIntegration.jsx'
import PlatformLogo from './PlatformLogo.jsx'
import ShopifyIntegration from './ShopifyIntegration.jsx'
import { platforms } from './platforms.js'

function PlannedPlatform({ platform }) {
  return (
    <section className="integration-section" aria-label={platform.name}>
      <div className="integration-card platform-card platform-card-planned">
        <PlatformLogo platform={platform} height={30} />
        <p className="muted">{platform.hint}. Integracja jest planowana, połączenie pojawi się tutaj.</p>
      </div>
    </section>
  )
}

export default function Integrations() {
  const [selected, setSelected] = useState('all')
  const visible = platforms.filter((p) => selected === 'all' || p.key === selected)

  return (
    <>
      <div className="platform-tiles" role="tablist" aria-label="Platformy">
        <button type="button" role="tab" aria-selected={selected === 'all'}
          className={selected === 'all' ? 'platform-tile active' : 'platform-tile'} onClick={() => setSelected('all')}>
          <span className="platform-name">Wszystkie</span>
        </button>
        {platforms.map((p) => (
          <button key={p.key} type="button" role="tab" aria-selected={selected === p.key}
            className={selected === p.key ? 'platform-tile active' : 'platform-tile'}
            aria-label={p.name} title={p.name} style={{ '--platform-color': p.color }} onClick={() => setSelected(p.key)}>
            <PlatformLogo platform={p} />
          </button>
        ))}
      </div>
      {visible.map((p) => {
        const Card = !p.ready ? PlannedPlatform : p.key === 'shopify' ? ShopifyIntegration : AllegroIntegration
        return <Card key={p.key} platform={p} />
      })}
    </>
  )
}
