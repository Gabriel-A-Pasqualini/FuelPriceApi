package com.fuelpriceapi.fuel.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fuelpriceapi.fuel.anp.AnpPriceCsvReader;
import com.fuelpriceapi.fuel.anp.AnpPriceRow;
import com.fuelpriceapi.fuel.anp.AnpStation;
import com.fuelpriceapi.fuel.anp.StationRecord;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls the real ANP servers. Excluded from the default build; run with:
 * mvn test -Dgroups=external -Dtest.excludedGroups=
 */
@Tag("external")
class AnpLiveSourcesExternalTest {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    private InputStream get(String url) throws Exception {
        HttpResponse<InputStream> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(120))
                .header("User-Agent", "FuelPrice-POC/0.1 (open-data research)").build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(r.statusCode()).isEqualTo(200);
        return r.body();
    }

    @Test
    void registryApiReturnsAmericanaWithCoordinates() throws Exception {
        AnpStation.Page page = JsonMapper.builder().build().readValue(
                get("https://revendedoresapi.anp.gov.br/v1/combustivel?uf=SP&municipio=AMERICANA"), AnpStation.Page.class);
        List<StationRecord> records = page.data().stream().map(StationRecord::from).flatMap(Optional::stream).toList();
        assertThat(records).hasSizeGreaterThan(30);
        assertThat(records.stream().filter(r -> r.location() != null).count()).isGreaterThan(records.size() / 2);
    }

    @Test
    void weeklyPriceFileIsParseable() throws Exception {
        List<AnpPriceRow> rows = new ArrayList<>();
        List<String> invalid = new ArrayList<>();
        try (InputStream in = get("https://www.gov.br/anp/pt-br/centrais-de-conteudo/dados-abertos/arquivos/shpc/qus/ultimas-4-semanas-gasolina-etanol.csv")) {
            AnpPriceCsvReader.read(in, new AnpPriceCsvReader.Handler() {
                public void row(AnpPriceRow row) { rows.add(row); }
                public void ignored(long line, String reason) {}
                public void invalid(long line, String reason) { invalid.add(reason); }
            });
        }
        assertThat(rows).hasSizeGreaterThan(10_000);
        assertThat(invalid.size()).isLessThan(rows.size() / 100);
        assertThat(rows).anyMatch(r -> r.city().equals("AMERICANA"));
    }
}
