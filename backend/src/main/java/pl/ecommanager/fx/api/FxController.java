package pl.ecommanager.fx.api;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.ecommanager.fx.service.FxService;

/** Kursy NBP używane do przeliczania cen dostawców w obcych walutach. */
@RestController
@RequestMapping("/api/fx-rates")
class FxController {
    private final FxService service;

    FxController(FxService service) {
        this.service = service;
    }

    @GetMapping
    List<FxService.RateView> list() {
        return service.list();
    }

    @PostMapping("/refresh")
    FxService.RefreshResult refresh() {
        return service.refresh();
    }
}
