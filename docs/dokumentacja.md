# EcomManager: dokumentacja pracy

Dokument opisuje cel, architekturę, algorytmy, rozwiązania niezawodnościowe, sposób testowania i ograniczenia systemu EcomManager. Instrukcja uruchomienia i lista endpointów jest w [README.md](../README.md), a stan realizacji w [PLAN.md](../PLAN.md).

## 1. Cel i zakres

Sprzedawca dropshippingowy nie trzyma towaru, więc jego oferta zależy od cen i stanów u dostawcy. Ręczne pilnowanie tych danych jest czasochłonne i prowadzi do dwóch kosztownych błędów: sprzedaży po cenie, która nie pokrywa kosztu zakupu, oraz sprzedaży towaru, którego dostawca już nie ma. EcomManager automatyzuje ten przepływ dla Allegro:

1. odczyt oferty dostawcy (cena, stan, dostępność, czas realizacji),
2. wyliczenie ceny własnej oferty z kosztu, prowizji i marży,
3. wysyłka ceny i stanu na Allegro,
4. obsługa zestawów składanych z kilku ofert dostawców,
5. rezerwacja stanu dla sprzedanych, a jeszcze niekupionych sztuk,
6. prognoza wyczerpania zapasu u dostawcy i powiadomienie e-mail przy wysokim ryzyku.

Zakres obejmuje środowisko Allegro Sandbox. Nie obejmuje: logowania użytkowników, obsługi wielu sprzedawców, płatności i faktur, pracy na produkcyjnym Allegro oraz innych platform (WooCommerce, Shopify, eBay, Amazon i AliExpress są planowane jako kolejne adaptery).

## 2. Przyjęte założenia

- **Dostawca to drugie konto Allegro Sandbox.** Sprawdziłem, że API nie udostępnia cudzych ofert tokenem sprzedawcy: `GET /offers/listing` zwraca `403 AccessDenied` także z tokenem użytkownika, a `GET /offers/{id}` dla oferty z linku zwraca `406`. Dlatego źródłem jest konto dostawcy, na którym wystawiono oferty testowe, a konto sprzedażowe zapisuje oferty własne. Atrapa dostawcy (`SUPPLIER_MOCK`) służy do powtarzalnych testów i symulacji zdarzeń.
- **Oferty własne zakłada się ręcznie na Allegro.** System wiąże je ze źródłem i aktualizuje cenę oraz stan, nie tworzy nowych ofert.
- **Praca lokalna, jeden użytkownik.** Aplikacja nasłuchuje na `127.0.0.1`, bez uwierzytelniania użytkowników.
- **Pieniądze liczone na `BigDecimal`**, zaokrąglenia zawsze w górę, na korzyść sprzedawcy.
- **Kwoty brutto i netto to tylko etykieta**: system nie przelicza VAT.

## 3. Architektura

### 3.1 Warstwy i moduły

Backend to monolit Spring Boot 3.5 na Javie 21, z modułami w pakiecie `pl.ecommanager`:

| Moduł | Odpowiedzialność |
| --- | --- |
| `catalog` | Oferty źródłowe, własne, powiązania, zestawy, obserwacje i wysyłka stanu |
| `pricing` | Reguły i wartości domyślne cen, kalkulator, wysyłka ceny, prowizja z Allegro |
| `fx` | Klient NBP, kursy walut, odświeżanie co 6 h |
| `integrations` | Allegro (OAuth2 z PKCE, tokeny, odczyt źródła, kanał sprzedaży), limity zapytań, atrapa dostawcy |
| `jobs` | Synchronizacja w tle, blokada przebiegu, historia uruchomień |
| `orders` | Import zamówień, rezerwacja stanu, oznaczanie zakupu u źródła |
| `forecast` | Historia sprzedaży, WMA, tempo spadku u dostawcy, ryzyko braków, generator danych |
| `notifications` | Alerty o niskim stanie, wysyłka e-mail |

Moduły komunikują się przez interfejsy. Najważniejsze granice to `SupplierSource` (odczyt oferty dostawcy), `SalesChannel` (zapis ceny i stanu na platformie sprzedaży) i `NotificationSender` (kanał powiadomień). Kolejne platformy dodaje się jako nowe implementacje tych interfejsów, bez zmian w logice cen, zestawów i prognoz.

