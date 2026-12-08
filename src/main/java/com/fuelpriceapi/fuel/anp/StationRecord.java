package com.fuelpriceapi.fuel.anp;

import com.fuelpriceapi.fuel.domain.BrazilianFormats;
import com.fuelpriceapi.fuel.domain.Cnpj;
import com.fuelpriceapi.fuel.domain.GeoPoint;
import com.fuelpriceapi.fuel.domain.Text;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Normalized station ready to be upserted into gas_station. */
public record StationRecord(
        String cnpj, String legalName, String brand,
        String street, String addressNumber, String complement, String neighborhood,
        String city, String state, String postalCode,
        GeoPoint location, String locationValidation, String locationAccuracy,
        LocalDate locationObtainedOn, String locationSource,
        String registrationStatus, String anpAuthorization, String anpSimpCode,
        List<String> products) {

    /** Returns empty when the record lacks a valid CNPJ, name, city or state. */
    public static Optional<StationRecord> from(AnpStation s) {
        Optional<String> cnpj = Cnpj.normalize(s.cnpj());
        String name = Text.blankToNull(s.razaoSocial());
        String city = Text.normalizeKey(Text.blankToNull(s.municipio()));
        String state = Text.normalizeKey(Text.blankToNull(s.uf()));
        if (cnpj.isEmpty() || name == null || city == null || state == null || state.length() != 2) {
            return Optional.empty();
        }
        String[] address = splitAddress(s.endereco());
        GeoPoint point = GeoPoint.parse(s.latitude(), s.longitude()).orElse(null);
        String cep = s.cep() == null ? null : s.cep().replaceAll("\\D", "");
        List<String> products = s.produtos() == null ? List.of()
                : s.produtos().stream().map(AnpStation.Product::produto)
                        .map(Text::blankToNull).filter(Objects::nonNull).distinct().sorted().toList();
        return Optional.of(new StationRecord(
                cnpj.get(), name, Text.blankToNull(s.distribuidora()),
                address[0], address[1], Text.blankToNull(s.complemento()), Text.blankToNull(s.bairro()),
                city, state, cep == null || cep.length() != 8 ? null : cep,
                point,
                point == null ? null : Text.blankToNull(s.validacao()),
                point == null ? null : Text.blankToNull(s.estimativaAcuracia()),
                point == null ? null : BrazilianFormats.parseDateOrNull(s.dataObtencao()),
                point == null ? null : Text.blankToNull(s.origemInformacao()),
                Text.blankToNull(s.situacaoConstatada()),
                Text.blankToNull(s.autorizacao()), Text.blankToNull(s.codigoSIMP()),
                products));
    }

    /** ANP sends "AVENIDA BRASIL,  1.789": street and number separated by the last comma. */
    static String[] splitAddress(String endereco) {
        String full = Text.blankToNull(endereco);
        if (full == null) return new String[] {null, null};
        int comma = full.lastIndexOf(',');
        if (comma < 0) return new String[] {full, null};
        return new String[] {Text.blankToNull(full.substring(0, comma)), Text.blankToNull(full.substring(comma + 1))};
    }
}
