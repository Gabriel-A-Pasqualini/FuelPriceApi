package com.fuelpriceapi.fuel.web;

import com.fuelpriceapi.fuel.FuelProperties;
import com.fuelpriceapi.fuel.domain.FuelType;
import com.fuelpriceapi.fuel.domain.Text;
import com.fuelpriceapi.fuel.query.Dtos;
import com.fuelpriceapi.fuel.query.Dtos.*;
import com.fuelpriceapi.fuel.query.FuelQueryRepository;
import com.fuelpriceapi.fuel.query.FuelQueryRepository.Filter;
import com.fuelpriceapi.fuel.query.FuelQueryRepository.Sort;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Fuel prices", description = "Postos e preços da ANP (dados públicos, pesquisa amostral)")
@RestController
@RequestMapping("/api/v1")
public class FuelApiController {

    private static final int MAX_PAGE_SIZE = 200;

    private final FuelQueryRepository repository;
    private final FuelProperties properties;

    public FuelApiController(FuelQueryRepository repository, FuelProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @Operation(summary = "Tipos de combustível")
    @GetMapping("/fuels")
    public List<Fuel> fuels() {
        return Arrays.stream(FuelType.values()).map(f -> new Fuel(f.code(), f.displayName(), f.unit())).toList();
    }

    @Operation(summary = "Postos cadastrados (com o último preço do combustível informado, se houver)")
    @GetMapping("/stations")
    public Page<StationPrice> stations(@RequestParam(required = false) String state,
                                       @RequestParam(required = false) String city,
                                       @RequestParam(required = false) String fuel,
                                       @RequestParam(required = false) Integer maxAgeDays,
                                       @RequestParam(defaultValue = "false") boolean hasPrice,
                                       @RequestParam(defaultValue = "name") String sort,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "50") int size) {
        FuelType fuelType = fuel == null ? null : fuel(fuel);
        if (hasPrice && fuelType == null) throw new IllegalArgumentException("hasPrice=true requires fuel");
        return repository.stationPrices(new Filter(state(state), city(city), fuelType, null, null, null,
                maxAge(maxAgeDays), hasPrice, sort(sort, false), page(page), size(size)));
    }

    @Operation(summary = "Detalhes do posto e últimos preços de cada combustível")
    @GetMapping("/stations/{id}")
    public StationDetail station(@PathVariable long id,
                                 @RequestParam(required = false) Double lat,
                                 @RequestParam(required = false) Double lon) {
        validatePoint(lat, lon);
        return repository.station(id, lat, lon).orElseThrow(() -> new NotFoundException("Station " + id + " not found"));
    }

    @Operation(summary = "Histórico de preços observados de um posto")
    @GetMapping("/stations/{id}/prices")
    public List<Price> stationPrices(@PathVariable long id,
                                     @RequestParam(required = false) String fuel,
                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (!repository.stationExists(id)) throw new NotFoundException("Station " + id + " not found");
        LocalDate end = to == null ? repository.today() : to;
        LocalDate start = from == null ? end.minusYears(1) : from;
        return repository.stationHistory(id, fuel == null ? null : fuel(fuel), start, end);
    }

