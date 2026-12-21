// Wspólne formatowanie liczb i statusów ofert.
export const money = (value, currency = 'PLN') =>
  value == null ? '—' : `${Number(value).toLocaleString('pl-PL', { minimumFractionDigits: 2, maximumFractionDigits: 2 })} ${currency ?? ''}`.trim()

const statuses = {
  ACTIVE: ['Aktywna', 'ok'],
  ACTIVATING: ['Aktywowanie', 'wait'],
  INACTIVE: ['Nieaktywna', 'off'],
  ENDED: ['Zakończona', 'off'],
  UNAVAILABLE: ['Niedostępna', 'off'],
  REMOVED: ['Usunięta', 'off'],
}

export const statusInfo = (status) => statuses[String(status ?? '').toUpperCase()] ?? [status ?? '—', 'off']
