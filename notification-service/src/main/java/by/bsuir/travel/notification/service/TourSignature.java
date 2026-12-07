package by.bsuir.travel.notification.service;

import by.bsuir.travel.contracts.Model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;

/** The part of a departure a participant cares about; time zones do not count as a change. */
final class TourSignature {
  private TourSignature() {}

  static String of(ObjectMapper mapper, Tour tour, TourSchedule s) throws Exception {
    return mapper.writeValueAsString(
        List.of(
            tour.title(),
            tour.description(),
            tour.durationDays(),
            tour.direction().country(),
            tour.direction().city(),
            s.status().name(),
            s.startsAt().toEpochSecond(),
            s.endsAt().toEpochSecond(),
            s.accommodations().stream()
                .map(
                    a ->
                        String.join(
                            "|",
                            a.name(),
                            a.address(),
                            a.roomType(),
                            Long.toString(a.checkInAt().toEpochSecond()),
                            Long.toString(a.checkOutAt().toEpochSecond())))
                .sorted()
                .toList(),
            s.transports().stream()
                .map(
                    t ->
                        String.join(
                            "|",
                            t.kind().name(),
                            t.carrier(),
                            t.routeNumber(),
                            Long.toString(t.departureAt().toEpochSecond()),
                            Long.toString(t.arrivalAt().toEpochSecond())))
                .sorted()
                .toList()));
  }
}