Warstwa dostępu do danych to Spring Data JPA z leniwym ładowaniem i `open-in-view: false`. Kontrolery zwracają błędy w jednolitej postaci `{"message": "..."}`. Frontend (React 19, Vite) komunikuje się z backendem przez proxy `/api`, co usuwa potrzebę konfiguracji CORS.

### 3.2 Model danych

Schemat tworzy 14 migracji Flyway (V1-V14), a Hibernate przy starcie tylko je weryfikuje (`ddl-auto: validate`). Główne tabele:

| Tabela | Zawartość |
| --- | --- |
| `allegro_connection` | Zaszyfrowane tokeny kont SALES i SUPPLIER |
| `product`, `supplier_offer`, `sales_offer`, `sales_offer_component` | Katalog: produkt, oferta dostawcy, oferta własna, skład zestawu |
| `offer_observation` | Historia odczytów dostawcy (zapis tylko przy zmianie) |
| `price_defaults`, `price_rule` | Globalne wartości domyślne i nadpisania per powiązanie |
| `fx_rate` | Kursy NBP i użyty kurs |
| `price_push`, `stock_push` | Historia wysyłek na Allegro, wynik i błąd |
| `sync_execution` | Historia przebiegów synchronizacji |
| `sales_daily` | Dzienna sprzedaż do prognoz |
| `source_order` | Zamówienia, rezerwacja i oznaczenie zakupu u źródła |
| `stock_alert` | Alerty o niskim stanie, stan wysyłki powiadomienia |

### 3.3 Przepływ danych w synchronizacji

Jeden przebieg `SyncService` wykonuje kolejno:

```text
import zamówień (rezerwacje)
  -> odczyt ofert dostawców (zapis obserwacji przy zmianie)
  -> wysyłka ceny i stanu na Allegro (tylko gdy wartość inna niż ostatnio wysłana)
  -> zestawy: przeliczenie ceny i dostępności, kończenie i wznawianie
  -> ocena alertów i jeden zbiorczy e-mail
```

Przebieg uruchamia harmonogram (`@Scheduled`, domyślnie wyłączony, interwał do zmiany z panelu) albo przycisk w panelu. Jednocześnie działa jeden przebieg, co chroni `AtomicBoolean`. Błąd jednej oferty jest zapisywany w historii i nie przerywa pozostałych. Źródło, którego odczyt się nie udał, jest pomijane przy wysyłce, więc awaria dostawcy nie zmienia niczego na Allegro.

### 3.4 Integracja z Allegro

- **Autoryzacja:** OAuth2 z PKCE i kontrolą parametru `state`, zakresy `profile:read`, `sale:offers:read`, `sale:offers:write`, `orders:read`. Dwie role połączenia: `SALES` i `SUPPLIER`.
- **Tokeny:** zaszyfrowane AES-256-GCM przed zapisem, nigdy nie wracają do przeglądarki. Zadanie w tle odświeża token z wyprzedzeniem, z blokadą rekordu przed równoległym odświeżaniem.
- **Limit zapytań:** jeden limiter dla obu kont (domyślnie 10/s), osobny dla NBP (2/s). Nadmiar zapytań czeka, nie jest odrzucany.
- **Bezpieczeństwo odczytu źródła:** z linku brany jest wyłącznie identyfikator oferty, a zapytanie idzie na stały adres API. Akceptowane są tylko dokładnie wymienione hosty Allegro i schematy http/https, więc przekierowania i adresy lokalne nie wchodzą w grę.

## 4. Algorytmy

### 4.1 Cena sprzedaży

Dla całkowitego kosztu `K`, prowizji `p` (ułamek ceny) i marży `m` (ułamek ceny):

```text
cena = K / (1 - p - m),    p + m < 1
```

Koszt `K` to cena dostawcy po przeliczeniu na złote według kursu NBP plus koszty dodatkowe. Kalkulator uwzględnia cenę minimalną (ma pierwszeństwo), zaokrągla w górę do groszy lub do `,99` i po zaokrągleniu sprawdza ponownie cenę minimalną i opłacalność. Wynik zawiera rozbicie na składniki, użyty kurs i jego datę.

Wyliczenie jest wstrzymywane, gdy brakuje kursu albo jest starszy niż `fx.max-age-days` (4 dni), oraz gdy odczyt dostawcy jest starszy niż `sync.max-observation-age` (6 h). Wstrzymanie oznacza brak wysyłki, a nie wysyłkę starej ceny.

