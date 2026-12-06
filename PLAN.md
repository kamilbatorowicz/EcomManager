# Plan implementacji EcomManager (tylko Allegro)

Legenda: `[x]` zrobione (commit), `[~]` zrobione w working tree, bez commita, `[ ]` do zrobienia.

Założenia: oferty własne zakładasz ręcznie na koncie Allegro Sandbox. System czyta oferty źródłowe z linków, wiąże je z Twoimi ofertami, aktualizuje ceny i stany, prowadzi zestawy i liczy prognozy. Kolejne integracje dojdą później jako nowe adaptery.

## Etap 0: fundament (zrobione wcześniej)

- [x] Docker Compose z PostgreSQL 16 (`compose.yaml`, `.env.example`)
- [x] Szkielet backendu Spring Boot 3 / Java 21, Flyway, `application.yaml`
- [x] Szkielet frontendu React + Vite + Tailwind, proxy `/api`
- [x] Allegro Sandbox OAuth2 + PKCE: autoryzacja, callback, kontrola `state`
- [x] Zaszyfrowany zapis tokenów (AES-256-GCM) i status połączenia
- [x] Automatyczne odświeżanie tokenu w tle z blokadą rekordu
- [x] Testy autoryzacji, zapisu tokenów, odświeżania i błędów (H2 + symulowane API)
- [x] Panel: przycisk „Połącz z Allegro Sandbox" i status konta

## Dzień 0: sprawdzenia

- [~] Zmienić zakresy w `AllegroController` na: `profile:read`, `sale:offers:read`, `sale:offers:write`, `orders:read` (kod, README i komunikat w panelu zmienione, bez commita)
- [x] Włączyć te uprawnienia w ustawieniach aplikacji Sandbox i połączyć konto ponownie
- [~] Endpoint diagnostyczny `/api/integrations/allegro/debug/*` (flaga `ALLEGRO_DEBUG`, testy; bez commita)
- [x] Sprawdzić, czy `GET /offers/listing` zwraca oferty innych kont tokenem użytkownika: **nie**, `403 AccessDenied` także z tokenem użytkownika
- [x] Sprawdzić, czy oferta z linku (np. `7782585809`) da się pobrać: **nie**, `GET /offers/{id}` zwraca `406`, brak udokumentowanego publicznego zasobu pobrania cudzej oferty po ID
- [x] Decyzja: źródło = **drugie konto Allegro Sandbox („dostawca”)**, sklep = obecne konto; atrapa `SupplierSource` zostaje jako zapasowa implementacja
- [~] Dwa połączenia Allegro (role `SALES` i `SUPPLIER`): migracja `V3`, serwis, kontroler, panel, testy (bez commita)
- [ ] Założyć drugie konto testowe w Allegro Sandbox i połączyć je jako konto dostawcy (w oknie prywatnym przeglądarki)
- [ ] Wystawić na koncie dostawcy kilka ofert testowych (z ceną i stanem magazynowym)
- [ ] Sprawdzić odczyt ofert konta dostawcy: `/api/integrations/allegro/debug/offers?role=SUPPLIER` (pola: cena, stan, EAN)

## Tydzień 1: model danych i odczyt źródła

