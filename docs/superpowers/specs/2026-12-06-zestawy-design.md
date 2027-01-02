# Zestawy (bundles): projekt

## Po co
Sprzedawca chce wystawić na Allegro jedną ofertę złożoną z kilku ofert źródłowych (np. latarka i baterie) i nie
liczyć ceny ani stanu ręcznie. Zestaw ma własną cenę i marżę, ustawianą tak jak dla zwykłej oferty, a gdy któregokolwiek
składnika zabraknie, oferta nie może być dostępna: musi zostać zakończona na Allegro.

## Cele
- Zestaw = jedna własna oferta w kanale + lista składników (oferta źródłowa, ilość w zestawie).
- Koszt zakupu = suma (cena składnika × ilość), z przeliczeniem walut po kursie NBP; dalej ten sam wzór z prowizją,
  marżą, ceną minimalną i zaokrągleniem co dla zwykłej oferty.
- Stan zestawu = `min(floor(stan składnika / ilość))`.
- Brak któregokolwiek składnika (stan zero, niedostępny, oferta zniknęła) = oferta kończona na Allegro, a nie stan 0.
- Ręczne wznowienie przyciskiem; automatyczne wznowienie jako przełącznik przy zestawie, domyślnie wyłączony.
- Ta sama oferta źródłowa może być jednocześnie powiązana jak dotąd (jedna zwykła oferta) i wchodzić do wielu zestawów.

## Poza zakresem (drugi etap)
- Wspólny zapas z rezerwacją (produkt sprzedawany osobno i w zestawie).
- Osobne pole rabatu: rabat to różnica między sumą cen osobno a ceną zestawu, pokazana w rozbiciu ceny.

## Podejścia
- **A. Tabela składników obok istniejących ofert (wybrane).** Najmniejsze ryzyko dla istniejącego kodu i testów.
- B. Ujednolicenie: każda oferta ma listę składników, zwykła ma jeden. Czystszy model, ale przepisanie cen, stanów,
  synchronizacji i panelu.
- C. Osobna encja zestawu z własnymi regułami i historią: duplikuje większość istniejącej logiki.

## Projekt
- Migracja V10: tabela `sales_offer_component(sales_offer_id, supplier_offer_id, quantity)`, kolumny
  `sales_offer.auto_resume`, `resume_streak`, `ended_by_system`, oraz `stock_push.action` (QUANTITY, END, ACTIVATE).
- `SalesOfferParts`: dla oferty zwraca listę (oferta źródłowa, ilość); zwykłe powiązanie = jeden składnik o ilości 1,
  dzięki czemu cena i stan mają jedną ścieżkę kodu.
- Kanał: `endOffer` i `activateOffer` (Allegro: `PUT /sale/offer-publication-commands/{id}`, działanie `END` / `ACTIVATE`).
- `BundleService`: zakończenie przy braku składnika, ręczne wznowienie, wznowienie automatyczne po dwóch kolejnych
  przebiegach synchronizacji, w których wszystkie składniki są dostępne (ochrona przed migotaniem).
- Synchronizacja: przy włączonej wysyłce obsługuje wszystkie zestawy w każdym przebiegu.
- Wznawiamy tylko oferty zakończone przez system (`ended_by_system`), nigdy te, które sprzedawca zakończył sam.

## Zostawione wykonawcy
- Opis składu zestawu w tabelach panelu.
- Teksty komunikatów.
