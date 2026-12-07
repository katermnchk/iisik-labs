package by.bsuir.travel.persistence;

import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Serializes changes of one booking until the surrounding transaction ends. Other bookings are not
 * blocked, even while the holder waits for a remote service.
 */
public final class BookingLock {
  public static final String SQL = "select pg_advisory_xact_lock(417204, hashtext(?))";

  private BookingLock() {}

  public static void acquire(JdbcTemplate j, String bookingId) {
    j.queryForList(SQL, bookingId.toLowerCase(Locale.ROOT));
  }
}
