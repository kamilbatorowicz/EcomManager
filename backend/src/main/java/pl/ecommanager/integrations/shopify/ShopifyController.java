package pl.ecommanager.integrations.shopify;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/integrations/shopify")
class ShopifyController {
    private final ShopifySalesChannel channel;

    ShopifyController(ShopifySalesChannel channel) {
        this.channel = channel;
    }

    @GetMapping("/status")
    ResponseEntity<ShopifySalesChannel.Status> status() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(channel.status());
    }
}
