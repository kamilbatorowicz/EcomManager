# Plan implementacji EcomManager (tylko Allegro)

Legenda: `[x]` zrobione i zacommitowane (przetestowane automatycznie albo sprawdzone na sandboxie), `[~]` zrobione, ale jeszcze niesprawdzone na prawdziwym API albo tylko częściowo, `[ ]` do zrobienia.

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

- [x] Zmienić zakresy w `AllegroController` na: `profile:read`, `sale:offers:read`, `sale:offers:write`, `orders:read` (kod, README i komunikat w panelu)
- [x] Włączyć te uprawnienia w ustawieniach aplikacji Sandbox i połączyć konto ponownie
- [x] Endpoint diagnostyczny `/api/integrations/allegro/debug/*` (flaga `ALLEGRO_DEBUG`, testy)
- [x] Sprawdzić, czy `GET /offers/listing` zwraca oferty innych kont tokenem użytkownika: **nie**, `403 AccessDenied` także z tokenem użytkownika
- [x] Sprawdzić, czy oferta z linku (np. `7782585809`) da się pobrać: **nie**, `GET /offers/{id}` zwraca `406`, brak udokumentowanego publicznego zasobu pobrania cudzej oferty po ID
- [x] Decyzja: źródło = **drugie konto Allegro Sandbox („dostawca”)**, sklep = obecne konto; atrapa `SupplierSource` zostaje jako zapasowa implementacja
- [x] Dwa połączenia Allegro (role `SALES` i `SUPPLIER`): migracja `V3`, serwis, kontroler, panel, testy
- [x] Założyć drugie konto testowe w Allegro Sandbox i połączyć je jako konto dostawcy (w oknie prywatnym przeglądarki)
- [x] Wystawić na koncie dostawcy oferty testowe (z ceną i stanem magazynowym)
- [x] Sprawdzić odczyt ofert konta dostawcy (potwierdzone w panelu: konto dostawcy czyta, konto sprzedażowe zapisuje)

## Tydzień 1: model danych i odczyt źródła

- [x] Migracja `V2__create_catalog_pricing_jobs.sql` (6 tabel, ograniczenia, indeksy)
- [x] Encje, enumy i repozytoria: `Product`, `SupplierOffer`, `SalesOffer`, `PriceRule`, `OfferObservation`, `SyncExecution`
- [x] Test modelu danych (`CatalogModelTest`)
- [x] Sprawdzić migrację na prawdziwym PostgreSQL (`flyway_schema_history`: V1–V9, wszystkie `success = t`)
- [x] Commit modelu danych
- [x] Interfejs `SupplierSource` (odczyt oferty z URL)
- [x] Interfejs `SalesChannel` (lista własnych ofert, zmiana ceny i stanu); implementacja Allegro: `AllegroSalesChannel`
- [x] Atrapa `SupplierSource` (`ALLEGRO_SIMULATED`, flaga `SUPPLIER_MOCK`): link w formacie Allegro → deterministyczne dane z ID oferty
- [x] Czas realizacji u dostawcy (`handlingTimeDays`) w modelu źródła i obserwacjach (migracja V4)
- [x] Endpoint symulacji zdarzeń `/api/dev/mock-supplier/{id}` (zmiana ceny, stan 0, usunięcie, 429, reset)
- [ ] REST CRUD: produkty (produkt powstaje automatycznie przy dodaniu oferty źródłowej albo zestawu; osobnego API do ręcznej edycji nie ma)
- [x] REST: oferty źródłowe (dodanie linkiem, lista, szczegóły, historia obserwacji, odświeżenie) `/api/supplier-offers`
- [x] Odczyt własnych ofert z Allegro Sandbox (`AllegroSalesChannel`, `GET /api/sales-channels/allegro/offers`) i lista w panelu
- [x] REST i panel: powiązania ofert (`/api/sales-offers`: wiązanie, lista, rozłączenie)
- [x] Parsowanie URL Allegro na identyfikator oferty (w atrapie)
- [x] Walidacja domen: źródło akceptuje tylko dokładnie wymienione hosty Allegro (też `business.`), schemat http/https; adresy lokalne, prywatne i podobne do prawdziwych są odrzucane (test). Aplikacja nie pobiera adresu z linku: bierze z niego tylko ID i woła stały adres API, więc przekierowania i SSRF nie dotyczą
- [x] Obsługa błędnych linków, nieobsługiwanych platform i niedostępnych ofert
- [x] Adapter odczytu Allegro (`AllegroSupplierSource`, flaga `SUPPLIER_ALLEGRO`): nazwa, cena, waluta, dostępność, liczba sztuk, EAN, czas realizacji; czyta tokenem konta dostawcy; sprawdzone na sandboxie
- [x] Serwis obserwacji: zapis `OfferObservation` tylko przy zmianie wartości (`SupplierOfferService`, historia w `SyncExecution`)
- [x] Panel: menu Integracje / Produkty; w Produktach dodawanie oferty linkiem, tabela i odświeżanie (`SupplierOffers.jsx`); symulacja ręcznie przez `/api/dev/mock-supplier/{id}`
- [x] Testy odczytu, walidacji URL i pomijania duplikatów (`MockSupplierSourceTest`, `SupplierFlowTest`, `SupplierMockDisabledTest`)

