package by.bsuir.travel.transport;

import by.bsuir.travel.contracts.DomainException;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/** Failures that pass by themselves: an unavailable dependency or database, not bad data. */
final class TemporaryFailure {
  private TemporaryFailure() {}

  static boolean is(Throwable error) {
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof DomainException domain && "SERVICE_UNAVAILABLE".equals(domain.getCode()))
        return true;
      if (cause instanceof TransientDataAccessException
          || cause instanceof RecoverableDataAccessException
          || cause instanceof DataAccessResourceFailureException
          || cause instanceof CannotCreateTransactionException
          || cause instanceof TransactionSystemException
          || cause instanceof SQLTransientException) return true;
      // PostgreSQL: connection, rollback/deadlock, resources, operator intervention, system.
      if (cause instanceof SQLException sql
          && sql.getSQLState() != null
          && sql.getSQLState().matches("(08|40|53|57|58).*")) return true;
    }
    return false;
  }
}
