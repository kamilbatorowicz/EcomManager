import { useEffect, useState } from 'react'
import Notice from './Notice.jsx'
import PlatformLogo from './PlatformLogo.jsx'

const messages = {
  connected: 'Konto Allegro Sandbox zostało połączone.',
  invalid_state: 'Sesja łączenia wygasła lub jest nieprawidłowa. Rozpocznij ponownie.',
  denied: 'Allegro zwróciło access_denied. Spróbuj ponownie i zaakceptuj dostęp na ekranie zgody Allegro.',
  invalid_scope: 'Allegro odrzuciło zakres uprawnień (invalid_scope). Sprawdź w aplikacji na Sandboxie uprawnienia: odczyt danych konta, odczyt i zapis ofert oraz odczyt zamówień.',
  invalid_request: 'Allegro odrzuciło parametry autoryzacji (invalid_request). Sprawdź adres przekierowania i typ aplikacji.',
  unauthorized_client: 'Allegro nie zezwala aplikacji na ten sposób logowania (unauthorized_client). Sprawdź typ aplikacji i Client ID na Sandboxie.',
  unsupported_response_type: 'Allegro nie obsługuje wybranego sposobu autoryzacji (unsupported_response_type). Sprawdź rejestrację aplikacji.',
  server_error: 'Allegro zgłosiło błąd serwera. Spróbuj połączyć konto później.',
  temporarily_unavailable: 'Autoryzacja Allegro jest chwilowo niedostępna. Spróbuj ponownie później.',
  missing_code: 'Allegro nie przekazało kodu autoryzacyjnego. Rozpocznij łączenie ponownie z panelu.',
  authorization_error: 'Allegro zwróciło nierozpoznany błąd autoryzacji. Sprawdź konfigurację aplikacji na Sandboxie.',
  error: 'Nie udało się połączyć konta. Sprawdź konfigurację aplikacji Allegro i spróbuj ponownie.',
}

const states = {
  NOT_CONFIGURED: 'Uzupełnij konfigurację Allegro w backendzie i uruchom go ponownie.',
  DISCONNECTED: 'Połącz konto, aby rozpocząć integrację z Allegro Sandbox.',
  REAUTH_REQUIRED: 'Dostęp do konta wygasł. Połącz konto ponownie.',
  EXPIRED: 'Token wygasł. System spróbuje go odświeżyć. Możesz też połączyć konto ponownie.',
  REFRESH_ERROR: 'Konto jest połączone, ale ostatnia próba odświeżenia dostępu nie powiodła się.',
}

function AllegroConnectionCard({ role, title }) {
  const [connection, setConnection] = useState(null)
  const [loading, setLoading] = useState(true)
  const [connecting, setConnecting] = useState(false)
  const [error, setError] = useState('')
  const [confirming, setConfirming] = useState(false)
  const [disconnecting, setDisconnecting] = useState(false)
  const [notice] = useState(() => {
    const url = new URL(window.location.href)
    const noticeRole = url.searchParams.get('role') || 'SALES'
    return noticeRole === role ? messages[url.searchParams.get('allegro')] || '' : ''
  })

  useEffect(() => {
    const url = new URL(window.location.href)
    if (url.searchParams.has('allegro')) {
      url.searchParams.delete('allegro')
      url.searchParams.delete('role')
      window.history.replaceState(null, '', url.pathname + url.search + url.hash)
    }

    const controller = new AbortController()
    let active = true

    async function loadStatus() {
      try {
        const response = await fetch(`/api/integrations/allegro/status?role=${role}`, {
          signal: controller.signal,
          cache: 'no-store',
        })
        if (!response.ok) throw new Error()
        const data = await response.json()
        if (active) {
          setConnection(data)
          setError('')
        }
      } catch {
        if (active) setError('Nie można pobrać statusu Allegro. Sprawdź, czy backend jest uruchomiony.')
      } finally {
        if (active) setLoading(false)
      }
    }

    loadStatus()
    const interval = setInterval(loadStatus, 60000)
    return () => {
      active = false
      controller.abort()
      clearInterval(interval)
    }
  }, [role])

  async function connect() {
    setConnecting(true)
    setError('')
    try {
      const response = await fetch(`/api/integrations/allegro/authorize?role=${role}`, { method: 'POST' })
      if (!response.ok) throw new Error()
      const data = await response.json()
      window.location.assign(data.url)
    } catch {
      setError('Nie udało się rozpocząć łączenia. Sprawdź konfigurację i dostępność backendu.')
      setConnecting(false)
    }
  }

  const connected = connection?.state === 'CONNECTED' || connection?.state === 'REFRESH_ERROR'
  const hasAccount = Boolean(connection?.login) && connection?.state !== 'NOT_CONFIGURED'

  async function disconnect() {
    setDisconnecting(true)
    setError('')
    try {
      const response = await fetch(`/api/integrations/allegro/connection?role=${role}`, { method: 'DELETE' })
      if (!response.ok) throw new Error()
      setConfirming(false)
      setConnection({ state: 'DISCONNECTED', login: null, expiresAt: null })
    } catch {
      setError('Nie udało się rozłączyć konta. Spróbuj ponownie.')
    } finally {
      setDisconnecting(false)
    }
  }

  return (
    <div className="integration-row">
      <div className="integration-details" aria-live="polite">
        <h3 className="integration-row-title">{title}</h3>
        {loading && <p>Sprawdzanie połączenia z Allegro…</p>}
        {connected && <p className="integration-account">Połączono z kontem <strong>{connection.login}</strong></p>}
        {connection && states[connection.state] && <p>{states[connection.state]}</p>}
        {notice && <Notice role="status">{notice}</Notice>}
        {error && <Notice className="error" role="alert">{error}</Notice>}
      </div>
      <div className="integration-actions">
        <button className="button" onClick={connect}
          disabled={loading || connecting || !connection || connection.state === 'NOT_CONFIGURED'}>
          {connecting ? 'Przekierowywanie…' : connected ? 'Połącz ponownie' : role === 'SUPPLIER' ? 'Połącz konto dostawcy' : 'Połącz z Allegro Sandbox'}
        </button>
        {hasAccount && !confirming && (
          <button type="button" className="button button-quiet" onClick={() => setConfirming(true)} disabled={disconnecting}>
            Rozłącz konto
          </button>
        )}
        {hasAccount && confirming && (
          <span className="confirm-group" role="group" aria-label="Potwierdzenie rozłączenia">
            <span className="muted">Usunąć zapisane połączenie?</span>
            <button type="button" className="button button-danger" onClick={disconnect} disabled={disconnecting}>
              {disconnecting ? 'Rozłączanie…' : 'Tak, rozłącz'}
            </button>
            <button type="button" className="button button-quiet" onClick={() => setConfirming(false)} disabled={disconnecting}>
              Anuluj
            </button>
          </span>
        )}
      </div>
    </div>
  )
}

export default function AllegroIntegration({ platform = { key: 'allegro', name: 'Allegro' } }) {
  return (
    <section className="integration-section" aria-label={platform.name}>
      <div className="integration-card platform-card">
        <div className="platform-card-header">
          <PlatformLogo platform={platform} />
          <div>
            <h3 className="platform-card-title">Połączone konta</h3>
            <p className="muted">Konto sprzedażowe zmienia ceny i stany, a konto dostawcy służy do odczytu ofert źródłowych.</p>
          </div>
        </div>
        <AllegroConnectionCard role="SALES" title="Konto sprzedażowe (Sandbox)" />
        <AllegroConnectionCard role="SUPPLIER" title="Konto dostawcy (Sandbox)" />
      </div>
    </section>
  )
}