## Tydzień 2: logika cen

- [x] Kalkulator `cena = K / (1 - p - m)` na `BigDecimal` (koszt zakupu, koszty dodatkowe, marża, prowizja); zaokrąglenia zawsze w górę; netto/brutto tylko jako etykieta, bez przeliczania VAT
- [x] Walidacja `p + m < 1` i spójnej podstawy netto/brutto
- [x] Cena minimalna (Floor Price)
- [x] Zaokrąglenie `,99` i ponowna kontrola ceny minimalnej i opłacalności po zaokrągleniu
- [x] Klient NBP (kursy walut): `fx/` (tabela A, `GET /api/fx-rates`, `POST /api/fx-rates/refresh`, odświeżanie co 6 h) Sprawdzone na prawdziwym API NBP: EUR 4,4490, przeliczenie ceny dostawcy 25,00 EUR w wyliczeniu.
- [x] Zapis użytego kursu przy wyliczeniu (tabela `fx_rate`; kurs i data widoczne w wyliczeniu)
- [x] Wstrzymanie przy braku albo starym kursie (`fx.max-age-days`, domyślnie 4; brak wyliczenia = brak wysyłki)
- [x] Podgląd składników wyliczenia (rozbicie ceny)
- [x] Prowizja z Allegro (`POST /pricing/offer-fee-preview`): przycisk „Pobierz prowizję z Allegro” w „Ustawienia ceny” wylicza stawkę z kwoty prowizji (iteracyjnie, bo stawka zależy od ceny) i zapisuje ją w regule; sprawdzone na sandboxie (stawka 12,30%, wariant Smart!). Ograniczenia: API zwraca jedną kwotę (bez widełek dostawy), poza Smart! prowizja liczy się od ceny z dostawą, a opłatę Allegro za dostawę Smart! (np. 7,99 zł) wpisuje się ręcznie w koszty dodatkowe
- [x] Historia cen (przycisk „Historia” w „Ustawienia cen”: wykresy ceny dostawcy i wysłanej, oś czasu)
- [x] REST: podgląd wyliczenia dla reguły
- [x] Testy jednostkowe i graniczne (zerowe koszty, wysokie prowizje, zaokrąglenia); brak kursu dojdzie z klientem NBP
- [x] Ustawienia cen: globalne wartości domyślne (`/api/price-defaults`, migracja V5) i nadpisania per powiązanie (`/api/sales-offers/{id}/price-rule`; puste pole = wartość domyślna), lista cen (`/api/price-rules`)
- [x] Widok „Ceny” w panelu: ustawienia domyślne, tabela z wyszukiwaniem i stronicowaniem, edycja w oknie dialogowym z podglądem wyliczenia (bez wysyłki do Allegro)

