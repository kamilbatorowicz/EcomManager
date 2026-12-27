# EcomManager

System webowy do automatyzacji sprzedaży wielokanałowej w modelu dropshippingu: odczytuje oferty dostawcy, wylicza cenę według reguł biznesowych, aktualizuje własne oferty na Allegro, prowadzi zestawy, prognozuje wyczerpanie zapasu u dostawcy i wysyła powiadomienia e-mail. Projekt realizowany w ramach pracy inżynierskiej. Szczegóły techniczne, algorytmy i wyniki opisuje [dokumentacja pracy](docs/dokumentacja.md).

## Cel i przepływ

Aplikacja ogranicza ręczne aktualizacje ofert i ryzyko sprzedaży towaru, którego dostawca już nie ma. Dostawcą jest oferta na innym koncie Allegro Sandbox. Własne oferty zakładasz ręcznie na koncie sprzedażowym.

1. Dodajesz link do oferty dostawcy. System odczytuje cenę, stan, dostępność, EAN i czas realizacji i zapisuje historię zmian.
2. Wiążesz ofertę dostawcy ze swoją ofertą na Allegro (pojedynczo albo jako zestaw z kilku źródeł) i ustalasz regułę ceny.
3. System wylicza cenę i wysyła cenę oraz stan na Allegro, ręcznie albo automatycznie po synchronizacji w tle.
4. Sprzedane, a jeszcze niekupione u dostawcy sztuki rezerwują jego stan, żeby nie sprzedać więcej, niż można kupić.
5. Prognoza pokazuje, na ile dni starczy zapasu u dostawcy, a przy wysokim ryzyku braku przychodzi e-mail.

## Stan projektu

Działa pełny przepływ dla Allegro Sandbox: źródło, powiązanie, cena, wysyłka ceny i stanu, zestawy, synchronizacja w tle, prognozy, rezerwacje i powiadomienia. Część funkcji jest sprawdzona tylko automatycznymi testami z atrapą API (import zamówień i rezerwacja, kończenie i wznawianie ofert). Pełną listę zadań i ich stan (`[x]`, `[~]`, `[ ]`) zawiera [PLAN.md](PLAN.md). Kolejne platformy (WooCommerce, Shopify, eBay, Amazon i AliExpress) są planowane jako nowe adaptery.

## Funkcje

### Odczyt źródła

- Dodanie oferty dostawcy po linku do Allegro Sandbox. Aplikacja bierze z linku tylko identyfikator oferty i woła stały adres API, więc przekierowania i zapytania do adresów lokalnych nie dotyczą. Akceptowane są wyłącznie dokładnie wymienione hosty Allegro.
- Nazwa, cena, waluta, dostępność, liczba sztuk, EAN i czas realizacji. Obserwacja jest zapisywana tylko przy zmianie wartości.
- Atrapa dostawcy (`SUPPLIER_MOCK=true`) do testów i symulacji zdarzeń: zmiana ceny, stan zero, usunięta oferta, odpowiedź `429`.

### Dynamiczne ustalanie cen

- Koszt zakupu, koszty dodatkowe, marża i prowizja. Zaokrąglenia zawsze w górę, opcjonalnie do `,99`, z ponowną kontrolą ceny minimalnej.
- Przewalutowanie według kursów NBP, zapis użytego kursu. Brak lub stary kurs (`fx.max-age-days`, domyślnie 4 dni) wstrzymuje wyliczenie i wysyłkę.
- Prowizja pobierana z Allegro (podgląd opłat), podgląd składników wyliczenia, historia cen.
- Ustawienia domyślne i nadpisania dla każdego powiązania.

W uproszczonym modelu `K` to całkowity koszt, `p` prowizja proporcjonalna do ceny, a `m` marża od ceny sprzedaży:

```text
cena = K / (1 - p - m)
```

Wymagane jest `p + m < 1`. Do obliczeń pieniężnych służy `BigDecimal`.

### Zestawy

