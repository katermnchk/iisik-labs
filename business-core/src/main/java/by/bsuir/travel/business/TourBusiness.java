package by.bsuir.travel.business;

import static by.bsuir.travel.business.Rules.*;

import by.bsuir.travel.contracts.*;
import by.bsuir.travel.contracts.Commands.*;
import by.bsuir.travel.contracts.Model.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class TourBusiness implements TourCommands, SeatPort {
  private final Store<Tour> store;
  private final Supplier<List<Direction>> directions;
  private final Consumer<Direction> saveDirection;
  private final Clock clock;
  private final Map<String, Reservation> holds = new HashMap<>();

  public TourBusiness(
      Store<Tour> store,
      Supplier<List<Direction>> directions,
      Consumer<Direction> saveDirection,
      Clock clock) {
    this.store = store;
    this.directions = directions;
    this.saveDirection = saveDirection;
    this.clock = clock;
  }

  public Tour get(String id) {
    String key = id(id);
    return ReadSupport.found(
        store.matching(key).stream().filter(t -> t.id().equalsIgnoreCase(key)).findFirst());
  }

  public TourSchedule schedule(String id) {
    String key = id(id);
    return ReadSupport.found(
        store.matching(key).stream()
            .flatMap(t -> t.schedules().stream())
            .filter(s -> s.id().equalsIgnoreCase(key))
            .findFirst());
  }

  public Tour createTour(CreateTourInput i, Principal p) {
    role(p, RoleCode.EMPLOYEE);
    return store.atomic(
        () -> {
          text(i.title(), 180);
          require(i.description() != null, "BAD_REQUEST", "Description is required");
          require(
              i.durationDays() > 0 && i.durationDays() <= 365,
              "BAD_REQUEST",
              "Duration must be in 1..365");
          String did = id(i.directionId());
          var d =
              ReadSupport.found(
                  directions.get().stream().filter(x -> x.id().equalsIgnoreCase(did)).findFirst());
          require(d.isActive(), "CONFLICT", "Direction is inactive");
          var t =
              new Tour(
                  UUID.randomUUID().toString(),
                  d,
                  i.title().trim(),
                  i.description(),
                  i.durationDays(),
                  TourStatus.DRAFT,
                  1,
                  p.employeeId() == null ? p.userId() : p.employeeId(),
                  List.of());
          store.save(t);
          return t;
        });
  }

  public Tour updateTour(UpdateTourInput i, Principal p) {
    role(p, RoleCode.EMPLOYEE);
    return store.atomic(
        () -> {
          var t = get(i.id());
          version(i.expectedVersion(), t.version());
          require(
              t.status() != TourStatus.ARCHIVED,
              "INVALID_STATE",
              "Archived tour cannot be changed");
          if (i.title() != null) text(i.title(), 180);
          int days = i.durationDays() == null ? t.durationDays() : i.durationDays();
          require(days > 0 && days <= 365, "BAD_REQUEST", "Duration must be in 1..365");
          if (days != t.durationDays())
            require(
                t.schedules().stream()
                    .filter(s -> s.endsAt().isAfter(OffsetDateTime.now(clock)))
                    .allMatch(s -> s.reservedSeats() == 0),
                "CONFLICT",
                "Duration of a sold tour cannot be changed");
          var status = i.status() == null ? t.status() : i.status();
          if (status == TourStatus.PUBLISHED && t.status() != TourStatus.PUBLISHED)
            require(
                t.direction().isActive()
                    && t.schedules().stream()
                        .anyMatch(
                            s ->
                                s.status() == ScheduleStatus.OPEN
                                    && s.startsAt().isAfter(OffsetDateTime.now(clock))
                                    && serviced(s)),
                "INVALID_STATE",
                "Publication requires an open future schedule with accommodation and transport");
          if (status == TourStatus.ARCHIVED || status == TourStatus.DRAFT)
            require(
                t.schedules().stream()
                    .filter(s -> s.endsAt().isAfter(OffsetDateTime.now(clock)))
                    .allMatch(s -> s.reservedSeats() == 0),
                "CONFLICT",
                "Tour has reserved seats");
          var result =
              new Tour(
                  t.id(),
                  t.direction(),
                  i.title() == null ? t.title() : i.title().trim(),
                  i.description() == null ? t.description() : i.description(),
                  days,
                  status,
                  t.version() + 1,
                  t.createdByEmployeeId(),
                  t.schedules());
          store.save(result);
          return result;
        });
  }

  private void validSchedule(OffsetDateTime start, OffsetDateTime end, int cap, long price) {
    require(
        start != null
            && end != null
            && end.isAfter(start)
            && start.isAfter(OffsetDateTime.now(clock)),
        "BAD_REQUEST",
        "Expected future start < end");
    require(
        cap > 0 && price >= 0, "BAD_REQUEST", "Capacity must be positive and price non-negative");
  }

  public TourSchedule createSchedule(CreateScheduleInput i, Principal p) {
    role(p, RoleCode.EMPLOYEE);
    return store.atomic(
        () -> {
          var t = get(i.tourId());
          require(t.status() != TourStatus.ARCHIVED, "INVALID_STATE", "Tour is archived");
          validSchedule(i.startsAt(), i.endsAt(), i.capacity(), i.basePriceMinor());
          var s =
              new TourSchedule(
                  UUID.randomUUID().toString(),
                  t.id(),
                  i.startsAt(),
                  i.endsAt(),
                  i.capacity(),
                  0,
                  i.capacity(),
                  new Money(i.basePriceMinor(), "BYN"),
                  1,
                  1,
                  ScheduleStatus.OPEN,
                  List.of(),
                  List.of());
          replace(t, s);
          return s;
        });
  }

  public TourSchedule updateSchedule(UpdateScheduleInput i, Principal p) {
    role(p, RoleCode.EMPLOYEE);
    return store.atomic(
        () -> {
          var s = schedule(i.id());
          var t = get(s.tourId());
          require(t.status() != TourStatus.ARCHIVED, "INVALID_STATE", "Tour is archived");
          version(i.expectedVersion(), s.version());
          var start = i.startsAt() == null ? s.startsAt() : i.startsAt();
          var end = i.endsAt() == null ? s.endsAt() : i.endsAt();
          int cap = i.capacity() == null ? s.capacity() : i.capacity();
          long price = i.basePriceMinor() == null ? s.price().amountMinor() : i.basePriceMinor();
          var status = i.status() == null ? s.status() : i.status();
          require(
              s.status() != ScheduleStatus.CANCELLED,
              "INVALID_STATE",
              "Cancelled schedule cannot be changed");
          validSchedule(start, end, cap, price);
          if (!start.isEqual(s.startsAt()) || !end.isEqual(s.endsAt())) {
            for (var a : s.accommodations())
              requireWithin(a.checkInAt(), a.checkOutAt(), start, end, "Accommodation");
            for (var x : s.transports())
              requireWithin(x.departureAt(), x.arrivalAt(), start, end, "Transport");
          }
          require(cap >= s.reservedSeats(), "CONFLICT", "Capacity is below reserved seats");
          if (s.reservedSeats() > 0) {
            require(
                start.isEqual(s.startsAt()) && end.isEqual(s.endsAt()),
                "CONFLICT",
                "Cannot move a schedule with reservations");
            // Bookings of a cancelled departure are cancelled and refunded by Booking Service.
            require(
                status != ScheduleStatus.CANCELLED
                    || s.startsAt().isAfter(OffsetDateTime.now(clock)),
                "INVALID_STATE",
                "A started departure cannot be cancelled");
          }
          var result =
              new TourSchedule(
                  s.id(),
                  s.tourId(),
                  start,
                  end,
                  cap,
                  s.reservedSeats(),
                  cap - s.reservedSeats(),
                  new Money(price, "BYN"),
                  s.priceVersion() + (price == s.price().amountMinor() ? 0 : 1),
                  s.version() + 1,
                  status,
                  s.accommodations(),
                  s.transports());
          replace(t, result);
          return result;
        });
  }

  public Accommodation addAccommodation(AccommodationInput i, Principal p) {
    role(p, RoleCode.EMPLOYEE);
    return store.atomic(
        () -> {
          var s = unsold(i.scheduleId());
          text(i.name(), 180);
          text(i.address(), 255);
          text(i.roomType(), 80);
          require(
              i.checkOutAt().isAfter(i.checkInAt()),
              "BAD_REQUEST",
              "Expected checkInAt < checkOutAt");
          requireWithin(i.checkInAt(), i.checkOutAt(), s.startsAt(), s.endsAt(), "Accommodation");
          var added =
              new Accommodation(
                  UUID.randomUUID().toString(),
                  s.id(),
                  i.name().trim(),
                  i.address().trim(),
                  i.checkInAt(),
                  i.checkOutAt(),
                  i.roomType().trim());
          var list = new ArrayList<>(s.accommodations());
          list.add(added);
          replace(get(s.tourId()), withServices(s, list, s.transports()));
          return added;
        });
  }

  public Transport addTransport(TransportInput i, Principal p) {
    role(p, RoleCode.EMPLOYEE);
    return store.atomic(
        () -> {
          var s = unsold(i.scheduleId());
          text(i.carrier(), 120);
          text(i.routeNumber(), 40);
          require(
              i.arrivalAt().isAfter(i.departureAt()),
              "BAD_REQUEST",
              "Expected departureAt < arrivalAt");
          requireWithin(i.departureAt(), i.arrivalAt(), s.startsAt(), s.endsAt(), "Transport");
          var added =
              new Transport(
                  UUID.randomUUID().toString(),
                  s.id(),
                  i.kind(),
                  i.carrier().trim(),
                  i.routeNumber().trim(),
                  i.departureAt(),
                  i.arrivalAt());
          var list = new ArrayList<>(s.transports());
          list.add(added);
          replace(get(s.tourId()), withServices(s, s.accommodations(), list));
          return added;
        });
  }

  public Direction upsertDirection(DirectionInput i, Principal p) {
    role(p, RoleCode.ADMIN);
    return store.atomic(
        () -> {
          text(i.country(), 100);
          text(i.city(), 100);
          text(i.description(), 5000);
          var all = directions.get();
          String did =
              i.id() == null
                  ? UUID.randomUUID().toString()
                  : ReadSupport.found(
                          all.stream().filter(d -> d.id().equalsIgnoreCase(id(i.id()))).findFirst())
                      .id();
          require(
              all.stream()
                  .noneMatch(
                      d ->
                          !d.id().equalsIgnoreCase(did)
                              && d.country().equalsIgnoreCase(i.country().trim())
                              && d.city().equalsIgnoreCase(i.city().trim())),
              "CONFLICT",
              "Direction with this country and city already exists");
          var result =
              new Direction(
                  did, i.country().trim(), i.city().trim(), i.description().trim(), i.isActive());
          saveDirection.accept(result);
          // Republish affected tours so that read models learn about the new direction state.
          for (var t : store.matching(did))
            if (t.direction().id().equalsIgnoreCase(did))
              store.save(
                  new Tour(
                      t.id(),
                      result,
                      t.title(),
                      t.description(),
                      t.durationDays(),
                      t.status(),
                      t.version(),
                      t.createdByEmployeeId(),
                      t.schedules()));
          return result;
        });
  }

  /** A day of slack on both sides allows an overnight journey to or from the tour. */
  private static void requireWithin(
      OffsetDateTime from,
      OffsetDateTime to,
      OffsetDateTime startsAt,
      OffsetDateTime endsAt,
      String service) {
    require(
        !from.isBefore(startsAt.minusDays(1)) && !to.isAfter(endsAt.plusDays(1)),
        "BAD_REQUEST",
        service + " dates must fit the departure dates");
  }

  /** Buyers paid for a definite package, so it is frozen once seats are reserved. */
  private TourSchedule unsold(String scheduleId) {
    var s = editable(scheduleId);
    require(
        s.reservedSeats() == 0, "CONFLICT", "The package of a sold departure cannot be changed");
    return s;
  }

  private TourSchedule editable(String scheduleId) {
    var s = schedule(scheduleId);
    require(get(s.tourId()).status() != TourStatus.ARCHIVED, "INVALID_STATE", "Tour is archived");
    require(s.status() != ScheduleStatus.CANCELLED, "INVALID_STATE", "Schedule is cancelled");
    return s;
  }

  private static TourSchedule withServices(
      TourSchedule s, List<Accommodation> accommodations, List<Transport> transports) {
    return new TourSchedule(
        s.id(),
        s.tourId(),
        s.startsAt(),
        s.endsAt(),
        s.capacity(),
        s.reservedSeats(),
        s.availableSeats(),
        s.price(),
        s.priceVersion(),
        s.version() + 1,
        s.status(),
        List.copyOf(accommodations),
        List.copyOf(transports));
  }

  private void replace(Tour t, TourSchedule s) {
    var list = new ArrayList<>(t.schedules());
    list.removeIf(x -> x.id().equals(s.id()));
    list.add(s);
    list.sort(Comparator.comparing(TourSchedule::startsAt).thenComparing(TourSchedule::id));
    store.save(
        new Tour(
            t.id(),
            t.direction(),
            t.title(),
            t.description(),
            t.durationDays(),
            t.status(),
            t.version() + 1,
            t.createdByEmployeeId(),
            List.copyOf(list)));
  }

  public Reservation reserve(String bid, CreateBookingInput i) {
    return store.atomic(
        () -> {
          var old = holds.get(bid);
          if (old != null) return old;
          var s = schedule(i.scheduleId());
          var t = get(s.tourId());
          require(
              i.travelerCount() > 0 && i.travelerCount() <= 100,
              "BAD_REQUEST",
              "Travelers must be in 1..100");
          require(
              t.status() == TourStatus.PUBLISHED
                  && t.direction().isActive()
                  && s.status() == ScheduleStatus.OPEN
                  && s.startsAt().isAfter(OffsetDateTime.now(clock)),
              "INVALID_STATE",
              "Schedule is not bookable");
          require(serviced(s), "INVALID_STATE", "Schedule has no accommodation or transport");
          require(
              s.priceVersion() == i.expectedPriceVersion(), "PRICE_CHANGED", "Price has changed");
          require(
              s.availableSeats() >= i.travelerCount(), "INSUFFICIENT_SEATS", "Not enough seats");
          var result = new Reservation(bid, t, s, i.travelerCount());
          seats(t, s, i.travelerCount());
          holds.put(bid, result);
          return result;
        });
  }

  public void release(String bid) {
    store.atomic(
        () -> {
          var hold = holds.get(bid);
          require(hold != null, "CONFLICT", "Reservation not found in local stub");
          var s = schedule(hold.schedule().id());
          seats(get(s.tourId()), s, -hold.seats());
          holds.remove(bid);
          return null;
        });
  }

  public void release(Booking b) {
    store.atomic(
        () -> {
          var s = schedule(b.scheduleId());
          seats(get(s.tourId()), s, -b.travelerCount());
          holds.remove(b.id());
          return null;
        });
  }

  private void seats(Tour t, TourSchedule s, int delta) {
    int n = s.reservedSeats() + delta;
    require(n >= 0 && n <= s.capacity(), "CONFLICT", "Invalid reservation count");
    replace(
        t,
        new TourSchedule(
            s.id(),
            s.tourId(),
            s.startsAt(),
            s.endsAt(),
            s.capacity(),
            n,
            s.capacity() - n,
            s.price(),
            s.priceVersion(),
            s.version() + 1,
            s.status(),
            s.accommodations(),
            s.transports()));
  }
}