## Tydzień 3: powiązanie i zapis na Allegro

- [x] `SalesChannel` dla Allegro: pobranie listy własnych ofert
- [x] REST i logika powiązania własnej oferty z ofertą źródłową
- [x] Aktualizacja ceny własnej oferty przez API Allegro (`POST /api/sales-offers/{id}/push-price`, przycisk „Zaktualizuj cenę” w „Ustawienia cen”; sprawdzone na koncie Allegro Sandbox, przycisk blokuje się, gdy cena jest już aktualna)
- [x] Aktualizacja stanu własnej oferty przez API Allegro (`POST /api/sales-offers/{id}/push-quantity`, przycisk „Zaktualizuj stan” w „Moje oferty”; sprawdzone na koncie Allegro Sandbox: stan 7 → 189, wpisy `SUCCESS` w `stock_push`)
- [x] Idempotentne ponowienia (bez podwójnych zmian): do 3 prób przy 429, 502-504 i błędach połączenia; wysyłamy konkretną wartość, więc ponowienie jest bezpieczne
- [x] Historia aktualizacji (cena: `price_push`, stan: `stock_push`; wynik i błąd z Allegro)
- [x] Historia wysyłek stanu w oknie „Historia” (obok cen, `GET /api/sales-offers/{id}/stock-pushes`)
- [x] Wstrzymanie aktualizacji przy brakujących lub nieaktualnych danych (`sync.max-observation-age`, domyślnie 6 h; licznik od ostatniego sprawdzenia oferty źródłowej)
- [x] Reakcja na zniknięcie oferty źródłowej (stan zero przy wysyłce stanu)
- [x] Testy z symulowanym API Allegro (`202`, `422`, `429`, timeout)
- [x] **Kamień milowy:** link źródła -> powiązanie -> cena i stan zaktualizowane na Allegro (sprawdzone na Allegro Sandbox)

## Tydzień 4: panel i synchronizacja w tle

### Panel React

- [x] Widok listy źródeł i dodanie źródła z URL (`SupplierOffers.jsx`)
- [x] Podgląd pobranych danych oferty źródłowej (cena, stan, czas realizacji w tabeli; historia odczytów w oknie „Historia”)
- [x] Wybór i powiązanie własnej oferty („Moje oferty”: lista źródeł, „Powiąż”, „Rozłącz”)
- [x] Edycja reguły ceny z podglądem wyliczenia
- [x] Ręczna aktualizacja oferty (cena i stan)
- [x] Historia cen i aktualizacji oraz widok błędów (okno „Historia”, lista przebiegów synchronizacji)

- [x] Zakończenie oferty na Allegro z interfejsu („Zakończ ofertę”, z potwierdzeniem; synchronizacja pomija oferty zakończone ręcznie)
- [x] Usuwanie ofert źródłowych (blokada, gdy oferta jest powiązana albo w zestawie)
- [x] Własne okna potwierdzeń i spójne kafelki z nagłówkami, podzakładki w ustawieniach cen

### Zadania w tle (`jobs`)