- [~] Migracja `V2__create_catalog_pricing_jobs.sql` (6 tabel, ograniczenia, indeksy)
- [~] Encje, enumy i repozytoria: `Product`, `SupplierOffer`, `SalesOffer`, `PriceRule`, `OfferObservation`, `SyncExecution`
- [~] Test modelu danych (`CatalogModelTest`)
- [ ] Sprawdzić migrację na prawdziwym PostgreSQL (`docker compose up`, start backendu, `/actuator/health` = `UP`)
- [ ] Commit modelu danych
- [~] Interfejs `SupplierSource` (odczyt oferty z URL)
- [~] Interfejs `SalesChannel` (lista własnych ofert, zmiana ceny i stanu); implementacja Allegro jeszcze nie
- [~] Atrapa `SupplierSource` (`ALLEGRO_SIMULATED`, flaga `SUPPLIER_MOCK`): link w formacie Allegro → deterministyczne dane z ID oferty
- [~] Czas realizacji u dostawcy (`handlingTimeDays`) w modelu źródła i obserwacjach (migracja V4)
- [~] Endpoint symulacji zdarzeń `/api/dev/mock-supplier/{id}` (zmiana ceny, stan 0, usunięcie, 429, reset)
- [ ] REST CRUD: produkty
- [~] REST: oferty źródłowe (dodanie linkiem, lista, szczegóły, historia obserwacji, odświeżenie) `/api/supplier-offers`
- [~] Odczyt własnych ofert z Allegro Sandbox (`AllegroSalesChannel`, `GET /api/sales-channels/allegro/offers`) i lista w panelu
- [~] REST i panel: powiązania ofert (`/api/sales-offers`: wiązanie, lista, rozłączenie)
- [~] Parsowanie URL Allegro na identyfikator oferty (w atrapie)
- [ ] Walidacja domen i przekierowań, blokada adresów lokalnych i prywatnych
- [~] Obsługa błędnych linków, nieobsługiwanych platform i niedostępnych ofert
- [ ] Adapter odczytu Allegro (nazwa, cena, waluta, dostępność, liczba sztuk jeśli jest)
- [~] Serwis obserwacji: zapis `OfferObservation` tylko przy zmianie wartości (`SupplierOfferService`, historia w `SyncExecution`)
- [~] Panel: menu Integracje / Produkty; w Produktach dodawanie oferty linkiem, tabela i odświeżanie (`SupplierOffers.jsx`); symulacja ręcznie przez `/api/dev/mock-supplier/{id}`
- [~] Testy odczytu, walidacji URL i pomijania duplikatów (`MockSupplierSourceTest`, `SupplierFlowTest`, `SupplierMockDisabledTest`)

## Tydzień 2: logika cen

- [~] Kalkulator `cena = K / (1 - p - m)` na `BigDecimal` (koszt zakupu, koszty dodatkowe, marża, prowizja); zaokrąglenia zawsze w górę; netto/brutto tylko jako etykieta, bez przeliczania VAT
- [~] Walidacja `p + m < 1` i spójnej podstawy netto/brutto
- [~] Cena minimalna (Floor Price)
- [~] Zaokrąglenie `,99` i ponowna kontrola ceny minimalnej i opłacalności po zaokrągleniu
- [~] Klient NBP (kursy walut): `fx/` (tabela A, `GET /api/fx-rates`, `POST /api/fx-rates/refresh`, odświeżanie co 6 h)
- [~] Zapis użytego kursu przy wyliczeniu (tabela `fx_rate`; kurs i data widoczne w wyliczeniu)
- [~] Wstrzymanie przy braku albo starym kursie (`fx.max-age-days`, domyślnie 4; brak wyliczenia = brak wysyłki)
- [~] Podgląd składników wyliczenia (rozbicie ceny)
- [~] Historia cen (przycisk „Historia” w „Ustawienia cen”: wykresy ceny dostawcy i wysłanej, oś czasu)
- [~] REST: podgląd wyliczenia dla reguły
- [~] Testy jednostkowe i graniczne (zerowe koszty, wysokie prowizje, zaokrąglenia); brak kursu dojdzie z klientem NBP
- [~] Ustawienia cen: globalne wartości domyślne (`/api/price-defaults`, migracja V5) i nadpisania per powiązanie (`/api/sales-offers/{id}/price-rule`; puste pole = wartość domyślna), lista cen (`/api/price-rules`)
- [~] Widok „Ceny” w panelu: ustawienia domyślne, tabela z wyszukiwaniem i stronicowaniem, edycja w oknie dialogowym z podglądem wyliczenia (bez wysyłki do Allegro)

## Tydzień 3: powiązanie i zapis na Allegro

- [~] `SalesChannel` dla Allegro: pobranie listy własnych ofert
- [~] REST i logika powiązania własnej oferty z ofertą źródłową
- [~] Aktualizacja ceny własnej oferty przez API Allegro (`POST /api/sales-offers/{id}/push-price`, przycisk w „Ustawienia cen”; do sprawdzenia na koncie sandbox)
- [~] Aktualizacja stanu własnej oferty przez API Allegro (`POST /api/sales-offers/{id}/push-quantity`, przycisk „Zaktualizuj stan” w „Moje oferty”; do sprawdzenia na koncie sandbox)
- [~] Idempotentne ponowienia (bez podwójnych zmian): do 3 prób przy 429, 502-504 i błędach połączenia; wysyłamy konkretną wartość, więc ponowienie jest bezpieczne
- [~] Historia aktualizacji (cena: `price_push`, stan: `stock_push`; wynik i błąd z Allegro)
- [~] Wstrzymanie aktualizacji przy brakujących lub nieaktualnych danych (`sync.max-observation-age`, domyślnie 6 h; licznik od ostatniego sprawdzenia oferty źródłowej)
- [~] Reakcja na zniknięcie oferty źródłowej (stan zero przy wysyłce stanu)
- [~] Testy z symulowanym API Allegro (`202`, `422`, `429`, timeout)
- [ ] **Kamień milowy:** link źródła -> powiązanie -> cena i stan zaktualizowane na Allegro

