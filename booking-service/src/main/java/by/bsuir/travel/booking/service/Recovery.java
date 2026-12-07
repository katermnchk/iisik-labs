package by.bsuir.travel.booking.service;

import by.bsuir.travel.business.BookingBusiness;
import by.bsuir.travel.contracts.Identity.Settlement;
import by.bsuir.travel.contracts.Model.BookingStatus;
import by.bsuir.travel.transport.RpcClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class Recovery {
  private final JdbcTemplate j;
  private final Settlement payments;
  private final BookingBusiness bookings;
  private final Logger log = LoggerFactory.getLogger(Recovery.class);

  public Recovery(JdbcTemplate j, RpcClient rpc, Environment e, BookingBusiness bookings) {
    this.j = j;
    this.bookings = bookings;
    payments = rpc.proxy(e.getProperty("PAYMENT_RPC", "localhost:9094"), Settlement.class);
  }

  @Scheduled(fixedDelay = 10000)
  public void recover() {
    for (var row :
        j.queryForList(
            "select id from bookings where status='PENDING_PAYMENT'"
                + " and hold_expires_at<=now()")) {
      String id = row.get("id").toString();
      try {
        payments.expirePayment(id);
      } catch (Exception e) {
        log.warn("expiry deferred bookingId={} error={}", id, e.toString());
      }
    }
    // Departures cancelled by the operator, including bookings committed after the event.
    for (var row :
        j.queryForList(
            "select b.id,c.correlation_id from bookings b join cancelled_schedules c"
                + " on c.schedule_id=b.schedule_id"
                + " where b.status in ('PENDING_PAYMENT','CONFIRMED')")) {
      String id = row.get("id").toString();
      traced(
          row.get("correlation_id"),
          () -> bookings.cancelForDeparture(id),
          "departure cancellation",
          id);
    }
    for (var row :
        j.queryForList(
            "select b.id,c.correlation_id from bookings b left join cancelled_schedules c"
                + " on c.schedule_id=b.schedule_id"
                + " where b.status in ('CANCELLING','REFUND_PENDING')")) {
      String id = row.get("id").toString();
      traced(
          row.get("correlation_id"),
          () -> {
            var status = bookings.finishCancellation(id, "Cancellation recovered", null).status();
            if (status == BookingStatus.CANCELLED)
              log.info("recovered cancellation bookingId={}", id);
            else log.warn("refund deferred bookingId={} status={}", id, status);
          },
          "cancellation recovery",
          id);
    }
  }

  private void traced(Object correlationId, Runnable step, String name, String bookingId) {
    if (correlationId != null) MDC.put("correlationId", correlationId.toString());
    try {
      step.run();
    } catch (Exception e) {
      log.warn("{} deferred bookingId={} error={}", name, bookingId, e.toString());
    } finally {
      MDC.remove("correlationId");
    }
  }
}
