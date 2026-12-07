package by.bsuir.travel.tour.service;

import by.bsuir.travel.business.*;
import by.bsuir.travel.contracts.*;
import by.bsuir.travel.contracts.Commands.*;
import by.bsuir.travel.contracts.Model.*;
import by.bsuir.travel.persistence.JdbcStore;
import com.fasterxml.jackson.databind.DeserializationFeature;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;
import java.util.function.*;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
public class BusinessConfiguration {
  @Bean
  public Jackson2ObjectMapperBuilderCustomizer strictJson() {
    return builder ->
        builder
            .featuresToDisable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .featuresToEnable(
                DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
  }

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  TourBusiness commands(
      TourReadService read, JdbcTemplate j, PlatformTransactionManager manager, EntityManager em) {
    var store =
        new JdbcStore<Tour>(
            j,
            new TransactionTemplate(manager),
            () -> {
              em.clear();
              return read.all();
            },
            t -> {
              j.update(
                  "insert into"
                      + " tours(id,direction_id,title,description,duration_days,status,created_by_employee_id,version)"
                      + " values (?::uuid,?::uuid,?,?,?,?,?::uuid,?) on conflict(id) do update set"
                      + " title=excluded.title,description=excluded.description,duration_days=excluded.duration_days,status=excluded.status,version=excluded.version",
                  t.id(),
                  t.direction().id(),
                  t.title(),
                  t.description(),
                  t.durationDays(),
                  t.status().name(),
                  t.createdByEmployeeId(),
                  t.version());
              for (var s : t.schedules())
                j.update(
                    "insert into"
                        + " tour_schedules(id,tour_id,starts_at,ends_at,capacity,reserved_seats,base_price_minor,currency,price_version,version,status)"
                        + " values (?::uuid,?::uuid,?,?,?,?,?,?,?,?,?) on conflict(id) do update"
                        + " set starts_at=excluded.starts_at,ends_at=excluded.ends_at,capacity=excluded.capacity,reserved_seats=excluded.reserved_seats,base_price_minor=excluded.base_price_minor,price_version=excluded.price_version,version=excluded.version,status=excluded.status",
                    s.id(),
                    s.tourId(),
                    s.startsAt(),
                    s.endsAt(),
                    s.capacity(),
                    s.reservedSeats(),
                    s.price().amountMinor(),
                    s.price().currency(),
                    s.priceVersion(),
                    s.version(),
                    s.status().name());
              // Services are append-only, so existing rows are left untouched.
              for (var s : t.schedules()) {
                for (var a : s.accommodations())
                  j.update(
                      "insert into accommodations"
                          + "(id,schedule_id,name,address,check_in_at,check_out_at,room_type)"
                          + " values (?::uuid,?::uuid,?,?,?,?,?) on conflict(id) do nothing",
                      a.id(),
                      s.id(),
                      a.name(),
                      a.address(),
                      a.checkInAt(),
                      a.checkOutAt(),
                      a.roomType());
                for (var x : s.transports())
                  j.update(
                      "insert into transports"
                          + "(id,schedule_id,kind,carrier,route_number,departure_at,arrival_at)"
                          + " values (?::uuid,?::uuid,?,?,?,?,?) on conflict(id) do nothing",
                      x.id(),
                      s.id(),
                      x.kind().name(),
                      x.carrier(),
                      x.routeNumber(),
                      x.departureAt(),
                      x.arrivalAt());
              }
            }).lookup(
            id -> {
              em.clear();
              return read.matching(id);
            });
    return new TourBusiness(
        store,
        () -> {
          em.clear();
          return read.directions(new ListDirectionsRequest(false));
        },
        d -> {
          by.bsuir.travel.persistence.EventJournal.logCommitted(
              "DirectionSaved",
              d.id(),
              d.isActive() ? "ACTIVE" : "INACTIVE",
              org.slf4j.MDC.get("correlationId"));
          j.update(
              "insert into directions(id,country,city,description,is_active)"
                  + " values (?::uuid,?,?,?,?) on conflict(id) do update set"
                  + " country=excluded.country,city=excluded.city,"
                  + "description=excluded.description,is_active=excluded.is_active",
              d.id(),
              d.country(),
              d.city(),
              d.description(),
              d.isActive());
        },
        clock());
  }
}