- [x] Cykliczne odświeżanie źródeł (`@Scheduled`; `SyncService`, `/api/sync`, panel „Synchronizacja w tle”, domyślnie wyłączone) Sprawdzone na żywo: ręczny przebieg i harmonogram co 1 min (`@Scheduled`), z automatyczną wysyłką ceny po zmianie u dostawcy.
- [x] Propagacja zmian ceny i dostępności na własne oferty (tryb „wysyłaj automatycznie”, domyślnie wyłączony) Sprawdzone na sandboxie: wysyłka po zmianie u dostawcy.
- [x] Limity zapytań osobno dla integracji: Allegro (10/s, oba konta wspólnie) i NBP (2/s), konfigurowalne przez `allegro.rate-limit-per-second` i `fx.rate-limit-per-second`; nadmiar czeka, nie jest odrzucany (`RateLimiterTest`)
- [x] Obsługa `429` i timeoutów, ponowienia z rosnącym opóźnieniem (wysyłka na Allegro i odczyt źródeł: do 3 prób, `source.retry-delay-ms`; testy `SourceRetryTest`)
- [x] Odstęp synchronizacji (od 10 s do doby) zmieniany z panelu; obowiązuje do restartu
- [x] Blokada przed równoległą synchronizacją (jeden przebieg naraz, `AtomicBoolean` w `SyncService`)
- [x] Zapis `SyncExecution` (historia uruchomień i błędów)
- [x] Pomijanie zapisów bez zmiany wartości (obserwacje zapisywane tylko przy zmianie; wysyłka ceny i stanu pomija wartość bez zmiany)
- [x] Testy zadań: blokada równoległych przebiegów i zwolnienie blokady po błędzie, błąd jednej oferty nie przerywa przebiegu, niedostępne źródło nie zmienia nic na Allegro, ponowienia przy `429` (`SyncServiceResilienceTest`, `SourceRetryTest`)

## Tydzień 5: zestawy, prognozy, weryfikacja

### Zestawy (`bundles`)

- [x] Migracja i encje zestawów (skład, ilości) — V10, `sales_offer_component`
- [x] Cena zestawu: suma (cena składnika × ilość) z przeliczeniem NBP, ta sama reguła marży/prowizji/zaokrąglenia co dla pojedynczej oferty
- [x] Dostępność zestawu `min(floor(stan / ilość))`
- [x] Wypchnięcie ceny i stanu zestawu na Allegro (też w synchronizacji w tle)
- [~] Brak składnika kończy ofertę na Allegro (polecenie publikacji END), ręczne „Wznów” i automatyczne wznawianie po 2 kolejnych przebiegach — działa w testach, do sprawdzenia na Allegro Sandbox
- [x] Ta sama oferta źródłowa może być pojedynczym powiązaniem i częścią wielu zestawów
- [x] Rabat zestawu (w %, przy składaniu i później edytowalny): obniża wyliczoną cenę, ale nigdy poniżej progu opłacalności (cena, po której po prowizji nie ma straty); cena minimalna nadal ma pierwszeństwo, a rozbicie ceny pokazuje, że rabat został ograniczony
- [ ] Wspólny zapas z rezerwacją (produkt sprzedawany osobno i w zestawie) — drugi etap
- [x] Testy dostępności i rabatu, w tym dane graniczne (`BundleDiscountTest`, `PriceCalculatorTest`): dokładnie jeden zestaw, o sztukę za mało, zerowy stan składnika, rzadszy składnik, rabat 0%, za duży rabat, błędne wartości

### Prognozy (`inventory`)

- [x] Migracja i encje historii sprzedaży i zapasu (`V12`, `sales_daily`)
- [~] Import sprzedaży z zamówień Allegro (`orders:read`): kod i testy z mockiem gotowe, nieweryfikowane na prawdziwym sandboksie (mapowanie pól `/order/checkout-forms`)
- [x] Generator danych testowych sprzedaży (trend, spadek w weekend, szum; nie nadpisuje danych z importu)
- [x] Obliczanie WMA dziennej sprzedaży (okno 14 dni, wagi liniowe)
- [x] `dni_do_wyczerpania = zapas / WMA`
- [x] Obsługa braku historii i zerowej sprzedaży
- [x] Prognoza dla stanów dostawcy tylko gdy źródło podaje liczby, oznaczana „szacunkowa"
- [x] Sygnalizacja ryzyka braków w panelu (zakładka Prognozy)
- [x] Drugi sposób liczenia: tempo spadku stanu u dostawcy z odczytów (`SupplierDepletion`), ryzyko według szybszego z dwóch, w panelu widać, który zdecydował
- [x] Prognoza w ujęciu źródłowym: wiersz to oferta dostawcy, zapas z odczytu (nie szacunek), wykres stanu w czasie, sprzedaż z powiązanych ofert (zestaw razy ilość składnika); etykieta „U źródła N szt., starczy na X dni” na liście ofert własnych
- [x] Rezerwacja stanu (dropshipping): import zamówień z Allegro (`source_order`, V13), sprzedane a niekupione u źródła sztuki pomniejszają stan oferty i zestawu, okno rezerwacji 24 h, przycisk „Kupiłem u źródła” i cofnięcie, zwolnienie rezerwacji po anulowaniu, uwzględnienie w prognozie, zakładka Zamówienia
- [~] Rezerwacja i import zamówień nieweryfikowane na prawdziwym sandboksie (pola `/order/checkout-forms`, zakres `orders:read`)

