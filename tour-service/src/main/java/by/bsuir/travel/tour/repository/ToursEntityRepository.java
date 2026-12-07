package by.bsuir.travel.tour.repository;

import by.bsuir.travel.tour.model.*;
import java.time.*;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ToursEntityRepository extends JpaRepository<ToursEntity, UUID> {
  /** Published tours of active directions that still have an open departure ahead. */
  @Query(
      "select t from ToursEntity t where t.status = 'PUBLISHED'"
          + " and exists (select 1 from DirectionsEntity d"
          + " where d.id = t.directionId and d.isActive = true)"
          + " and exists (select 1 from TourSchedulesEntity s"
          + " where s.tourId = t.id and s.status = 'OPEN' and s.startsAt > :now)")
  List<ToursEntity> findBookable(@Param("now") OffsetDateTime now);

  /** Tours that have the identifier as their own, their direction's or their departure's. */
  @Query(
      value =
          "select * from tours where id in ("
              + "select id from tours where id = :id"
              + " union select id from tours where direction_id = :id"
              + " union select tour_id from tour_schedules where id = :id)",
      nativeQuery = true)
  List<ToursEntity> findRelated(@Param("id") UUID id);
}
