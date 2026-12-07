package by.bsuir.travel.business;

import static org.junit.jupiter.api.Assertions.assertEquals;

import by.bsuir.travel.contracts.Model.*;
import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class LookupByIdTest {
  private final String id = "00000000-0000-0000-0000-000000000201";

  @Test
  void readingOneTourDoesNotLoadTheWholeTable() {
    var tour =
        new Tour(
            id,
            new Direction(id, "BY", "Minsk", "", true),
            "Tour",
            "",
            1,
            TourStatus.DRAFT,
            1,
            id,
            List.of());
    Store<Tour> store =
        new Store<>() {
          public List<Tour> all() {
            throw new AssertionError("Full table read");
          }

          public List<Tour> matching(String key) {
            return List.of(tour);
          }

          public void save(Tour value) {}

          public String receipt(String key, String fingerprint) {
            return null;
          }

          public void receipt(String key, String fingerprint, String resultId) {}

          public <R> R atomic(Supplier<R> action) {
            return action.get();
          }
        };
    assertEquals(tour, new TourBusiness(store, List::of, d -> {}, Clock.systemUTC()).get(id));
  }
}