### Weryfikacja i dokumentacja

- [x] Pomiar błędu WMA względem zwykłej średniej (bez użycia danych z przyszłości)
- [x] Scenariusze błędów: niedostępne źródło (429, brak odczytu), brak lub stary kurs NBP (wstrzymanie ceny), `429`/`503`/przerwane połączenie przy wysyłce na Allegro, ponowienie nieudanej wysyłki w kolejnym przebiegu (poprawka: wcześniej ponawiane tylko po zmianie u dostawcy), podwójne oznaczenie zakupu, błąd poczty i importu zamówień nie psują przebiegu
- [x] Aktualizacja README (stan funkcji, endpointy, uruchomienie)
- [x] Dokumentacja pracy (`docs/dokumentacja.md`): architektura, algorytmy, niezawodność, testy, wyniki WMA a SMA, ograniczenia (odczyt cudzych ofert na produkcji wymaga zweryfikowanej aplikacji)

## Później: powiadomienia i alternatywy dla źródła

- [~] Powiadomienia e-mail o niskim stanie oferty źródłowej: jeden zbiorczy mail po synchronizacji (próg `NOTIFY_LOW_STOCK_UNITS` albo wysokie ryzyko z prognozy, stan po odjęciu rezerwacji), bez powtarzania, ponowny po uzupełnieniu zapasu; panel w zakładce Prognozy (wiadomość próbna, otwarte alerty). Testy z atrapą wysyłki; wysyłka przez Gmail (hasło aplikacji, port 587) potwierdzona wiadomością próbną. Do sprawdzenia: alert na prawdziwych danych. Konfiguracja poczty w `.env` (`MAIL_*`, `NOTIFY_*`), WP wymaga portu 465 i `MAIL_SSL=true`, ale logowanie przez SMTP nie powiodło się. Inne kanały (np. Telegram) jako kolejne implementacje `NotificationSender`.
- [ ] Znajdowanie zamiennika i najtańszej oferty produktu źródłowego: wyszukanie tego samego produktu u innych sprzedawców (EAN, nazwa), porównanie ceny i dostępności, propozycja przełączenia powiązania (zmianę zatwierdza użytkownik). Na produkcji odczyt cudzych ofert wymaga zweryfikowanej aplikacji, więc na początku sandbox i dane testowe

## Później: kolejne integracje

Shopify jako cel sprzedaży: rejestr kanałów (zrobione), adapter z cenami, stanami i publikacją (zrobione, do sprawdzenia na sklepie testowym), import zamówień (zrobione, do sprawdzenia na sklepie testowym). Potem eBay jako kolejny adapter `SalesChannel`.

Plan platform (do potwierdzenia z promotorem): źródła = eBay, Allegro (drugie konto), opcjonalnie Shopify; cele = Allegro Sandbox, Shopify dev store, opcjonalnie eBay Sandbox. Amazon i AliExpress to opcjonalny etap B przez zewnętrznego dostawcę danych (wymienny `SupplierSource` + fixtures).

- [ ] WooCommerce (kanał zapisu)
- [ ] Shopify Dev
- [ ] eBay Sandbox
- [ ] Amazon i AliExpress (odczyt)
