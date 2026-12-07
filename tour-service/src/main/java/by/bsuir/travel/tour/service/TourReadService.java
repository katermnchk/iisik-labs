package by.bsuir.travel.tour.service;

import by.bsuir.travel.contracts.*;
import by.bsuir.travel.contracts.Clients.TourClient;
import by.bsuir.travel.contracts.Model.*;
import by.bsuir.travel.tour.model.*;
import by.bsuir.travel.tour.repository.*;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class TourReadService implements TourClient {
  private final DirectionsEntityRepository directions;
  private final ToursEntityRepository tours;
  private final TourSchedulesEntityRepository tourschedules;
  private final AccommodationsEntityRepository accommodations;
  private final TransportsEntityRepository transports;

  public TourReadService(
      DirectionsEntityRepository directions,
      ToursEntityRepository tours,
      TourSchedulesEntityRepository tourschedules,
      AccommodationsEntityRepository accommodations,
      TransportsEntityRepository transports) {
    this.directions = directions;
    this.tours = tours;
    this.tourschedules = tourschedules;
    this.accommodations = accommodations;
    this.transports = transports;
  }

  public List<Tour> all() {
    return load(tours.findAll());
  }

  public List<Tour> matching(String id) {
    return load(tours.findRelated(UUID.fromString(id)));
  }

  /** Reads the related rows in one query per table, whatever the number of tours. */
  private List<Tour> load(List<ToursEntity> found) {
    if (found.isEmpty()) return List.of();
    Map<UUID, Direction> places =
        directions
            .findAllById(found.stream().map(ToursEntity::getDirectionId).distinct().toList())
            .stream()
            .collect(Collectors.toMap(DirectionsEntity::getId, this::direction));
    var rows = tourschedules.findByTourIdIn(found.stream().map(ToursEntity::getId).toList());
    var ids = rows.stream().map(TourSchedulesEntity::getId).toList();
    var stays =
        accommodations.findByScheduleIdIn(ids).stream()
            .collect(Collectors.groupingBy(AccommodationsEntity::getScheduleId));
    var rides =
        transports.findByScheduleIdIn(ids).stream()
            .collect(Collectors.groupingBy(TransportsEntity::getScheduleId));
    var departures =
        rows.stream()
            .collect(
                Collectors.groupingBy(
                    TourSchedulesEntity::getTourId,
                    Collectors.mapping(
                        s ->
                            schedule(
                                s,
                                stays.getOrDefault(s.getId(), List.of()),
                                rides.getOrDefault(s.getId(), List.of())),
                        Collectors.toList())));
    return found.stream()
        .map(
            x ->
                new Tour(
                    x.getId().toString(),
                    Objects.requireNonNull(places.get(x.getDirectionId())),
                    x.getTitle(),
                    x.getDescription(),
                    x.getDurationDays(),
                    TourStatus.valueOf(x.getStatus()),
                    x.getVersion(),
                    x.getCreatedByEmployeeId().toString(),
                    departures.getOrDefault(x.getId(), List.of()).stream()
                        .sorted(
                            Comparator.comparing(TourSchedule::startsAt)
                                .thenComparing(TourSchedule::id))
                        .toList()))
        .toList();
  }

  private Direction direction(DirectionsEntity d) {
    return new Direction(
        d.getId().toString(), d.getCountry(), d.getCity(), d.getDescription(), d.getIsActive());
  }

  private TourSchedule schedule(
      TourSchedulesEntity s,
      List<AccommodationsEntity> stays,
      List<TransportsEntity> rides) {
    List<Accommodation> a =
        stays.stream()
            .sorted(Comparator.comparing(AccommodationsEntity::getId))
            .map(
                x ->
                    new Accommodation(
                        x.getId().toString(),
                        x.getScheduleId().toString(),
                        x.getName(),
                        x.getAddress(),
                        x.getCheckInAt(),
                        x.getCheckOutAt(),
                        x.getRoomType()))
            .toList();
    List<Transport> t =
        rides.stream()
            .sorted(Comparator.comparing(TransportsEntity::getId))
            .map(
                x ->
                    new Transport(
                        x.getId().toString(),
                        x.getScheduleId().toString(),
                        TransportKind.valueOf(x.getKind()),
                        x.getCarrier(),
                        x.getRouteNumber(),
                        x.getDepartureAt(),
                        x.getArrivalAt()))
            .toList();
    return new TourSchedule(
        s.getId().toString(),
        s.getTourId().toString(),
        s.getStartsAt(),
        s.getEndsAt(),
        s.getCapacity(),
        s.getReservedSeats(),
        s.getCapacity() - s.getReservedSeats(),
        new Money(s.getBasePriceMinor(), s.getCurrency()),
        s.getPriceVersion(),
        s.getVersion(),
        ScheduleStatus.valueOf(s.getStatus()),
        a,
        t);
  }

  public Page<Tour> tours(ListToursRequest r) {
    return TourSearch.search(load(tours.findBookable(OffsetDateTime.now())), r);
  }

  public Tour tour(GetTourRequest r) {
    ReadSupport.id(r.tourId());
    return ReadSupport.found(
        load(tours.findById(UUID.fromString(r.tourId())).stream().toList()).stream()
            .findFirst()
            .filter(
                t ->
                    r.viewerRole() == RoleCode.EMPLOYEE
                        || r.viewerRole() == RoleCode.ADMIN
                        || (t.status() == TourStatus.PUBLISHED && t.direction().isActive())));
  }

  public List<Direction> directions(ListDirectionsRequest r) {
    return directions.findAll().stream()
        .map(this::direction)
        .filter(d -> !r.activeOnly() || d.isActive())
        .sorted(Comparator.comparing(Direction::id))
        .toList();
  }
}
