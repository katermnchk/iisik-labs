package by.bsuir.travel.tour.repository;

import by.bsuir.travel.tour.model.*;
import java.time.*;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccommodationsEntityRepository extends JpaRepository<AccommodationsEntity, UUID> {
  List<AccommodationsEntity> findByScheduleIdIn(Collection<UUID> ids);
}