## Tydzień 4: panel i synchronizacja w tle

### Panel React

- [ ] Widok listy źródeł i dodanie źródła z URL
- [ ] Podgląd pobranych danych oferty źródłowej
- [ ] Wybór i powiązanie własnej oferty
- [~] Edycja reguły ceny z podglądem wyliczenia
- [~] Ręczna aktualizacja oferty (cena i stan)
- [~] Historia cen i aktualizacji oraz widok błędów (okno „Historia”, lista przebiegów synchronizacji)

### Zadania w tle (`jobs`)

- [~] Cykliczne odświeżanie źródeł (`@Scheduled`; `SyncService`, `/api/sync`, panel „Synchronizacja w tle”, domyślnie wyłączone)
- [~] Propagacja zmian ceny i dostępności na własne oferty (tryb „wysyłaj automatycznie”, domyślnie wyłączony)
- [ ] Limity zapytań osobno dla integracji
- [~] Obsługa `429` i timeoutów, ponowienia z rosnącym opóźnieniem (wysyłka na Allegro; odczyt źródeł jeszcze nie)
- [ ] Blokada przed równoległą synchronizacją tej samej oferty
- [ ] Zapis `SyncExecution` (historia uruchomień i błędów)
- [ ] Pomijanie zapisów bez zmiany wartości
- [ ] Testy zadań (blokada, ponowienia, `429`)

## Tydzień 5: zestawy, prognozy, weryfikacja

### Zestawy (`bundles`)

- [ ] Migracja i encje zestawów (skład, ilości)
- [ ] Dostępność zestawu `min(floor(stan / ilość))`
- [ ] Rabat zestawu z kontrolą minimalnej opłacalności
- [ ] Wspólny zapas z rezerwacją (produkt sprzedawany osobno i w zestawie)
- [ ] Wypchnięcie stanu zestawu na Allegro
- [ ] Testy dostępności i rabatu (w tym dane graniczne)

### Prognozy (`inventory`)

- [ ] Migracja i encje historii sprzedaży i zapasu
- [ ] Import sprzedaży z zamówień Allegro (`orders:read`)
- [ ] Generator danych testowych sprzedaży
- [ ] Obliczanie WMA dziennej sprzedaży
- [ ] `dni_do_wyczerpania = zapas / WMA`
- [ ] Obsługa braku historii i zerowej sprzedaży
- [ ] Prognoza dla stanów dostawcy tylko gdy źródło podaje liczby, oznaczana „szacunkowa"
- [ ] Sygnalizacja ryzyka braków w panelu

### Weryfikacja i dokumentacja

- [ ] Pomiar błędu WMA względem zwykłej średniej (bez użycia danych z przyszłości)
- [ ] Scenariusze błędów: niedostępne źródło, brak kursu, `429`, przerwane połączenie, skutki ponowień
- [ ] Aktualizacja README (stan funkcji, endpointy, uruchomienie)
- [ ] Dokumentacja pracy: architektura, wyniki, ograniczenia (odczyt cudzych ofert na produkcji wymaga zweryfikowanej aplikacji)

## Później: kolejne integracje

Plan platform (do potwierdzenia z promotorem): źródła = eBay, Allegro (drugie konto), opcjonalnie Shopify; cele = Allegro Sandbox, Shopify dev store, opcjonalnie eBay Sandbox. Amazon i AliExpress to opcjonalny etap B przez zewnętrznego dostawcę danych (wymienny `SupplierSource` + fixtures).

- [ ] WooCommerce (kanał zapisu)
- [ ] Shopify Dev
- [ ] eBay Sandbox
- [ ] Amazon i AliExpress (odczyt)
