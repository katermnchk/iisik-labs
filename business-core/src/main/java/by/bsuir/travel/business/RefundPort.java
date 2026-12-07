package by.bsuir.travel.business;

/** What a cancellation needs to know about the money of a booking. */
public interface RefundPort {
  /** The booking was confirmed, so a refund is owed. */
  boolean paid(String bookingId);

  /** A payment was started, so Payment has something to close. */
  boolean paymentStarted(String bookingId);

  /** Idempotent: fails a pending payment and refunds a successful one. */
  void refund(String bookingId, String reason);

  RefundPort NONE =
      new RefundPort() {
        public boolean paid(String bookingId) {
          return false;
        }

        public boolean paymentStarted(String bookingId) {
          return false;
        }

        public void refund(String bookingId, String reason) {}
      };
}
