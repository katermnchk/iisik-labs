package by.bsuir.travel.notification.service;

import by.bsuir.travel.contracts.Identity.*;
import by.bsuir.travel.contracts.Model.*;
import by.bsuir.travel.transport.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BusinessEvents {
  private final JdbcTemplate j;
  private final ObjectMapper mapper;
  private final Logger log = LoggerFactory.getLogger(BusinessEvents.class);

  public BusinessEvents(JdbcTemplate j, ObjectMapper m) {
    this.j = j;
    mapper = m;
  }

  @KafkaListener(
      topics = {TopicCatalog.USER, TopicCatalog.TOUR, TopicCatalog.BOOKING, TopicCatalog.PAYMENT},
      groupId = "travel-notification-v1")
  @Transactional(rollbackFor = Exception.class)
  public void consume(ConsumerRecord<String, String> record) throws Exception {
    var event = Outbox.read(mapper, record);
    MDC.put("correlationId", event.correlationId());
    try {
      if (event.eventType().equals("UserUpdated")) {
        log.info("kafka filtered type=UserUpdated eventId={}", event.eventId());
        return;
      }
      if (!EventInbox.first(j, "notification", event)) {
        log.info("kafka duplicate eventId={}", event.eventId());
        return;
      }
      if (event.eventType().equals("TourChanged")) {
        var tour = mapper.treeToValue(event.payload(), Tour.class);
        if (!event.aggregateId().equals(tour.id()))
          throw new IllegalArgumentException("Tour identity");
        if (EventInbox.latest(j, "notification-tour", event)) tourChanged(tour, event);
        consumed(record, event);
        return;
      }
      String uid, bid = null, kind, title, body;
      switch (event.eventType()) {
        case "UserRegistered" -> {
          var u = mapper.treeToValue(event.payload(), User.class);
          if (!event.aggregateId().equals(u.id()))
            throw new IllegalArgumentException("User identity");
          uid = u.id();
          kind = "WELCOME";
          title = "Добро пожаловать";
          body = u.firstName() + ", регистрация завершена";
        }
        case "BookingStatusChanged" -> {
          var b = mapper.treeToValue(event.payload(), Booking.class);
          if (!event.aggregateId().equals(b.id()))
            throw new IllegalArgumentException("Booking identity");
          uid = b.clientId();
          bid = b.id();
          j.update(
              "insert into booking_recipients(booking_id,user_id,schedule_id,active)"
                  + " values (?::uuid,?::uuid,?::uuid,?) on conflict(booking_id) do update"
                  + " set active=excluded.active",
              b.id(),
              b.clientId(),
              b.scheduleId(),
              b.status() == BookingStatus.PENDING_PAYMENT || b.status() == BookingStatus.CONFIRMED);
          kind = "BOOKING_STATUS";
          title = "Бронирование " + b.status().name();
          body = b.tourTitle();
        }
        case "PaymentSucceeded" -> {
          var value = mapper.treeToValue(event.payload(), PaymentSettled.class);
          if (!event.aggregateId().equals(value.payment().id()))
            throw new IllegalArgumentException("Payment identity");
          uid = value.booking().clientId();
          bid = value.booking().id();
          kind = "PAYMENT_STATUS";
          title = "Платёж SUCCEEDED";
          body = value.booking().tourTitle();
        }
        case "PaymentRefunded" -> {
          var value = mapper.treeToValue(event.payload(), PaymentSettled.class);
          if (!event.aggregateId().equals(value.payment().id()))
            throw new IllegalArgumentException("Payment identity");
          uid = value.booking().clientId();
          bid = value.booking().id();
          kind = "PAYMENT_STATUS";
          title = "Возврат выполнен";
          body = value.booking().tourTitle();
        }
        default -> throw new IllegalArgumentException("Unsupported notification event");
      }
      notify(event.eventId(), uid, bid, kind, title, body, event.occurredAt());
      consumed(record, event);
    } finally {
      MDC.remove("correlationId");
    }
  }

  /** Participants are told only about what they would notice; the booked price never changes. */
  private void tourChanged(Tour tour, Outbox.Event event) throws Exception {
    for (var schedule : tour.schedules()) {
      String signature = TourSignature.of(mapper, tour, schedule);
      var old =
          j.queryForList(
              "select signature from schedule_snapshots where schedule_id=?::uuid",
              String.class,
              schedule.id());
      j.update(
          "insert into schedule_snapshots(schedule_id,signature) values (?::uuid,?)"
              + " on conflict(schedule_id) do update set signature=excluded.signature",
          schedule.id(),
          signature);
      if (old.isEmpty() || old.get(0).equals(signature)) continue;
      for (var row :
          j.queryForList(
              "select booking_id,user_id from booking_recipients"
                  + " where schedule_id=?::uuid and active",
              schedule.id())) {
        String bookingId = row.get("booking_id").toString();
        notify(
            java.util
                .UUID
                .nameUUIDFromBytes(
                    (event.eventId() + ":" + bookingId)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .toString(),
            row.get("user_id").toString(),
            bookingId,
            "TOUR_CHANGE",
            "Изменение тура",
            tour.title(),
            event.occurredAt());
      }
    }
  }

  private void notify(
      String id,
      String userId,
      String bookingId,
      String kind,
      String title,
      String body,
      java.time.OffsetDateTime at) {
    j.update(
        "insert into notifications(id,user_id,booking_id,kind,title,body,status,created_at)"
            + " values (?::uuid,?::uuid,?::uuid,?,?,?,'SENT',?)",
        id,
        userId,
        bookingId,
        kind,
        title,
        body,
        at);
    j.update(
        "insert into"
            + " notification_deliveries(id,notification_id,channel,status,attempt_no,sent_at)"
            + " values (?::uuid,?::uuid,'IN_APP','SENT',1,now())",
        java.util.UUID.randomUUID().toString(),
        id);
  }

  private void consumed(ConsumerRecord<String, String> record, Outbox.Event event) {
    log.info(
        "kafka consumed service=notification topic={} partition={} offset={} eventId={}"
            + " correlationId={}",
        record.topic(),
        record.partition(),
        record.offset(),
        event.eventId(),
        event.correlationId());
  }
}
