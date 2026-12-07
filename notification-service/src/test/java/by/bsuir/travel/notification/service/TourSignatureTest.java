package by.bsuir.travel.notification.service;

import static org.junit.jupiter.api.Assertions.*;

import by.bsuir.travel.contracts.Model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class TourSignatureTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final OffsetDateTime start = OffsetDateTime.parse("2030-06-01T10:00:00Z");

  private String signature(String title, OffsetDateTime at, long price) throws Exception {
    var schedule =
        new TourSchedule(
            "s",
            "t",
            at,
            at.plusDays(2),
            10,
            0,
            10,
            new Money(price, "BYN"),
            1,
            1,
            ScheduleStatus.OPEN,
            List.of(),
            List.of());
    return TourSignature.of(
        mapper,
        new Tour(
            "t",
            new Direction("d", "BY", "Брест", "", true),
            title,
            "",
            2,
            TourStatus.PUBLISHED,
            1,
            "e",
            List.of(schedule)),
        schedule);
  }

  @Test
  void onlyVisibleChangesCount() throws Exception {
    String before = signature("Тур", start, 100);
    assertEquals(before, signature("Тур", start.withOffsetSameInstant(ZoneOffset.ofHours(3)), 100));
    assertEquals(before, signature("Тур", start, 200));
    assertNotEquals(before, signature("Другой тур", start, 100));
    assertNotEquals(before, signature("Тур", start.plusHours(1), 100));
  }
}
