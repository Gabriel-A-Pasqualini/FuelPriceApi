package com.fuelpriceapi.fuel.anp;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** One record of GET https://revendedoresapi.anp.gov.br/v1/combustivel (field names as returned by ANP). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AnpStation(
        String codigoSIMP,
        String autorizacao,
        String razaoSocial,
        String cnpj,
        String endereco,
        String complemento,
        String bairro,
        String cep,
        String uf,
        String municipio,
        String distribuidora,
        List<Product> produtos,
        String latitude,
        String longitude,
        String validacao,
        String estimativaAcuracia,
        String srid,
        String dataObtencao,
        String origemInformacao,
        String situacaoConstatada) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Product(String produto) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page(int status, String title, boolean succeeded, List<AnpStation> data,
                       PageFilter searchPageFilter, List<String> errors) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PageFilter(int numeroPagina, int tamanhoPagina, int totalRegistro, int totalPagina) {}
}
