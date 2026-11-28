package pl.ecommanager.integrations.source;

import java.net.URI;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import pl.ecommanager.catalog.model.Platform;

/** Rejestr włączonych źródeł; wybiera źródło po adresie albo platformie. */
@Component
public class SupplierSources {
    private final List<SupplierSource> sources;

    SupplierSources(ObjectProvider<SupplierSource> sources) {
        this.sources = sources.orderedStream().toList();
    }

    public SupplierSource resolve(URI url) {
        return sources.stream().filter(source -> source.supports(url)).findFirst()
                .orElseThrow(() -> new InvalidSourceUrlException("Nieobsługiwana platforma lub adres oferty."));
    }

    public SupplierSource forPlatform(Platform platform) {
        return sources.stream().filter(source -> source.platform() == platform).findFirst()
                .orElseThrow(() -> new IllegalStateException("Źródło dla platformy " + platform + " jest wyłączone."));
    }
}