### 4.2 Zestawy

Cena zestawu to suma (cena składnika razy ilość) przeliczona tą samą regułą marży, prowizji i zaokrąglenia. Dostępność zestawu wynika z najrzadszego składnika:

```text
dostępność = min po składnikach( floor(stan_składnika / ilość_w_zestawie) )
```

Rabat zestawu obniża wyliczoną cenę, ale nie poniżej progu opłacalności `koszt / (1 - prowizja)`; cena minimalna nadal ma pierwszeństwo, a rozbicie ceny pokazuje, że rabat został ograniczony. Brak składnika kończy ofertę na Allegro. Wznowienie jest ręczne albo automatyczne po dwóch kolejnych przebiegach, w których składniki są dostępne. Ta sama oferta dostawcy może być osobnym powiązaniem i częścią wielu zestawów.

### 4.3 Rezerwacja stanu

W dropshippingu towar kupuje się u dostawcy dopiero po sprzedaży, więc stan dostawcy z ostatniego odczytu zawyża dostępność o sztuki już sprzedane. Aplikacja importuje zamówienia (`source_order`), a sztuki sprzedane, lecz jeszcze nieoznaczone jako kupione u źródła, pomniejszają stan oferty i zestawów w oknie `orders.reservation-hours` (24 h). Po oknie zakłada się, że zakup nastąpił, a odczyt dostawcy już go uwzględnia. Przycisk „Kupiłem u źródła” zdejmuje rezerwację od razu i można go cofnąć, a anulowane zamówienie zwalnia rezerwację.

### 4.4 Prognoza wyczerpania zapasu

Ryzyko braku wynika z dwóch niezależnych tempa zużycia, a decyduje szybsze z nich:

1. **Tempo spadku u dostawcy** (`SupplierDepletion`): suma spadków stanu między kolejnymi odczytami podzielona przez rozpiętość odczytów w dobach, przy czym rozpiętość liczy się co najmniej jako doba, żeby dwa odczyty w odstępie minut nie dawały zawyżonego tempa. Wzrosty (uzupełnienie) są pomijane. Metoda uwzględnia wszystkich kupujących u dostawcy.
2. **Własna sprzedaż** (`WmaForecaster`): ważona średnia krocząca z ostatnich `window` dni (domyślnie 14), z wagami liniowo rosnącymi, najnowszy dzień ma największą wagę:

```text
WMA = sum( w_i * s_i ) / sum( w_i ),    w_i = 1, 2, ..., window  (od najstarszego dnia)
dni_do_wyczerpania = zapas / WMA
```

Przy braku historii prognozy nie ma, a przy zerowej sprzedaży czas do wyczerpania jest nieskończony. Poziomy ryzyka: `OUT` (brak towaru), `HIGH` (zapas na `forecast.risk-days` dni lub mniej, domyślnie 7), `MEDIUM` (do dwukrotności progu), `LOW` oraz `UNKNOWN`. Prognoza oparta o stan dostawcy jest oznaczana jako szacunkowa, gdy źródło nie podaje liczby sztuk.

### 4.5 Powiadomienia

Po każdym przebiegu synchronizacji `StockAlertService` ocenia powiązane oferty dostawców:

- poziom `OUT`, gdy dostępna liczba sztuk (stan minus rezerwacja) wynosi zero lub mniej,
- poziom `LOW`, gdy ryzyko z prognozy to `HIGH`, albo (opcjonalnie) dostępność nie przekracza progu `NOTIFY_LOW_STOCK_UNITS`.

Wysyłany jest jeden zbiorczy e-mail na przebieg. Alert nie powtarza się, dopóki stan nie zmieni poziomu: eskalacja `LOW` do `OUT` wysyła nową wiadomość, a po uzupełnieniu zapasu alert się zamyka i może otworzyć się ponownie. Nieudana wysyłka jest ponawiana przy następnym przebiegu i liczy się jako błąd synchronizacji. Źródła bez liczby sztuk i bez powiązanej oferty są pomijane. Adres odbiorcy jest maskowany w odpowiedziach API. Progi (liczba dni zapasu uznawana za wysokie ryzyko oraz opcjonalny próg sztuk) użytkownik zmienia w panelu; zapisują się w tabeli `app_setting` (migracja V15) i mają pierwszeństwo przed wartościami domyślnymi z `.env`, natomiast dane serwera poczty zostają w `.env`, żeby hasło nie trafiało do bazy.

