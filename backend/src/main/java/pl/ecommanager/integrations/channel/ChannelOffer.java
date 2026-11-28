package pl.ecommanager.integrations.channel;

import java.math.BigDecimal;

public record ChannelOffer(String externalId, String title, BigDecimal price, String currency, Integer quantity) {
}
