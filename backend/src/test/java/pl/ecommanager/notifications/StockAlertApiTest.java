package pl.ecommanager.notifications;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.ecommanager.catalog.model.Platform;
import pl.ecommanager.integrations.allegro.channel.AllegroSalesChannel;
import pl.ecommanager.integrations.channel.ChannelOffer;
import pl.ecommanager.notifications.service.NotificationException;
import pl.ecommanager.notifications.service.NotificationSender;

/** Powiadomienia o niskim stanie u dostawcy: kiedy alert powstaje, kiedy się powtarza, a kiedy milczymy. */
@SpringBootTest(properties = {
    "spring.config.import=",
    "spring.datasource.url=jdbc:h2:mem:stockalerts;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "allegro.client-id=test-client",
    "allegro.client-secret=test-secret",
    "allegro.user-agent=EcomManager/test",
    "allegro.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "allegro.refresh-delay-ms=86400000",
    "supplier.mock=true",
    "notifications.low-stock-units=0"
})
@AutoConfigureMockMvc
class StockAlertApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean AllegroSalesChannel channel;

    @BeforeEach
    void channelPlatform() {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
    }
    @MockitoBean NotificationSender sender;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM stock_alert");
        jdbc.update("DELETE FROM app_setting");
        jdbc.update("DELETE FROM source_order");
        jdbc.update("DELETE FROM sales_daily");
        jdbc.update("DELETE FROM price_rule");
        jdbc.update("DELETE FROM sales_offer");
        reset(sender);
        when(sender.enabled()).thenReturn(true);
        when(sender.recipientHint()).thenReturn("a***@example.com");
    }

    private String idOf(String body) {
        return body.replaceAll(".*?\"id\":(\\d+).*", "$1");
    }

    private String supplier(String externalId, int quantity) throws Exception {
        String id = idOf(mvc.perform(post("/api/supplier-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"url\":\"https://allegro.pl/oferta/x-" + externalId + "\"}")).andReturn()
                .getResponse().getContentAsString());
        mvc.perform(post("/api/dev/mock-supplier/" + externalId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":100.00,\"quantity\":" + quantity + "}")).andExpect(status().isOk());
        mvc.perform(post("/api/supplier-offers/" + id + "/refresh")).andExpect(status().isOk());
        setStock(id, quantity);
        return id;
    }

    /** Zostawia jeden odczyt dostawcy z podanym stanem (wcześniejsze wyglądałyby jak spadek). */
    private void setStock(String supplierId, int quantity) {
        jdbc.update("DELETE FROM offer_observation WHERE supplier_offer_id = ?", Long.parseLong(supplierId));
        jdbc.update("INSERT INTO offer_observation (supplier_offer_id, observed_at, status, price, currency,"
                + " available, quantity) VALUES (?, ?, 'OK', 100.00, 'PLN', TRUE, ?)", Long.parseLong(supplierId),
                OffsetDateTime.now(ZoneOffset.UTC), quantity);
    }

    /** Zapas q po spadku o 10 szt. w ciągu doby: tempo 10/dobę, więc przy q do 60 szt. ryzyko braku jest wysokie. */
    private void falling(String supplierId, int q) {
        history(supplierId, 1, q + 10, q);
    }

    private void calm(String supplierId, int q) {
        history(supplierId, 1, q, q);
    }

    private void linkedTo(String channelId, String supplierId) throws Exception {
        when(channel.platform()).thenReturn(Platform.ALLEGRO);
        when(channel.listOffers()).thenReturn(List.of(
                new ChannelOffer(channelId, "Oferta " + channelId, new BigDecimal("100.00"), "PLN", 5, "ACTIVE")));
        mvc.perform(post("/api/sales-offers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierOfferId\":" + supplierId + ",\"externalId\":\"" + channelId + "\"}"))
                .andExpect(status().isCreated());
    }

    private void check() throws Exception {
        mvc.perform(post("/api/notifications/check")).andExpect(status().isOk());
    }

    @Test
    void lowStockSendsOneDigestAndDoesNotRepeatIt() throws Exception {
        String s = supplier("8801001", 2);
        linkedTo("N1", s);
        falling(s, 2);

        check();
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(sender, times(1)).send(contains("zapas u dostawcy się kończy"), body.capture());
        org.junit.jupiter.api.Assertions.assertTrue(body.getValue().contains("8801001"));
        org.junit.jupiter.api.Assertions.assertTrue(body.getValue().contains("dostępne 2 szt."));
        org.junit.jupiter.api.Assertions.assertTrue(body.getValue().contains("Oferta N1"));

        check();
        check();
        verify(sender, times(1)).send(anyString(), anyString());
    }

    private void history(String supplierId, int stepDays, int... quantities) {
        jdbc.update("DELETE FROM offer_observation WHERE supplier_offer_id = ?", Long.parseLong(supplierId));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        for (int i = 0; i < quantities.length; i++) {
            jdbc.update("INSERT INTO offer_observation (supplier_offer_id, observed_at, status, price, currency,"
                    + " available, quantity) VALUES (?, ?, 'OK', 100.00, 'PLN', TRUE, ?)",
                    Long.parseLong(supplierId), now.minusDays((long) (quantities.length - 1 - i) * stepDays),
                    quantities[i]);
        }
    }

    @Test
    void highRiskNotifiesEvenWithPlentyInStock() throws Exception {
        String s = supplier("8801010", 20);
        linkedTo("N10", s);
        history(s, 1, 30, 25, 20); // 5 szt. dziennie, zostało 20 = ok. 4 dni

        check();

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(sender).send(contains("zapas u dostawcy się kończy"), body.capture());
        org.junit.jupiter.api.Assertions.assertTrue(body.getValue().contains("dostępne 20 szt."));
        org.junit.jupiter.api.Assertions.assertTrue(body.getValue().contains("starczy na ok. 4,0 dni"));
    }

    @Test
    void fewUnitsWithoutRiskSignalDoNotNotifyWhenFloorIsOff() throws Exception {
        String s = supplier("8801012", 2);
        linkedTo("N12", s);
        calm(s, 2); // mało sztuk, ale nic nie ubywa i nie ma sprzedaży: ryzyko niskie

        check();

        verify(sender, never()).send(anyString(), anyString());
    }

    @Test
    void slowDepletionFarAwayDoesNotNotify() throws Exception {
        String s = supplier("8801011", 20);
        linkedTo("N11", s);
        history(s, 1, 22, 21, 20); // 1 szt. dziennie = 20 dni

        check();

        verify(sender, never()).send(anyString(), anyString());
    }

    @Test
    void healthyStockSendsNothing() throws Exception {
        String s = supplier("8801002", 50);
        linkedTo("N2", s);

        check();
        verify(sender, never()).send(anyString(), anyString());
        mvc.perform(get("/api/notifications")).andExpect(status().isOk())
                .andExpect(jsonPath("$.open.length()").value(0));
    }

    @Test
    void sourceWithoutLinkedOffersIsIgnored() throws Exception {
        supplier("8801003", 0);

        check();
        verify(sender, never()).send(anyString(), anyString());
    }

    @Test
    void lowStockEscalatesToOutOfStockAndNotifiesAgain() throws Exception {
        String s = supplier("8801004", 2);
        linkedTo("N4", s);
        falling(s, 2);
        check();

        setStock(s, 0);
        check();

        verify(sender, times(1)).send(contains("zapas u dostawcy się kończy"), anyString());
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(sender, times(1)).send(contains("brak towaru"), body.capture());
        org.junit.jupiter.api.Assertions.assertTrue(body.getValue().contains("dostawca nie ma towaru"));
        mvc.perform(get("/api/notifications"))
                .andExpect(jsonPath("$.open.length()").value(1))
                .andExpect(jsonPath("$.open[0].level").value("OUT"));
    }

    @Test
    void recoveryClosesAlertAndNextDropAlertsAgain() throws Exception {
        String s = supplier("8801005", 2);
        linkedTo("N5", s);
        falling(s, 2);
        check();

        calm(s, 40);
        check();
        mvc.perform(get("/api/notifications")).andExpect(jsonPath("$.open.length()").value(0))
                .andExpect(jsonPath("$.resolved.length()").value(1));

        falling(s, 1);
        check();
        verify(sender, times(2)).send(contains("zapas u dostawcy się kończy"), anyString());
    }

    @Test
    void failedSendIsRetriedOnNextCheckAndReported() throws Exception {
        String s = supplier("8801006", 1);
        linkedTo("N6", s);
        falling(s, 1);
        doThrow(new NotificationException("serwer poczty odrzucił połączenie", null)).when(sender)
                .send(anyString(), anyString());

        mvc.perform(post("/api/notifications/check")).andExpect(status().isOk())
                .andExpect(jsonPath("$.sent").value(0))
                .andExpect(jsonPath("$.error").value(containsString("odrzucił")));
        mvc.perform(get("/api/notifications")).andExpect(jsonPath("$.open[0].notifiedAt").value((Object) null))
                .andExpect(jsonPath("$.open[0].lastError").value(containsString("odrzucił")));

        reset(sender);
        when(sender.enabled()).thenReturn(true);
        mvc.perform(post("/api/notifications/check")).andExpect(jsonPath("$.sent").value(1))
                .andExpect(jsonPath("$.error").value((Object) null));
        verify(sender, times(1)).send(anyString(), anyString());
        mvc.perform(get("/api/notifications")).andExpect(jsonPath("$.open[0].lastError").value((Object) null));
    }

    @Test
    void reservedUnitsCountAgainstAvailableStock() throws Exception {
        String s = supplier("8801007", 5);
        linkedTo("N7", s);
        falling(s, 5);
        jdbc.update("INSERT INTO source_order (external_line_id, sales_offer_id, ordered_at, quantity)"
                + " SELECT 'L-N7', id, ?, 4 FROM sales_offer WHERE external_id = 'N7'", OffsetDateTime.now(ZoneOffset.UTC));

        check();

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(sender).send(contains("zapas u dostawcy się kończy"), body.capture());
        org.junit.jupiter.api.Assertions.assertTrue(body.getValue().contains("dostępne 1 szt."));
        org.junit.jupiter.api.Assertions.assertTrue(body.getValue().contains("zarezerwowane 4"));
    }

    @Test
    void disabledChannelDoesNothingAndExplainsWhy() throws Exception {
        String s = supplier("8801008", 0);
        linkedTo("N8", s);
        when(sender.enabled()).thenReturn(false);
        when(sender.disabledReason()).thenReturn("Brak adresu odbiorcy (NOTIFY_EMAIL_TO).");

        mvc.perform(post("/api/notifications/check")).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.disabledReason").value(containsString("NOTIFY_EMAIL_TO")));
        verify(sender, never()).send(anyString(), anyString());
        mvc.perform(get("/api/notifications")).andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.open.length()").value(0));
    }

    @Test
    void testEndpointSendsSampleMessage() throws Exception {
        mvc.perform(post("/api/notifications/test")).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(containsString("a***@example.com")));
        verify(sender).send(eq("EcomManager: wiadomość próbna"), anyString());
    }

    @Test
    void testEndpointRefusesWhenNotConfigured() throws Exception {
        when(sender.enabled()).thenReturn(false);
        when(sender.disabledReason()).thenReturn("Powiadomienia są wyłączone (ustaw NOTIFY_ENABLED=true).");

        mvc.perform(post("/api/notifications/test")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("NOTIFY_ENABLED")));
    }

    @Test
    void testEndpointReportsSendFailureAsBadGateway() throws Exception {
        doThrow(new NotificationException("Nie udało się wysłać e-maila: timeout", null)).when(sender)
                .send(anyString(), anyString());

        mvc.perform(post("/api/notifications/test")).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value(containsString("timeout")));
    }

    private void saveSettings(int units, int days) throws Exception {
        mvc.perform(put("/api/notifications/settings").contentType(MediaType.APPLICATION_JSON)
                .content("{\"lowStockUnits\":" + units + ",\"riskDays\":" + days + "}")).andExpect(status().isOk());
    }

    @Test
    void longerRiskWindowFromPanelNotifiesAboutSlowDepletion() throws Exception {
        String s = supplier("8801021", 20);
        linkedTo("N21", s);
        history(s, 1, 22, 21, 20); // 1 szt. dziennie = 20 dni: poza domyślnym progiem 7 dni
        check();
        verify(sender, never()).send(anyString(), anyString());

        saveSettings(0, 30);
        check();

        verify(sender, times(1)).send(contains("zapas u dostawcy się kończy"), anyString());
    }

    @Test
    void unitFloorFromPanelNotifiesWhenFewUnitsLeft() throws Exception {
        String s = supplier("8801022", 2);
        linkedTo("N22", s);
        calm(s, 2);
        check();
        verify(sender, never()).send(anyString(), anyString());

        saveSettings(3, 7);
        check();

        verify(sender, times(1)).send(contains("zapas u dostawcy się kończy"), anyString());
    }

    @Test
    void savedSettingsAreVisibleInOverviewAndRiskDaysChangeForecast() throws Exception {
        mvc.perform(get("/api/notifications")).andExpect(jsonPath("$.lowStockUnits").value(0))
                .andExpect(jsonPath("$.riskDays").value(7));

        saveSettings(4, 21);

        mvc.perform(get("/api/notifications")).andExpect(jsonPath("$.lowStockUnits").value(4))
                .andExpect(jsonPath("$.riskDays").value(21));
        mvc.perform(get("/api/forecast")).andExpect(jsonPath("$.settings.riskDays").value(21));
    }

    @Test
    void invalidSettingsAreRejectedAndNothingIsSaved() throws Exception {
        for (String body : new String[] {"{\"lowStockUnits\":-1,\"riskDays\":7}", "{\"lowStockUnits\":0,\"riskDays\":0}",
                "{\"lowStockUnits\":0,\"riskDays\":366}", "{\"lowStockUnits\":0}", "{}"}) {
            mvc.perform(put("/api/notifications/settings").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").exists());
        }
        mvc.perform(get("/api/notifications")).andExpect(jsonPath("$.riskDays").value(7));
    }
}