## 5. Niezawodność

| Zagrożenie | Reakcja systemu |
| --- | --- |
| `429`, `502`-`504`, błędy połączenia przy wysyłce na Allegro | Do 3 prób z rosnącym opóźnieniem; wysyłana jest konkretna wartość, więc ponowienie jest idempotentne |
| Nieudana wysyłka | Ponowienie w kolejnym przebiegu, także gdy dostawca nic nie zmienił (porównanie z ostatnią wartością, która dotarła na Allegro) |
| Niedostępne źródło (`429`, brak odczytu) | Ponowienia odczytu, a przy porażce oferta jest pomijana w wysyłce; Allegro pozostaje bez zmian |
| Brak lub stary kurs NBP | Wstrzymanie wyliczenia i wysyłki ceny |
| Nieaktualny odczyt dostawcy | Wstrzymanie wysyłki |
| Zniknięcie oferty dostawcy | Stan zero przy wysyłce stanu |
| Błąd jednej oferty | Zapis w historii, pozostałe oferty są przetwarzane |
| Równoległe przebiegi | Blokada, drugi przebieg jest pomijany |
| Podwójne oznaczenie zakupu, błąd poczty, błąd importu zamówień | Nie przerywają przebiegu i są raportowane |
| Wygaśnięcie lub unieważnienie tokenu | Odświeżanie z blokadą; `invalid_grant` wymaga ponownej autoryzacji |

Podczas pisania scenariuszy błędów znalazłem rzeczywisty defekt: nieudana wysyłka ceny lub stanu nie była ponawiana, jeśli dostawca nie zmienił niczego w kolejnym przebiegu, bo pętla wysyłki obejmowała tylko źródła ze zmianą. Poprawka rozszerzyła pętlę na wszystkie oferty z wyłączeniem tych, których odczyt zawiódł w tym przebiegu, a idempotentne `pushPriceIfChanged` i `pushQuantityIfChanged` zapobiegają zbędnym wywołaniom.

## 6. Testowanie

Zestaw obejmuje 268 testów automatycznych (JUnit 5, MockMvc, Mockito, baza H2), wszystkie zielone. Obejmują:

- kalkulator cen i wartości graniczne (zerowe koszty, wysokie prowizje, zaokrąglenia),
- zestawy: dokładnie jeden zestaw, o sztukę za mało, zerowy stan, rzadszy składnik, rabat 0% i za duży rabat,
- WMA, tempo spadku u dostawcy, ryzyko i sprawdzenie wsteczne,
- rezerwacje i oznaczanie zakupu (w tym podwójne i nieudana aktualizacja stanu),
- synchronizację: blokadę, odporność na błąd jednej oferty, ponowienia, niedostępne źródło,
- scenariusze błędów (`ErrorScenariosTest`): ponawianie nieudanej ceny i stanu, awaria jednej oferty, brak reguły ceny,
- powiadomienia: poziomy, deduplikacja, eskalacja, wygaszenie, ponowienie po błędzie wysyłki, wyłączona funkcja,
- walidację linków źródła i adaptery z symulowanym API Allegro (`202`, `422`, `429`, timeout).

Testy używają symulowanego API Allegro i nie zależą od lokalnego `.env`; jeden z testów wymaga jawnego wyłączenia prawdziwego źródła (`supplier.allegro.enabled=false`), bo wcześniej zmienna środowiskowa `SUPPLIER_ALLEGRO=true` zmieniała jego wynik.

### Sprawdzone ręcznie na Allegro Sandbox

Odczyt oferty konta dostawcy, wyliczenie i wysyłka ceny, wysyłka stanu (np. 7 do 189, wpisy `SUCCESS` w `stock_push`), synchronizacja w tle z automatyczną wysyłką po zmianie u dostawcy, pobranie prowizji z Allegro (stawka 12,30%, wariant Smart!), kursy NBP (EUR 4,4490) oraz wysyłka e-mail przez Gmail (SMTP, port 587, hasło aplikacji).

### Sprawdzone tylko testami z atrapą