- Składniki z liczbą sztuk, cena z sumy składników według tej samej reguły co pojedyncza oferta, rabat zestawu ograniczony progiem opłacalności.
- Dostępność zestawu: `min(floor(stan_składnika / liczba_sztuk_w_zestawie))`.
- Brak składnika kończy ofertę na Allegro, a wznowienie jest ręczne albo automatyczne po dwóch kolejnych poprawnych przebiegach.

### Zamówienia i rezerwacja

- Import zamówień z Allegro (zakres `orders:read`). Sprzedana, a niekupiona u źródła sztuka pomniejsza stan oferty i zestawów w oknie `orders.reservation-hours` (domyślnie 24 h).
- Zakładka Zamówienia: przycisk „Kupiłem u źródła” i cofnięcie, anulowane zamówienia zwalniają rezerwację.

### Prognozy zapasu

- Dwa tempa wyczerpania: spadek stanu z odczytów dostawcy (uwzględnia wszystkich kupujących) oraz własna sprzedaż z powiązanych ofert (ważona średnia krocząca WMA z ostatnich `forecast.window-days` dni, domyślnie 14, nowsze dni liczą się bardziej). O ryzyku decyduje szybsze z nich.
- Ryzyko: brak, wysokie (zapas na nie więcej niż `forecast.risk-days` dni, domyślnie 7), średnie (do dwukrotności progu), niskie, brak danych.
- Sprawdzenie trafności prognozy sprzedaży na danych historycznych (porównanie WMA ze zwykłą średnią), bez użycia danych z przyszłości.

### Synchronizacja w tle

- Cykliczne odświeżanie źródeł, kolejność przebiegu: zamówienia, odczyt dostawców, wysyłka cen i stanów, zestawy, powiadomienia. Domyślnie wyłączona, interwał zmieniany w panelu.
- Limity zapytań osobno dla integracji (Allegro i NBP), do 3 prób przy `429`, `502-504` i błędach połączenia z rosnącym opóźnieniem.
- Nieudana wysyłka na Allegro jest ponawiana w kolejnym przebiegu, także gdy dostawca nic nie zmienił. Wysyłka jest idempotentna: porównuje z ostatnią wartością, która dotarła.
- Blokada równoległych przebiegów, historia uruchomień i błędów, pomijanie zapisów bez zmiany.

### Powiadomienia e-mail

Po synchronizacji system wysyła jeden zbiorczy e-mail, gdy dla powiązanego źródła prognoza pokazuje wysokie ryzyko braku albo zapas wynosi zero (po odjęciu rezerwacji). Ten sam alert nie jest wysyłany ponownie. Wraca po uzupełnieniu zapasu i ponownym spadku albo gdy ryzyko wysokie zamieni się w brak towaru. Nieudana wysyłka jest ponawiana przy następnej synchronizacji. W zakładce Prognozy jest wiadomość próbna, lista otwartych alertów i formularz progów: liczba dni zapasu (to także próg wysokiego ryzyka w prognozach) oraz opcjonalnie liczba sztuk. Progi zapisują się w bazie (tabela `app_setting`) i mają pierwszeństwo przed wartościami z `.env`.

## Stack technologiczny

| Obszar | Technologia | Zastosowanie |
| --- | --- | --- |
| Backend | Java 21, Spring Boot 3.5 | REST API i logika biznesowa |
| Dane | Spring Data JPA, PostgreSQL 16, Flyway | Katalog, historia, migracje schematu (V1-V14) |
| Zadania w tle | Spring `@Scheduled` | Synchronizacja, odświeżanie kursów i tokenów |
| Klient HTTP | Spring RestClient | Allegro i NBP |
| Poczta | Spring Mail (SMTP) | Powiadomienia |
| Frontend | React 19, Vite 7, Tailwind CSS 4 | Panel zarządzania, własne style w `frontend/src/styles.css` |
| Środowisko | Docker Compose | Lokalna baza PostgreSQL |
| Testy | JUnit 5, MockMvc, Mockito, H2 | Testy jednostkowe i integracyjne |

## Uruchomienie lokalne

