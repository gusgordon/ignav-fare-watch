package com.ignav;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** One calendar lookup and at most one exact search per check. Reuse across threads. */
public final class FareWatch {
    private static final Gson JSON = new GsonBuilder()
            .setStrictness(Strictness.STRICT)
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
            .create();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String apiKey;
    private final URI base;

    /** Supply a server-side Ignav API key. Construction makes no requests. */
    public FareWatch(String apiKey) {
        this(apiKey, URI.create("https://ignav.com/api/fares/"));
    }

    FareWatch(String apiKey, URI base) {
        if (apiKey == null || !apiKey.matches("[!-~]+")) {
            throw new IllegalArgumentException("Missing or invalid Ignav API key");
        }
        this.apiKey = apiKey;
        this.base = base;
    }

    /**
     * A verified fare for the entire party. The return date is null for one-way
     * searches. The observation time may be null. Keep the opaque ID server-side.
     */
    public record Match(LocalDate departureDate, LocalDate returnDate, BigDecimal estimate,
                        BigDecimal total, Currency currency, Instant observedAt,
                        JsonArray legs, String ignavId) {
        @Override public String toString() {
            return departureDate + " " + currency + " " + total.toPlainString();
        }
    }

    private record Price(BigDecimal amount, String currency, String status) {
        boolean qualifies(Currency unit, BigDecimal limit) {
            return unit.getCurrencyCode().equals(currency) && amount.compareTo(limit) <= 0;
        }
    }
    private record Day(String departureDate, String returnDate, Price price, String status) {}
    private record Calendar(List<Day> dates) {}
    private record Itinerary(Price price, JsonArray legs, String ignavId) {}
    private record Search(List<Itinerary> itineraries, String observedAt) {}

    /**
     * Check a <a href="https://ignav.com/docs/cheapest-dates">calendar request</a>
     * against an inclusive whole-party limit, without mutating the request.
     * Only the lowest qualifying estimate is checked, with ties going to the earlier date.
     * An empty result means no verified, usable match in this check.
     * Other dates may still have qualifying flights.
     */
    public Optional<Match> check(JsonObject calendar, Currency currency, BigDecimal limit)
            throws IOException, InterruptedException {
        Objects.requireNonNull(currency, "currency");
        if (limit.signum() < 0) throw new IllegalArgumentException("Negative fare limit");
        JsonObject request = calendar.deepCopy();
        Calendar result = post("cheapest-dates", request, Calendar.class);
        if (result.dates == null) throw new IOException("Missing calendar dates");
        Day best = result.dates.stream()
                .filter(d -> "priced".equals(d.status) && d.price != null && d.price.qualifies(currency, limit))
                .min(Comparator.comparing((Day d) -> d.price.amount).thenComparing(Day::departureDate))
                .orElse(null);
        if (best == null) return Optional.empty();

        request.remove("departure_date_range");
        JsonElement stay = request.remove("stay_days");
        LocalDate departure = LocalDate.parse(best.departureDate);
        LocalDate back = stay == null || stay.isJsonNull() ? null : departure.plusDays(stay.getAsInt());
        if (!Objects.equals(best.returnDate, back == null ? null : back.toString())) {
            throw new IOException("Calendar return date differs from requested stay");
        }
        request.addProperty("departure_date", best.departureDate);
        if (back != null) request.addProperty("return_date", best.returnDate);

        Search exact = post("search", request, Search.class);
        if (exact.itineraries == null) throw new IOException("Missing itineraries");
        return exact.itineraries.stream()
                .filter(i -> i.ignavId != null && !i.ignavId.isBlank())
                .filter(i -> "verified".equals(i.price.status) && i.price.qualifies(currency, limit))
                .min(Comparator.comparing(i -> i.price.amount))
                .map(i -> new Match(departure, back, best.price.amount, i.price.amount, currency,
                        exact.observedAt == null ? null : Instant.parse(exact.observedAt), i.legs, i.ignavId));
    }

    private <T> T post(String path, JsonObject body, Class<T> type) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(base.resolve(path))
                .timeout(Duration.ofSeconds(60))
                .header("X-Api-Key", apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        HttpResponse<String> response = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("Ignav " + path + " HTTP " + response.statusCode());
        try {
            T value = JSON.fromJson(response.body(), type);
            if (value == null) throw new IOException("Empty Ignav response");
            return value;
        } catch (JsonParseException e) {
            throw new IOException("Invalid Ignav response", e);
        }
    }
}
