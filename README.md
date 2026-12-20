# Ignav Fare Watch for Java

Check up to 31 departures with one calendar request. If the lowest estimate is within your budget, check that departure once more against [current itineraries](https://ignav.com/docs/search). The result is the lowest verified fare returned for that date with an itinerary ID, in the currency you asked for.

Use this in a Java 17+ backend. Your application decides when to run a check and whether to alert a traveler. The library runs no background jobs.

The [Java guide](https://docs.page/gusgordon/ignav-fare-watch) includes offline examples for splitting date windows, suppressing repeat alerts and estimating paid request costs.

Try the [flight price alert cost calculator](https://gusgordon.github.io/ignav-fare-watch/) to compare a shortlist with checking every departure. Set a budget, share a scenario or download a CSV. All calculations run in your browser.

## Install with Maven

Add the JitPack repository and this dependency to your `pom.xml`. Gson is the only direct library dependency.

```xml
<repositories>
  <repository>
    <id>jitpack.io</id>
    <url>https://jitpack.io</url>
  </repository>
</repositories>
<dependencies>
  <dependency>
    <groupId>com.github.gusgordon</groupId>
    <artifactId>ignav-fare-watch</artifactId>
    <version>0.1.0</version>
  </dependency>
</dependencies>
```

For Gradle, add `maven("https://jitpack.io")` after `mavenCentral()` in your repositories block and depend on `implementation("com.github.gusgordon:ignav-fare-watch:0.1.0")`.

## A week of departures, three nights away

Set `IGNAV_API_KEY` on the server using an [Ignav API key](https://ignav.com/docs/authentication). Running this example makes one or two [metered requests](https://ignav.com/pricing). The $550 threshold covers **both adults together**, including the return flight.

```java
import com.google.gson.JsonParser;
import com.ignav.FareWatch;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Currency;

public class WatchExample {
    public static void main(String[] args) throws Exception {
        var watch = new FareWatch(System.getenv("IGNAV_API_KEY"));
        var start = LocalDate.now(ZoneOffset.UTC).plusDays(30);
        var calendar = JsonParser.parseString("""
            {
              "origin": "SFO", "destination": "LAX", "market": "US",
              "departure_date_range": {"start": "%s", "end": "%s"},
              "stay_days": 3, "adults": 2, "max_stops": 0, "checked_bags": 1
            }
            """.formatted(start, start.plusDays(6))).getAsJsonObject();
        var result = watch.check(calendar, Currency.getInstance("USD"), new BigDecimal("550.00"));
        result.ifPresentOrElse(
            fare -> System.out.printf("%s to %s, %s %s for two%n",
                fare.departureDate(), fare.returnDate(), fare.currency(), fare.total()),
            () -> System.out.println("No verified match on this check")
        );
    }
}
```

Reuse one `FareWatch` for multiple checks. Use the [calendar request format](https://ignav.com/docs/cheapest-dates). Omit `stay_days` for one way or use zero for a same-day return. Search filters, including zero stops and bag counts, carry over to the exact request. The original JSON stays unchanged.

## When to send an alert

| Calendar | Exact search | Result at a $550 limit |
| --- | --- | --- |
| No USD estimate at or below $550 | Skipped | Empty |
| $480 | $552 verified | Empty |
| $480 | $470 unverified, $502 verified | $502 |
| $480 | $550 verified | $550 |

The table uses illustrative whole-party prices. Equal calendar quotes go to the earlier departure. Only one date gets an exact search, so a price increase can leave another affordable date unchecked. A currency mismatch never triggers a conversion. An HTTP failure raises `IOException` and leaves retry timing to the caller.

Keep the last successful result per route, date window, party, filters and currency. Send the first match, then suppress repeats unless the fare drops by a meaningful amount, such as 10%. Preserve prior state on errors or empty results. An empty check alone cannot tell you that prices rose. The [price tracking guide](https://ignav.com/docs/solutions/price-tracking-alerts) has a worked example of persistent alert state.

A [verified fare](https://ignav.com/docs/response-format) can still change. `observedAt()` is the exact search timestamp and may be null. Use `legs()` to show the returned flights and store `ignavId()` privately. Request [booking links](https://ignav.com/docs/booking-links) with the same account only after the traveler picks the flight.

## Test locally

Run `mvn test` with JDK 17. The tests run against an in-process HTTP server with synthetic fares. They need no Ignav account or live data.

The calculator is separate from the Java library. Run its pricing tests with `node --test budget.test.mjs`.

MIT licensed.
