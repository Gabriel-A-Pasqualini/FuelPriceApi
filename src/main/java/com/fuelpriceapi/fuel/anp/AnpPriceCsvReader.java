package com.fuelpriceapi.fuel.anp;

import com.fuelpriceapi.fuel.domain.BrazilianFormats;
import com.fuelpriceapi.fuel.domain.Cnpj;
import com.fuelpriceapi.fuel.domain.FuelType;
import com.fuelpriceapi.fuel.domain.Text;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Streams the ANP "Série histórica de preços" CSV files.
 * <ul>
 *   <li>Delimiter ';', fields may be quoted (e.g. complement "LOTE: 04;").</li>
 *   <li>Recent files are UTF-8 with BOM; files up to 2021 are ISO-8859-1/Windows-1252. Detected automatically.</li>
 *   <li>Dates dd/MM/yyyy, prices with decimal comma, CNPJ formatted with a leading space.</li>
 * </ul>
 */
public final class AnpPriceCsvReader {

    public interface Handler {
        void row(AnpPriceRow row);
        /** Row parsed but with a product we do not track (counted as ignored). */
        void ignored(long line, String reason);
        void invalid(long line, String reason);
    }

    public static class FormatException extends RuntimeException {
        public FormatException(String message) { super(message); }
    }

    enum Column {
        STATE("ESTADO - SIGLA"), CITY("MUNICIPIO"), RESELLER("REVENDA"), CNPJ("CNPJ DA REVENDA"),
        STREET("NOME DA RUA"), NUMBER("NUMERO RUA"), COMPLEMENT("COMPLEMENTO"), NEIGHBORHOOD("BAIRRO"),
        POSTAL_CODE("CEP"), PRODUCT("PRODUTO"), DATE("DATA DA COLETA"), SALE_PRICE("VALOR DE VENDA"),
        UNIT("UNIDADE DE MEDIDA"), BRAND("BANDEIRA");

        final String header;
        Column(String header) { this.header = header; }
    }

    private static final List<Column> REQUIRED = List.of(Column.STATE, Column.CITY, Column.CNPJ,
            Column.PRODUCT, Column.DATE, Column.SALE_PRICE);

    private AnpPriceCsvReader() {}

    public static void read(InputStream input, Handler handler) throws IOException {
        BufferedInputStream in = new BufferedInputStream(input, 1 << 16);
        Charset charset = detectCharset(in);
        Reader reader = new InputStreamReader(in, charset);
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setDelimiter(';').setQuote('"').setHeader().setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true).setAllowMissingColumnNames(true).get();
        try (CSVParser parser = CSVParser.builder().setReader(reader).setFormat(format).get()) {
            Map<Column, Integer> index = mapHeader(parser.getHeaderNames());
            for (CSVRecord rec : parser) {
                long line = rec.getRecordNumber() + 1; // +1 for the header line
                try {
                    parseRecord(rec, index, line, handler);
                } catch (IllegalArgumentException e) {
                    handler.invalid(line, e.getMessage());
                }
            }
        } catch (java.io.UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static void parseRecord(CSVRecord rec, Map<Column, Integer> index, long line, Handler handler) {
        String product = get(rec, index, Column.PRODUCT);
        Optional<FuelType> fuel = FuelType.fromAnpProduct(product);
        if (fuel.isEmpty()) {
            handler.ignored(line, "Unsupported product '" + product + "'");
            return;
        }
        String cnpj = Cnpj.normalize(get(rec, index, Column.CNPJ))
                .orElseThrow(() -> new IllegalArgumentException("Invalid CNPJ '" + get(rec, index, Column.CNPJ) + "'"));
        String state = Text.normalizeKey(Text.blankToNull(get(rec, index, Column.STATE)));
        String city = Text.normalizeKey(Text.blankToNull(get(rec, index, Column.CITY)));
        if (state == null || state.length() != 2 || city == null) {
            throw new IllegalArgumentException("Missing state/municipality");
        }
        LocalDate date = BrazilianFormats.parseDate(get(rec, index, Column.DATE));
        BigDecimal price = BrazilianFormats.parseDecimal(get(rec, index, Column.SALE_PRICE));
        if (price == null || price.signum() <= 0) {
            throw new IllegalArgumentException("Missing or non-positive sale price");
        }
        String cep = get(rec, index, Column.POSTAL_CODE);
        cep = cep == null ? null : cep.replaceAll("\\D", "");
        handler.row(new AnpPriceRow(line, state, city,
                Text.blankToNull(get(rec, index, Column.RESELLER)), cnpj,
                Text.blankToNull(get(rec, index, Column.STREET)), Text.blankToNull(get(rec, index, Column.NUMBER)),
                Text.blankToNull(get(rec, index, Column.COMPLEMENT)), Text.blankToNull(get(rec, index, Column.NEIGHBORHOOD)),
                cep == null || cep.length() != 8 ? null : cep,
                fuel.get(), date, price,
                Optional.ofNullable(Text.blankToNull(get(rec, index, Column.UNIT))).orElse(fuel.get().unit()),
                Text.blankToNull(get(rec, index, Column.BRAND))));
    }

    private static String get(CSVRecord rec, Map<Column, Integer> index, Column column) {
        Integer i = index.get(column);
        return i == null || i >= rec.size() ? null : rec.get(i);
    }

    static Map<Column, Integer> mapHeader(List<String> headers) {
        Map<Column, Integer> index = new HashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            String h = Text.normalizeKey(headers.get(i).replace("﻿", ""));
            for (Column c : Column.values()) {
                if (c.header.equals(h)) index.putIfAbsent(c, i);
            }
        }
        List<String> missing = REQUIRED.stream().filter(c -> !index.containsKey(c)).map(c -> c.header).toList();
        if (!missing.isEmpty()) {
            throw new FormatException("Not an ANP price file, missing columns " + missing + " in header " + headers);
        }
        return index;
    }

    /** UTF-8 when there is a BOM or the first 64 KB decode as UTF-8; otherwise Windows-1252. */
    static Charset detectCharset(BufferedInputStream in) throws IOException {
        in.mark(1 << 16);
        byte[] sample = in.readNBytes(1 << 16);
        in.reset();
        if (sample.length >= 3 && (sample[0] & 0xFF) == 0xEF && (sample[1] & 0xFF) == 0xBB && (sample[2] & 0xFF) == 0xBF) {
            in.skip(3);
            return StandardCharsets.UTF_8;
        }
        int end = sample.length;
        // do not fail on a multi-byte character cut at the end of the sample
        while (end > 0 && end > sample.length - 4 && (sample[end - 1] & 0x80) != 0) end--;
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(sample, 0, end));
            return StandardCharsets.UTF_8;
        } catch (CharacterCodingException e) {
            return Charset.forName("windows-1252");
        }
    }
}
