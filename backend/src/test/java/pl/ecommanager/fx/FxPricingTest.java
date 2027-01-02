package pl.ecommanager.fx;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.catalog.model.ObservationStatus;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.catalog.persistence.OfferObservation;
import pl.ecommanager.catalog.persistence.OfferObservationRepository;
import pl.ecommanager.catalog.persistence.SupplierOfferRepository;
import pl.ecommanager.fx.persistence.FxRate;
import pl.ecommanager.fx.persistence.FxRateRepository;
import pl.ecommanager.integrations.allegro.channel.AllegroSalesChannel;
import pl.ecommanager.integrations.channel.ChannelOffer;

@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:fxpricing;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "supplier.mock=true",
    "fx.currencies=EUR,USD",
    "fx.max-age-days=4",
    "fx.refresh.enabled=false"
})
@AutoConfigureMockMvc
class FxPricingTest {
    private static final String RULE = "{\"additionalCosts\":0,\"marginPercent\":20,\"commissionPercent\":10,"
            + "\"floorPrice\":null,\"rounding\":\"NONE\",\"priceBasis\":\"GROSS\"}";

    @Autowired MockMvc mvc;
    @Autowired FxRateRepository rates;
    @Autowired OfferObservationRepository observations;
    @Autowired SupplierOfferRepository suppliers;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    /** Powiązanie, w którym najnowszy odczyt dostawcy to 25 EUR. */
    private String linkedInEur(String supplierExternalId, String channelId) throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Moja", new BigDecimal("200.00"), "PLN", 4, "ACTIVE")));
        String supplier = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + supplierExternalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        var offer = suppliers.findById(Long.parseLong(supplier)).orElseThrow();
        var eur = new OfferObservation();
        eur.setSupplierOffer(offer);
        eur.setObservedAt(Instant.now().plusSeconds(60));
        eur.setStatus(ObservationStatus.OK);
        eur.setPrice(new BigDecimal("25.00"));
        eur.setCurrency("EUR");
        eur.setAvailable(true);
        eur.setQuantity(5);
        observations.save(eur);
        String id = idOf(mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplier + ",\"externalId\":\"" + channelId + "\"}"))
                .andReturn().getResponse().getContentAsString());
        mvc.perform(put("/api/sales-offers/" + id + "/price-rule").contentType(MediaType.APPLICATION_JSON)
                .content(RULE)).andExpect(status().isOk());
        return id;
    }

    private void rate(String currency, String value, LocalDate day) {
        var r = new FxRate();
        r.setCurrency(currency);
        r.setRate(new BigDecimal(value));
        r.setEffectiveDate(day);
        r.setFetchedAt(Instant.now());
        rates.save(r);
    }

    @Test
    void convertsSupplierPriceWithStoredRateAndShowsIt() throws Exception {
        rate("EUR", "4.3000", LocalDate.now());
        String id = linkedInEur("3330001", "F1");

        // 25 EUR * 4.30 = 107.50 zł; cena = 107.50 / (1 - 0.10 - 0.20) = 153.5714 -> 153.58
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.calculationError").doesNotExist())
                .andExpect(jsonPath("$.calculation.purchasePrice").value(107.5))
                .andExpect(jsonPath("$.calculation.price").value(153.58))
                .andExpect(jsonPath("$.fx.currency").value("EUR"))
                .andExpect(jsonPath("$.fx.rate").value(4.3))
                .andExpect(jsonPath("$.fx.originalPrice").value(25.0));
        mvc.perform(get("/api/price-rules"))
                .andExpect(jsonPath("$[?(@.salesOfferId==" + id + ")].fx.rate").value(4.3));
    }

    @Test
    void holdsCalculationWhenRateIsMissingOrTooOld() throws Exception {
        String id = linkedInEur("3330002", "F2");
        rate("USD", "4.0000", LocalDate.now());

        // brak kursu EUR
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation").doesNotExist())
                .andExpect(jsonPath("$.calculationError").value(org.hamcrest.Matchers.containsString("EUR")));

        // kurs starszy niż dopuszczalny wiek
        rate("EUR", "4.3000", LocalDate.now().minusDays(10));
        mvc.perform(get("/api/sales-offers/" + id + "/price-rule"))
                .andExpect(jsonPath("$.calculation").doesNotExist())
                .andExpect(jsonPath("$.calculationError").value(org.hamcrest.Matchers.containsString("Odśwież kursy")));
    }
}