Import zamówień z `/order/checkout-forms` i rezerwacja, kończenie i wznawianie ofert przy braku składnika oraz alert e-mail na rzeczywistych danych. Mapowania pól odpowiedzi Allegro w tych miejscach nie zostały potwierdzone na prawdziwym sandboksie.

## 7. Wyniki prognozy sprzedaży (WMA a zwykła średnia)

Przyjąłem porównanie WMA ze zwykłą średnią kroczącą (SMA) o tym samym oknie 14 dni: dla każdego dnia od 15. seria jest prognozowana wyłącznie z poprzedzających dni, a miarą jest średni błąd bezwzględny (MAE). Test przeprowadziłem na danych z generatora (poziom bazowy, trend, niższa sprzedaż w weekendy, szum gaussowski), 90 dni, 76 prób na serię, uśrednione z 20 ziaren losowych.

| Trend w serii | Poziom bazowy (szt./dzień) | MAE WMA | MAE SMA | Różnica WMA względem SMA |
| --- | --- | --- | --- | --- |
| 0% | 2 | 0,781 | 0,768 | -1,8% |
| 0% | 5 | 1,362 | 1,328 | -2,6% |
| 0% | 10 | 2,220 | 2,132 | -4,1% |
| +20% | 5 | 1,467 | 1,422 | -3,2% |
| +50% | 5 | 1,604 | 1,554 | -3,2% |
| +100% | 5 | 1,860 | 1,812 | -2,7% |
| +200% | 5 | 2,403 | 2,356 | -2,0% |
| -50% | 5 | 1,111 | 1,096 | -1,4% |

**Wniosek:** na danych syntetycznych WMA wypada o około 1-4% gorzej niż zwykła średnia. Wynik jest zrozumiały: generator tworzy poziom prawie stały z losowym szumem i trendem rozłożonym liniowo przez 90 dni, więc w oknie 14 dni trend jest minimalny, a większa waga ostatnich dni tylko zwiększa wariancję prognozy. WMA powinna zyskiwać przewagę przy szybkich zmianach poziomu (nagła promocja, sezonowość), których generator nie odtwarza. Nie zakładam więc, że WMA jest lepsza; panel pozwala sprawdzić to wprost na danych rzeczywistych (`GET /api/forecast/{id}/backtest`), a decyzja o jej użyciu powinna wynikać z tego porównania. Danych sprzedaży z prawdziwego sandboksu do tego porównania nie użyłem, bo import zamówień nie został tam jeszcze zweryfikowany.

Ocena ryzyka braków korzysta dodatkowo z tempa spadku u dostawcy, które nie zależy od historii własnej sprzedaży, więc wada WMA na krótkiej lub płaskiej historii nie przekłada się bezpośrednio na alerty.

## 8. Ograniczenia i dalszy rozwój

**Ograniczenia obecnej wersji**

- Źródło musi być kontem Allegro Sandbox. Odczyt cudzych ofert na produkcji wymaga zweryfikowanej aplikacji i nie był testowany.
- Import zamówień, rezerwacja i kończenie/wznawianie ofert nie zostały potwierdzone na prawdziwym sandboksie.
- Liczba sztuk u dostawcy jest znana tylko wtedy, gdy źródło ją podaje.
- Aplikacja jest jednostanowiskowa i nie ma uwierzytelniania użytkowników; blokada przebiegu działa w obrębie jednego procesu.
- Prowizja z podglądu opłat to jedna kwota, bez widełek dostawy; poza Smart! liczy się od ceny z dostawą.
- Ustawienia powiadomień (adres, SMTP) są w `.env`, nie w aplikacji, a konta Microsoft nie działają z hasłem (wymagają OAuth2).
- Prognoza sprzedaży została oceniona na danych syntetycznych (rozdz. 7).

**Możliwe kierunki**

- Wspólny zapas z rezerwacją dla produktu sprzedawanego osobno i w zestawie.
- Wyszukiwanie zamiennika i najtańszej oferty źródłowej (EAN, nazwa) z propozycją przełączenia zatwierdzaną przez użytkownika.
- REST CRUD produktów.
- Kolejne kanały i źródła jako adaptery `SalesChannel` i `SupplierSource`: WooCommerce, Shopify, eBay, Amazon i AliExpress.
- Uwierzytelnianie użytkowników i ustawienia powiadomień w aplikacji.
