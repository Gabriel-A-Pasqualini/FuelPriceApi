package com.fuelpriceapi.fuel.anp;

import com.fuelpriceapi.fuel.FuelProperties;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/** Reads the public ANP reseller registry (no authentication, 5000 records per page). */
@Component
public class AnpRevendedoresClient {

    private final AnpHttp http;
    private final String baseUrl;

    public AnpRevendedoresClient(AnpHttp http, FuelProperties properties) {
        this.http = http;
        this.baseUrl = properties.anp().revendedoresUrl();
    }

    /**
     * Fetches every page for the given filter and hands each page to {@code pageConsumer}.
     * @param uf two-letter state or null; municipio requires uf.
     */
    public void fetchAll(String uf, String municipio, Consumer<List<AnpStation>> pageConsumer) {
        int page = 1, totalPages = 1;
        do {
            URI uri = uri(uf, municipio, page);
            AnpStation.Page response = http.getJson(uri, AnpStation.Page.class);
            if (!response.succeeded()) {
                throw new IllegalStateException("ANP registry rejected " + uri + ": " + response.title() + " " + response.errors());
            }
            if (response.data() == null || response.data().isEmpty()) return;
            pageConsumer.accept(response.data());
            if (response.searchPageFilter() != null) totalPages = response.searchPageFilter().totalPagina();
            page++;
        } while (page <= totalPages);
    }

    public URI uri(String uf, String municipio, int page) {
        StringBuilder sb = new StringBuilder(baseUrl).append("?numeropagina=").append(page);
        if (uf != null) sb.append("&uf=").append(enc(uf));
        if (municipio != null) sb.append("&municipio=").append(enc(municipio));
        return URI.create(sb.toString());
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }
}
