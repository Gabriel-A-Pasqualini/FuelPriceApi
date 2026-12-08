package com.fuelpriceapi.fuel.anp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fuelpriceapi.fuel.domain.FuelType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Uses small samples of the real ANP files (src/test/resources/fixtures). */
class AnpParsingTest {

    static class Collector implements AnpPriceCsvReader.Handler {
        final List<AnpPriceRow> rows = new ArrayList<>();
        final List<String> ignored = new ArrayList<>(), invalid = new ArrayList<>();
        public void row(AnpPriceRow row) { rows.add(row); }
        public void ignored(long line, String reason) { ignored.add(line + ": " + reason); }
        public void invalid(long line, String reason) { invalid.add(line + ": " + reason); }
    }

    static Collector parse(InputStream in) throws IOException {
        Collector c = new Collector();
        AnpPriceCsvReader.read(in, c);
        return c;
    }

    static InputStream fixture(String name) {
        return AnpParsingTest.class.getResourceAsStream("/fixtures/" + name);
    }

    @Test
    void parsesRealWeeklyFileWithBomCrlfAndQuotedFields() throws IOException {
        Collector c = parse(fixture("anp-precos-semanal-americana.csv"));
        assertThat(c.invalid).isEmpty();
        assertThat(c.ignored).isEmpty();
        assertThat(c.rows).hasSize(141);
        assertThat(c.rows).filteredOn(r -> r.city().equals("AMERICANA")).hasSize(136);

        // complement "LOTE: 04;" contains the delimiter inside quotes
        AnpPriceRow quoted = c.rows.stream().filter(r -> "LOTE: 04;".equals(r.complement())).findFirst().orElseThrow();
        assertThat(quoted.cnpj()).isEqualTo("07129219000134");
        assertThat(quoted.state()).isEqualTo("DF");
        assertThat(quoted.collectedOn()).isEqualTo(LocalDate.of(2026, 11, 4));

        AnpPriceRow first = c.rows.get(0);
        assertThat(first.state()).isEqualTo("SP"); // BOM did not leak into the first header
        assertThat(first.cnpj()).hasSize(14).containsOnlyDigits();
        assertThat(c.rows).extracting(AnpPriceRow::fuelType).contains(FuelType.values());
        assertThat(c.rows).filteredOn(r -> r.fuelType() == FuelType.CNG).allMatch(r -> r.unit().equals("R$ / m³"));
    }

    @Test
    void detectsLatin1InOlderFiles() throws IOException {
        Collector c = parse(fixture("anp-precos-2021-latin1.csv"));
        assertThat(c.rows).hasSize(1);
        AnpPriceRow r = c.rows.get(0);
        assertThat(r.resellerName()).isEqualTo("BEZERRA & MENDES COMERCIAL DE PETRÓLEO LTDA.");
        assertThat(r.salePrice()).isEqualByComparingTo(new BigDecimal("5.699"));
        assertThat(r.fuelType()).isEqualTo(FuelType.GASOLINE_ADDITIVE);
        assertThat(r.collectedOn()).isEqualTo(LocalDate.of(2021, 7, 1));
    }

    @Test
    void invalidRowsAreReportedNotDropped() throws IOException {
        String csv = """
                Regiao - Sigla;Estado - Sigla;Municipio;Revenda;CNPJ da Revenda;Nome da Rua;Numero Rua;Complemento;Bairro;Cep;Produto;Data da Coleta;Valor de Venda;Valor de Compra;Unidade de Medida;Bandeira
                SE;SP;AMERICANA;POSTO A; 09.157.650/0001-10;AV BRASIL;1;;CENTRO;13468-000;GASOLINA;31/02/2026;6,19;;R$ / litro;BRANCA
                SE;SP;AMERICANA;POSTO A; 09.157.650/0001-10;AV BRASIL;1;;CENTRO;13468-000;ETANOL;01/11/2026;;;R$ / litro;BRANCA
                SE;SP;AMERICANA;POSTO A;123;AV BRASIL;1;;CENTRO;13468-000;ETANOL;01/11/2026;4,19;;R$ / litro;BRANCA
                SE;SP;AMERICANA;POSTO A; 09.157.650/0001-10;AV BRASIL;1;;CENTRO;13468-000;GLP;01/11/2026;110,00;;R$ / 13 kg;BRANCA
                SE;SP;AMERICANA;POSTO A; 09.157.650/0001-10;AV BRASIL;1;;CENTRO;13468-000;GASOLINA;01/11/2026;6,19;;R$ / litro;BRANCA
                """;
        Collector c = parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
        assertThat(c.rows).hasSize(1);
        assertThat(c.invalid).hasSize(3).anyMatch(s -> s.startsWith("2:") && s.contains("date"));
        assertThat(c.ignored).hasSize(1).allMatch(s -> s.contains("GLP"));
    }

    @Test
    void rejectsFilesThatAreNotAnpPrices() {
        String csv = "a;b;c\n1;2;3\n";
        assertThatThrownBy(() -> parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(AnpPriceCsvReader.FormatException.class);
    }

    @Test
    void mapsRealRegistryResponse() throws IOException {
        AnpStation.Page page = JsonMapper.builder().build()
                .readValue(fixture("anp-revendedores-americana.json"), AnpStation.Page.class);
        assertThat(page.succeeded()).isTrue();
        assertThat(page.data()).hasSize(58);

        List<StationRecord> records = page.data().stream().map(StationRecord::from).flatMap(Optional::stream).toList();
        assertThat(records).hasSize(58);
        assertThat(records).allMatch(r -> r.city().equals("AMERICANA") && r.state().equals("SP"));
        assertThat(records).filteredOn(r -> r.location() != null).hasSize(48);
        assertThat(records).filteredOn(r -> r.location() == null)
                .allMatch(r -> r.locationValidation() == null && r.locationAccuracy() == null);

        StationRecord vox = records.stream().filter(r -> r.cnpj().equals("09157650000110")).findFirst().orElseThrow();
        assertThat(vox.street()).isEqualTo("AVENIDA BRASIL");
        assertThat(vox.addressNumber()).isEqualTo("1.789");
        assertThat(vox.postalCode()).isEqualTo("13468000");
        assertThat(vox.brand()).isEqualTo("BANDEIRA BRANCA");
        assertThat(vox.products()).contains("GASOLINA C COMUM", "ETANOL HIDRATADO COMUM");
        assertThat(vox.location().latitude()).isEqualTo(-22.7532655);
        assertThat(vox.locationObtainedOn()).isEqualTo(LocalDate.of(2023, 9, 28));
    }

    @Test
    void addressWithoutNumber() {
        assertThat(StationRecord.splitAddress("RODOVIA SP 304 KM 125")).containsExactly("RODOVIA SP 304 KM 125", null);
        assertThat(StationRecord.splitAddress("RUA X,  S/N")).containsExactly("RUA X", "S/N");
        assertThat(StationRecord.splitAddress(null)).containsExactly(null, null);
    }
}