### Wymagania

- Docker i Docker Compose v2 (baza PostgreSQL).
- Java 21 i Maven 3.6.3+ (backend).
- Node.js 22.12+ albo 20.19+ z npm (frontend).
- Konto deweloperskie Allegro Sandbox oraz dwa konta testowe: sprzedażowe i dostawcy.

### 1. Ustawienia środowiska

```powershell
Copy-Item .env.example .env
```

Linux/macOS: `cp .env.example .env`. Zmień przykładowe hasła w `.env`. Plik jest pomijany przez Git. Zmiana hasła po inicjalizacji bazy nie zmienia hasła w istniejącej bazie. Backend uruchamiany z katalogu `backend` czyta `../.env`, zmienne środowiskowe mają pierwszeństwo.

### 2. Baza danych

```sh
docker compose up -d
docker compose ps
```

PostgreSQL działa tylko na `127.0.0.1`, dane są w nazwanym wolumenie.

### 3. Backend

```sh
cd backend
mvn spring-boot:run
```

Backend działa na `127.0.0.1:8080`. Kontrola stanu: [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health). Flyway uruchamia migracje podczas startu, a Hibernate sprawdza ich zgodność z encjami.

### 4. Frontend

```sh
cd frontend
npm ci
npm run dev
```

Panel: [http://localhost:5173](http://localhost:5173). Vite przekazuje `/api` do lokalnego backendu, więc nie jest potrzebna konfiguracja CORS. Po zmianie portu backendu dostosuj proxy w `frontend/vite.config.js`.

### 5. Połączenie z Allegro Sandbox

1. W aplikacji zarejestrowanej w Allegro Sandbox wybierz autoryzację przez przeglądarkę i dodaj dokładny adres przekierowania `http://localhost:8080/api/integrations/allegro/callback`.
2. Włącz zakresy: `allegro:api:profile:read`, `allegro:api:sale:offers:read`, `allegro:api:sale:offers:write` i `allegro:api:orders:read`. Po zmianie zakresów połącz konto ponownie.
3. W `.env` ustaw `ALLEGRO_CLIENT_ID`, `ALLEGRO_CLIENT_SECRET` i `ALLEGRO_USER_AGENT`.
4. Ustaw `ALLEGRO_TOKEN_ENCRYPTION_KEY` jako klucz Base64 z 32 losowych bajtów: `[Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))`. Zachowaj go razem z konfiguracją. Jego zmiana wymaga ponownego połączenia kont.
5. Uruchom backend i frontend, w panelu kliknij **Połącz z Allegro Sandbox** i zaloguj się na konto sprzedażowe. Konto dostawcy połącz w osobnym oknie prywatnym przeglądarki, aby zalogować się na drugie konto Allegro. Cały proces wykonuj z hosta `localhost`, aby zachować ciasteczko sesji.
6. Do czytania ofert dostawcy ustaw `SUPPLIER_ALLEGRO=true` i `SUPPLIER_MOCK=false`. Bez prawdziwego źródła użyj atrapy (`SUPPLIER_MOCK=true`).

Tokeny są szyfrowane AES-256-GCM przed zapisem w bazie i nigdy nie wracają do przeglądarki. Zadanie w tle odświeża token na dwie minuty przed wygaśnięciem, z blokadą rekordu przed równoległym odświeżaniem. Odpowiedź `invalid_grant` wymaga ponownej autoryzacji.

### 6. Powiadomienia e-mail (opcjonalnie)

Ustaw w `.env`: `NOTIFY_ENABLED=true`, `NOTIFY_EMAIL_TO`, `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD` oraz opcjonalnie `NOTIFY_EMAIL_FROM`. Zestaw dla Gmaila (wymaga hasła aplikacji, czyli włączonej weryfikacji dwuetapowej):

```dotenv
NOTIFY_ENABLED=true
NOTIFY_EMAIL_TO=twoj.adres@gmail.com
MAIL_HOST=smtp.gmail.com
MAIL_PORT=587
MAIL_SSL=false
MAIL_STARTTLS=true
MAIL_USERNAME=twoj.adres@gmail.com
MAIL_PASSWORD=<hasło aplikacji>
```

Dla portu 465 ustaw `MAIL_SSL=true` i `MAIL_STARTTLS=false`. Po zapisaniu `.env` uruchom backend ponownie, a w zakładce Prognozy kliknij „Wyślij wiadomość próbną”. Konta Microsoft (outlook.com, hotmail.com) wymagają OAuth2 i nie działają z hasłem.

## Konfiguracja

Pełny wzór z komentarzami jest w `.env.example`. Najważniejsze zmienne:

| Zmienna | Domyślnie | Znaczenie |
| --- | --- | --- |
| `POSTGRES_*` | zob. `.env.example` | Baza danych |
| `ALLEGRO_CLIENT_ID`, `ALLEGRO_CLIENT_SECRET`, `ALLEGRO_USER_AGENT`, `ALLEGRO_TOKEN_ENCRYPTION_KEY` | puste | Dane aplikacji Allegro i klucz szyfrowania tokenów |
| `ALLEGRO_DEBUG` | `false` | Endpointy diagnostyczne `/api/integrations/allegro/debug/*` |
| `SUPPLIER_MOCK` | `false` | Atrapa dostawcy |
| `SUPPLIER_ALLEGRO` | `false` | Prawdziwe źródło z Allegro Sandbox (konto dostawcy) |
| `SYNC_ENABLED`, `SYNC_AUTO_PUSH`, `SYNC_INTERVAL_MINUTES` | `false`, `false`, `30` | Synchronizacja w tle, automatyczna wysyłka, odstęp |
| `FORECAST_WINDOW_DAYS`, `FORECAST_RISK_DAYS`, `FORECAST_MIN_RELIABLE_DAYS` | `14`, `7`, `7` | Okno WMA, próg wysokiego ryzyka, minimum dni historii |
| `FORECAST_GENERATOR` | `true` | Generator danych testowych sprzedaży (wyłącz poza developmentem) |
| `ORDERS_RESERVATION_HOURS` | `24` | Okno rezerwacji sprzedanej, a niekupionej sztuki |
| `NOTIFY_*`, `MAIL_*` | wyłączone | Powiadomienia e-mail |

Odstęp synchronizacji można zmienić z panelu (od 10 s do doby, do restartu). Nieaktualna obserwacja dostawcy (starsza niż `sync.max-observation-age`, 6 h) wstrzymuje wysyłkę ceny i stanu.

## Panel

- **Integracje:** połączenie kont Allegro Sandbox (sprzedażowe i dostawcy) i synchronizacja w tle.
- **Produkty:** zakładki Oferty źródłowe, Moje oferty (powiązania, zestawy, wysyłka stanu, kończenie ofert), Zamówienia, Ustawienia cen (reguły, podgląd, historia, wysyłka ceny) i Prognozy (ryzyko braków, wykres stanu, powiadomienia).

## API

Wszystkie endpointy są pod `/api` i zwracają JSON. Błędy mają postać `{"message": "..."}`.

| Obszar | Endpointy |
| --- | --- |
| Allegro | `GET /integrations/allegro/status?role=SALES\|SUPPLIER`, `POST .../authorize?role=...`, `DELETE .../connection`, `GET .../callback` |
| Oferty źródłowe | `POST/GET /supplier-offers`, `GET/DELETE /supplier-offers/{id}`, `GET .../{id}/observations`, `POST .../{id}/refresh` |
| Własne oferty | `GET /sales-channels/allegro/offers`, `POST .../offers/{externalId}/end` |
| Powiązania i zestawy | `POST/GET /sales-offers`, `DELETE /sales-offers/{id}`, `POST /sales-offers/bundle`, `POST .../{id}/resume`, `PUT .../{id}/discount`, `PUT .../{id}/auto-resume` |
| Wysyłka na Allegro | `POST /sales-offers/{id}/push-price`, `GET .../price-pushes`, `POST .../push-quantity`, `GET .../stock-pushes` |
| Ceny | `GET/PUT /price-defaults`, `POST /price-defaults/preview`, `GET /price-rules`, `GET/PUT/DELETE /sales-offers/{id}/price-rule`, `POST .../price-rule/preview`, `POST .../price-rule/fetch-commission` |
| Kursy NBP | `GET /fx-rates`, `POST /fx-rates/refresh` |
| Synchronizacja | `GET/PUT /sync`, `POST /sync/run`, `GET /sync/executions` |
| Zamówienia | `GET /orders`, `POST /orders/import`, `POST/DELETE /orders/{id}/purchase` |
| Prognozy | `GET /forecast`, `GET /forecast/{supplierOfferId}/backtest`, `POST /forecast/generate`, `POST /forecast/import` |
| Powiadomienia | `GET /notifications`, `PUT /notifications/settings`, `POST /notifications/check`, `POST /notifications/test` |
| Tylko `SUPPLIER_MOCK=true` | `GET/POST/DELETE /dev/mock-supplier/{id}` |

## Testy i budowanie

```sh
cd backend
mvn test        # testy; mvn package buduje też plik JAR w backend/target
cd ../frontend
npm run build   # pliki w frontend/dist
```

Testy używają osobnej bazy H2 i symulowanego API Allegro, bez danych z lokalnego `.env`. Obejmują ceny i zaokrąglenia, zestawy, WMA i prognozy, rezerwacje, synchronizację i scenariusze błędów (niedostępne źródło, brak kursu, `429`, przerwane połączenie, ponowienia) oraz powiadomienia. Proxy Vite działa tylko podczas developmentu, a wdrożenie wymaga serwera WWW przekazującego `/api` do backendu oraz osobnej konfiguracji dostępu i uwierzytelniania. Obecna wersja jest przeznaczona do pracy lokalnej.

## Ograniczenia

- Dostawca musi być drugim kontem Allegro Sandbox. Publiczny zasób pobrania cudzej oferty nie jest dostępny: `GET /offers/{id}` zwraca `406`, a `GET /offers/listing` `403` także z tokenem użytkownika. Na produkcji odczyt cudzych ofert wymaga zweryfikowanej aplikacji.
- Import zamówień, rezerwacja oraz kończenie i wznawianie ofert są sprawdzone testami z atrapą, ale nie na prawdziwym sandboksie.
- Liczba sztuk u dostawcy jest zapisywana tylko wtedy, gdy źródło ją udostępnia.
- Aplikacja jest jednostanowiskowa: bez logowania użytkowników i bez koordynacji wielu instancji. Blokada przebiegu synchronizacji działa w obrębie jednego procesu.
- Prowizja z podglądu opłat Allegro to jedna kwota bez widełek dostawy, a poza Smart! liczy się od ceny z dostawą.

## Struktura repozytorium

```text
EcomManager/
├── backend/
│   ├── pom.xml
│   └── src/main/java/pl/ecommanager/
│       ├── catalog/         oferty źródłowe, własne, zestawy, wysyłka stanu
│       ├── pricing/         reguły i wyliczanie cen, wysyłka ceny
│       ├── fx/              kursy NBP
│       ├── integrations/    Allegro (OAuth, odczyt źródła, kanał sprzedaży), limity zapytań, atrapa
│       ├── jobs/            synchronizacja w tle i historia przebiegów
│       ├── orders/          zamówienia i rezerwacja
│       ├── forecast/        historia sprzedaży, WMA, spadek u dostawcy, ryzyko
│       └── notifications/   alerty i wysyłka e-mail
├── frontend/                panel React (Vite)
├── docs/                    dokumentacja pracy
├── compose.yaml
├── .env.example
├── PLAN.md                  plan i stan realizacji
└── README.md
```

## Obsługa środowiska

```sh
docker compose logs -f
docker compose stop
docker compose start
docker compose down      # usuwa kontenery, zachowuje dane
docker compose down -v   # usuwa także wolumen z lokalną bazą
```
