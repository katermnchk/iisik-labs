package by.bsuir.travel.transport;

import static org.junit.jupiter.api.Assertions.*;

import by.bsuir.travel.contracts.DomainException;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;

class TemporaryFailureTest {
  @Test
  void databaseAndDependencyOutagesAreRetried() {
    for (Throwable error :
        new Throwable[] {
          new CannotCreateTransactionException("no connection"),
          new CannotGetJdbcConnectionException("no connection"),
          new QueryTimeoutException("slow"),
          new IllegalStateException(new SQLException("terminated", "57P01")),
          new DomainException("SERVICE_UNAVAILABLE", "dependency")
        }) assertTrue(TemporaryFailure.is(new RuntimeException(error)), error.toString());
  }

  @Test
  void badDataGoesToTheDeadLetterTopic() {
    for (Throwable error :
        new Throwable[] {
          new IllegalArgumentException("payload"),
          new IllegalStateException("cannot apply"),
          new DataIntegrityViolationException("constraint"),
          new SQLException("constraint", "23505"),
          new DomainException("NOT_FOUND", "missing")
        }) assertFalse(TemporaryFailure.is(error), error.toString());
  }
}
