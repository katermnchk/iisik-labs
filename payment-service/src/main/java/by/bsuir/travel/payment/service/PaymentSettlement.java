package by.bsuir.travel.payment.service;

import by.bsuir.travel.contracts.*;
import by.bsuir.travel.contracts.Clients.*;
import by.bsuir.travel.contracts.Identity.*;
import by.bsuir.travel.contracts.Model.*;
import by.bsuir.travel.contracts.Model.Money;
import by.bsuir.travel.contracts.Model.Refund;
import by.bsuir.travel.contracts.Model.RefundStatus;
import by.bsuir.travel.persistence.BookingLock;
import by.bsuir.travel.transport.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentSettlement implements Settlement {
  private final JdbcTemplate j;
  private final PaymentReadService read;
  private final BookingClient bookings;
  private final PaymentAdmission admission;
  private final ObjectMapper mapper;

  @org.springframework.beans.factory.annotation.Autowired
  public PaymentSettlement(
      JdbcTemplate j, PaymentReadService r, RpcClient rpc, Environment e, ObjectMapper m) {
    this(
        j,
        r,
        rpc.proxy(e.getProperty("BOOKING_RPC", "localhost:9093"), BookingClient.class),
        rpc.proxy(e.getProperty("BOOKING_RPC", "localhost:9093"), PaymentAdmission.class),
        m);
  }

  PaymentSettlement(
      JdbcTemplate j,
      PaymentReadService r,
      BookingClient bookings,
      PaymentAdmission admission,
      ObjectMapper m) {
    this.j = j;
    read = r;
    this.bookings = bookings;
    this.admission = admission;
    mapper = m;
  }

  @Transactional
  public Payment confirmPayment(String id, Principal actor) {
    by.bsuir.travel.business.Rules.role(actor, RoleCode.ADMIN, RoleCode.EMPLOYEE);
    ReadSupport.id(id);
    // The booking of a payment never changes, so it can be read before taking its lock.
    // Plain JDBC: a JPA read here would stay cached and hide changes made before the lock.
    BookingLock.acquire(
        j,
        ReadSupport.found(
            j
                .queryForList("select booking_id from payments where id=?::uuid", String.class, id)
                .stream()
                .findFirst()));
    var p = ReadSupport.found(read.matching(id).stream().filter(x -> x.id().equals(id)).findFirst());
    if (p.status() == PaymentStatus.SUCCEEDED) return p;
    if (p.status() != PaymentStatus.PENDING)
      throw new DomainException("INVALID_STATE", "Payment is not pending");
    var b = bookings.booking(new GetBookingRequest(p.bookingId()));
    if (b.status() != BookingStatus.PENDING_PAYMENT
        || b.holdExpiresAt() == null
        || !b.holdExpiresAt().isAfter(OffsetDateTime.now()))
      throw new DomainException("INVALID_STATE", "Booking is not payable");
    j.update("update payments set status='SUCCEEDED',updated_at=now() where id=?::uuid", id);
    var result =
        new Payment(
            p.id(),
            p.bookingId(),
            p.amount(),
            PaymentStatus.SUCCEEDED,
            p.paymentUrl(),
            p.createdAt());
    Outbox.add(j, mapper, "PaymentSucceeded", id, new PaymentSettled(result, b));
    return result;
  }

  /** The booking lock serializes create, confirm, expiry and refund of its payments. */
  @Transactional
  public Boolean expirePayment(String bookingId) {
    ReadSupport.id(bookingId);
    BookingLock.acquire(j, bookingId);
    if (read.matching(bookingId).stream()
        .anyMatch(
            p ->
                ReadSupport.sameId(p.bookingId(), bookingId)
                    && (p.status() == PaymentStatus.SUCCEEDED
                        || p.status() == PaymentStatus.REFUND_PENDING
                        || p.status() == PaymentStatus.REFUNDED))) return false;
    // Do not release the payment lock before Booking commits the terminal decision.
    if (!admission.expireBooking(bookingId)) return false;
    j.update(
        "update payments set status='FAILED',updated_at=now()"
            + " where booking_id=?::uuid and status='PENDING'",
        bookingId);
    by.bsuir.travel.persistence.EventJournal.logCommitted(
        "PaymentExpired", bookingId, "FAILED", org.slf4j.MDC.get("correlationId"));
    return true;
  }

  @Transactional
  public Refund requestRefund(RefundRequest input) {
    String bookingId = input.bookingId();
    ReadSupport.id(bookingId);
    BookingLock.acquire(j, bookingId);
    var booking = bookings.booking(new GetBookingRequest(bookingId));
    if (booking.status() != BookingStatus.CANCELLING
        && booking.status() != BookingStatus.REFUND_PENDING
        && booking.status() != BookingStatus.CANCELLED)
      throw new DomainException("INVALID_STATE", "Booking is not being cancelled");
    j.update(
        "update payments set status='FAILED',updated_at=now()"
            + " where booking_id=?::uuid and status='PENDING'",
        bookingId);
    for (var p : read.matching(bookingId)) {
      if (!ReadSupport.sameId(p.bookingId(), bookingId)) continue;
      if (p.status() == PaymentStatus.REFUNDED) return refund(p, OffsetDateTime.now());
      if (p.status() != PaymentStatus.SUCCEEDED && p.status() != PaymentStatus.REFUND_PENDING)
        continue;
      var result = refund(p, OffsetDateTime.now());
      j.update("update payments set status='REFUNDED',updated_at=now() where id=?::uuid", p.id());
      j.update(
          "insert into refunds(id,payment_id,amount_minor,status,provider_refund_id,created_at)"
              + " values (?::uuid,?::uuid,?,'SUCCEEDED',?,?)",
          result.refundId(),
          p.id(),
          p.amount().amountMinor(),
          result.providerRefundId(),
          result.createdAt());
      var refunded =
          new Payment(
              p.id(),
              p.bookingId(),
              p.amount(),
              PaymentStatus.REFUNDED,
              p.paymentUrl(),
              p.createdAt());
      Outbox.add(j, mapper, "PaymentRefunded", p.id(), new PaymentSettled(refunded, booking));
      return result;
    }
    return new Refund(null, null, new Money(0, "BYN"), RefundStatus.SUCCEEDED, null, null);
  }

  /** The laboratory provider returns money at once; one payment has one full refund. */
  private static Refund refund(Payment p, OffsetDateTime at) {
    String id =
        UUID.nameUUIDFromBytes(("refund:" + p.id()).getBytes(StandardCharsets.UTF_8)).toString();
    return new Refund(id, p.id(), p.amount(), RefundStatus.SUCCEEDED, "LAB_REFUND:" + p.id(), at);
  }
}
