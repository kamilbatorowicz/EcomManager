export const platforms = [
  { key: 'allegro', name: 'Allegro', color: '#ff5a00', ready: true, hint: 'Źródło i kanał sprzedaży' },
  { key: 'ebay', name: 'eBay', color: '#0064d2', ready: false, hint: 'Źródło' },
  { key: 'shopify', name: 'Shopify', color: '#4a8a3c', ready: false, hint: 'Kanał sprzedaży' },
]

// Klucz platformy dla oferty sprzedażowej (kanał z backendu, np. ALLEGRO).
export const platformOf = (channel) =>
  platforms.find((p) => channel && channel.toUpperCase().startsWith(p.key.toUpperCase())) ?? null