    @Operation(summary = "Postos dentro de um raio (distância em linha reta)")
    @GetMapping("/stations/nearby")
    public Page<StationPrice> nearby(@RequestParam double lat, @RequestParam double lon,
                                     @RequestParam(defaultValue = "5") double radiusKm,
                                     @RequestParam(required = false) String fuel,
                                     @RequestParam(required = false) Integer maxAgeDays,
                                     @RequestParam(defaultValue = "false") boolean hasPrice,
                                     @RequestParam(defaultValue = "distance") String sort,
                                     @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "50") int size) {
        validatePoint(lat, lon);
        FuelType fuelType = fuel == null ? null : fuel(fuel);
        if (hasPrice && fuelType == null) throw new IllegalArgumentException("hasPrice=true requires fuel");
        return repository.stationPrices(new Filter(null, null, fuelType, lat, lon, radius(radiusKm),
                maxAge(maxAgeDays), hasPrice, sort(sort, true), page(page), size(size)));
    }

    @Operation(summary = "Último preço observado por posto, filtrado por local, combustível, raio e idade")
    @GetMapping("/prices")
    public Page<StationPrice> prices(@RequestParam String fuel,
                                     @RequestParam(required = false) String state,
                                     @RequestParam(required = false) String city,
                                     @RequestParam(required = false) Double lat,
                                     @RequestParam(required = false) Double lon,
                                     @RequestParam(required = false) Double radiusKm,
                                     @RequestParam(required = false) Integer maxAgeDays,
                                     @RequestParam(defaultValue = "price") String sort,
                                     @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "50") int size) {
        validatePoint(lat, lon);
        if (radiusKm != null && lat == null) throw new IllegalArgumentException("radiusKm requires lat and lon");
        if (state == null && city == null && lat == null) {
            throw new IllegalArgumentException("Informe state/city ou lat/lon");
        }
        return repository.stationPrices(new Filter(state(state), city(city), fuel(fuel), lat, lon,
                radiusKm == null ? null : radius(radiusKm), maxAge(maxAgeDays), true,
                sort(sort, lat != null), page(page), size(size)));
    }

    @Operation(summary = "Postos com menor preço observado")
    @GetMapping("/prices/cheapest")
    public List<StationPrice> cheapest(@RequestParam String fuel,
                                       @RequestParam(required = false) String state,
                                       @RequestParam(required = false) String city,
                                       @RequestParam(required = false) Double lat,
                                       @RequestParam(required = false) Double lon,
                                       @RequestParam(required = false) Double radiusKm,
                                       @RequestParam(required = false) Integer maxAgeDays,
                                       @RequestParam(defaultValue = "10") int limit) {
        return prices(fuel, state, city, lat, lon, radiusKm, maxAgeDays, "price", 0, Math.min(limit, 50)).items();
    }

    @Operation(summary = "Evolução semanal (mín/média/máx) das observações de um município")
    @GetMapping("/prices/history")
    public History history(@RequestParam String state, @RequestParam String city, @RequestParam String fuel,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate end = to == null ? repository.today() : to;
        LocalDate start = from == null ? end.minusYears(1) : from;
        FuelType f = fuel(fuel);
        return new History(state(state), city(city), f.code(), "WEEK",
                repository.cityHistory(state(state), city(city), f, start, end), Dtos.PRICE_SOURCE,
                "Estatísticas das observações individuais coletadas pela ANP em cada semana (amostra).");
    }

    @Operation(summary = "Municípios com postos cadastrados e cobertura de preços")
    @GetMapping("/cities")
    public List<City> cities(@RequestParam(required = false) String state,
                             @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "20") int limit) {
        return repository.cities(state(state), q == null || q.isBlank() ? null : Text.normalizeKey(q),
                properties.freshness().defaultMaxAgeDays(), Math.min(Math.max(limit, 1), 100));
    }

    @Operation(summary = "Indicadores do município (amostra disponível)")
    @GetMapping("/cities/summary")
    public CitySummary citySummary(@RequestParam String state, @RequestParam String city, @RequestParam String fuel,
                                   @RequestParam(required = false) Integer maxAgeDays) {
        return repository.citySummary(state(state), city(city), fuel(fuel), maxAge(maxAgeDays));
    }

    // --- parameter validation ---

    private static FuelType fuel(String code) {
        return FuelType.fromCode(code).orElseThrow(() -> new IllegalArgumentException(
                "Unknown fuel '" + code + "'. Use one of " + Arrays.stream(FuelType.values()).map(FuelType::code).toList()));
    }

    private static String state(String state) {
        if (state == null || state.isBlank()) return null;
        String s = Text.normalizeKey(state);
        if (!s.matches("[A-Z]{2}")) throw new IllegalArgumentException("state must be a 2-letter UF");
        return s;
    }

    private static String city(String city) {
        return city == null || city.isBlank() ? null : Text.normalizeKey(city);
    }

    private int maxAge(Integer days) {
        int d = days == null ? properties.freshness().defaultMaxAgeDays() : days;
        if (d < 1 || d > 3650) throw new IllegalArgumentException("maxAgeDays must be between 1 and 3650");
        return d;
    }

    private static Sort sort(String sort, boolean hasPoint) {
        Sort s;
        try {
            s = Sort.valueOf(sort.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("sort must be price, distance or name");
        }
        if (s == Sort.DISTANCE && !hasPoint) throw new IllegalArgumentException("sort=distance requires lat and lon");
        return s;
    }

    private static double radius(double km) {
        if (km <= 0 || km > 100) throw new IllegalArgumentException("radiusKm must be > 0 and <= 100");
        return km;
    }

    private static void validatePoint(Double lat, Double lon) {
        if ((lat == null) != (lon == null)) throw new IllegalArgumentException("lat and lon must be informed together");
        if (lat != null && (lat < -90 || lat > 90 || lon < -180 || lon > 180)) {
            throw new IllegalArgumentException("Invalid coordinates");
        }
    }

    private static int page(int page) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        return page;
    }

    private static int size(int size) {
        if (size < 1 || size > MAX_PAGE_SIZE) throw new IllegalArgumentException("size must be 1.." + MAX_PAGE_SIZE);
        return size;
    }
}
