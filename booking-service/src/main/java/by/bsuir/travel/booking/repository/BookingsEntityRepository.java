package by.bsuir.travel.booking.repository;

import by.bsuir.travel.booking.model.*;
import java.time.*;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BookingsEntityRepository extends JpaRepository<BookingsEntity, UUID> {
  List<BookingsEntity> findByClientId(UUID id);

  List<BookingsEntity> findByIdOrClientId(UUID id, UUID clientId);
}
