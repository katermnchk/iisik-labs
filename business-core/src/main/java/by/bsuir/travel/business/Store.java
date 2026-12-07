package by.bsuir.travel.business;

import java.util.*;
import java.util.function.Supplier;

public interface Store<T> {
  List<T> all();

  /**
   * Records that carry the identifier as their own, a parent's or a child's, so callers do not load
   * the whole table. The result may be wider than needed: callers still check the exact field.
   */
  default List<T> matching(String id) {
    return all();
  }

  void save(T value);

  record Change(String reason, String actorId) {}

  default void save(T value, String reason, String actorId) {
    save(value);
  }

  String receipt(String key, String fingerprint);

  void receipt(String key, String fingerprint, String resultId);

  <R> R atomic(Supplier<R> action);

  /** Like {@link #atomic(Supplier)}, but only excludes other work on the same booking. */
  default <R> R atomicFor(String bookingId, Supplier<R> action) {
    return atomic(action);
  }
}
