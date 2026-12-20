package com.ignav;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.*;

class FareWatchTest {
    private static final Currency USD = Currency.getInstance("USD");
    private static final BigDecimal LIMIT = new BigDecimal("250.10");
    private final JsonObject calendar = json("""
            {"origin":"SFO","destination":"LAX","max_stops":0,"adults":2,"checked_bags":1,
             "departure_date_range":{"start":"2030-05-01","end":"2030-05-03"}}
            """);
    private final Queue<Call> calls = new ConcurrentLinkedQueue<>();
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private HttpServer server;
    private FareWatch watch;

    record Call(String method, String path, String key, JsonObject data) {}
    record Reply(int status, String body) {}

    static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/fares/");
        server.createContext("/", exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                calls.add(new Call(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("X-Api-Key"), body.isEmpty() ? null : json(body)));
                Reply reply = replies.poll();
                if (reply == null) reply = new Reply(500, "Unexpected extra request");
                if (reply.status == 307) exchange.getResponseHeaders().set("Location", base.resolve("other").toString());
                byte[] bytes = reply.body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(reply.status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        watch = new FareWatch("test-only", base);
    }

    @AfterEach void stop() {
        server.stop(0);
    }

    void ok(String body) {
        replies.add(new Reply(200, body));
    }

    @Test void sameDayTripPreservesZeroFiltersAndChecksTheEarlierTie() throws Exception {
        calendar.addProperty("stay_days", 0);
        calendar.add("return_time_range", json("{\"earliest_hour\":0}"));
        JsonObject original = calendar.deepCopy();
        ok("""
            {"dates":[
              {"status":"priced","departure_date":"2030-05-03","return_date":"2030-05-03",
               "price":{"amount":220,"currency":"USD","status":"unverified"}},
              {"status":"priced","departure_date":"2030-05-02","return_date":"2030-05-02",
               "price":{"amount":220.00,"currency":"USD","status":"unverified"}},
              {"status":"no_price","departure_date":"2030-05-01","price":null}
            ]}
            """);
        ok("""
            {"observed_at":"2030-01-03T09:00:00Z","itineraries":[
              {"price":{"amount":20,"currency":"USD","status":"unverified"},"ignav_id":"hint"},
              {"price":{"amount":25,"currency":"EUR","status":"verified"},"ignav_id":"euro"},
              {"price":{"amount":30,"currency":"USD","status":"verified"},"ignav_id":null},
              {"price":{"amount":250.10,"currency":"USD","status":"verified"},"legs":[{},{}],"ignav_id":"at-limit"}
            ]}
            """);
        var match = watch.check(calendar, USD, LIMIT).orElseThrow();
        assertEquals(original, calendar);
        assertEquals(LocalDate.parse("2030-05-02"), match.departureDate());
        assertEquals(match.departureDate(), match.returnDate());
        assertEquals(new BigDecimal("220.00"), match.estimate());
        assertEquals(LIMIT, match.total());
        assertEquals(Instant.parse("2030-01-03T09:00:00Z"), match.observedAt());
        assertEquals("at-limit", match.ignavId());
        assertEquals(2, match.legs().size());
        assertFalse(match.toString().contains(match.ignavId()));
        var exact = json("""
            {"origin":"SFO","destination":"LAX","max_stops":0,"adults":2,"checked_bags":1,
             "return_time_range":{"earliest_hour":0},"departure_date":"2030-05-02","return_date":"2030-05-02"}
            """);
        assertEquals(List.of(new Call("POST","/api/fares/cheapest-dates","test-only",original),
                new Call("POST","/api/fares/search","test-only",exact)), List.copyOf(calls));
    }

    @Test void skipsExactSearchWithoutAnAffordableEstimateInTheRequestedCurrency() throws Exception {
        ok("""
            {"dates":[
              {"status":"priced","departure_date":"2030-05-01","price":{"amount":250.11,"currency":"USD","status":"unverified"}},
              {"status":"priced","departure_date":"2030-05-02","price":{"amount":1,"currency":"CAD","status":"unverified"}},
              {"status":"no_price","departure_date":"2030-05-03","price":null}
            ]}
            """);
        assertTrue(watch.check(calendar, USD, LIMIT).isEmpty());
        assertEquals(1, calls.size());
    }

    @Test void ignoresStalePriceAndStopsAfterOneExactCheck() throws Exception {
        ok("""
            {"dates":[
              {"status":"priced","departure_date":"2030-05-01","price":{"amount":230,"currency":"USD","status":"unverified"}},
              {"status":"priced","departure_date":"2030-05-02","price":{"amount":220,"currency":"USD","status":"unverified"}}
            ]}
            """);
        ok("""
            {"itineraries":[{"price":{"amount":250.11,"currency":"USD","status":"verified"},"ignav_id":"stale"}]}
            """);
        assertTrue(watch.check(calendar, USD, LIMIT).isEmpty());
        assertEquals(2, calls.size());
        var sent = List.copyOf(calls).get(1).data();
        assertEquals("2030-05-02", sent.get("departure_date").getAsString());
        assertFalse(sent.has("return_date"));
    }

    @Test void neverFollowsRedirectsOrTreatsErrorsAsAnEmptySearch() {
        for (int code : List.of(307, 401, 503)) {
            replies.add(new Reply(code, "do not echo this"));
            IOException e = assertThrows(IOException.class, () -> watch.check(calendar, USD, LIMIT));
            assertTrue(e.getMessage().contains(Integer.toString(code)));
            assertFalse(e.getMessage().contains("do not echo"));
        }
        ok("{}");
        assertThrows(IOException.class, () -> watch.check(calendar, USD, LIMIT));
        assertEquals(4, calls.size());
    }
}
