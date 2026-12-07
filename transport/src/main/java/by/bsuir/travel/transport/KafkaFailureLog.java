package by.bsuir.travel.transport;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.*;
import org.springframework.kafka.listener.RetryListener;

/** Records which message failed, on which attempt, and whether it reached its dead-letter topic. */
final class KafkaFailureLog implements RetryListener {
  private static final Logger log = LoggerFactory.getLogger(KafkaFailureLog.class);
  private final ObjectMapper mapper;

  KafkaFailureLog(ObjectMapper mapper) {
    this.mapper = mapper;
  }

  @Override
  public void failedDelivery(ConsumerRecord<?, ?> record, Exception ex, int deliveryAttempt) {
    log.warn("kafka failed {} attempt={} error={}", describe(record), deliveryAttempt, root(ex));
  }

  @Override
  public void recovered(ConsumerRecord<?, ?> record, Exception ex) {
    log.error("kafka dead-letter {} error={}", describe(record), root(ex));
  }

  @Override
  public void recoveryFailed(ConsumerRecord<?, ?> record, Exception original, Exception failure) {
    log.error(
        "kafka dead-letter publish failed; offset kept {} error={}",
        describe(record),
        root(failure));
  }

  String describe(ConsumerRecord<?, ?> record) {
    String eventId = "-", correlationId = "-";
    try {
      var json = mapper.readTree(String.valueOf(record.value()));
      eventId = safe(json.path("eventId").asText("-"));
      correlationId = safe(json.path("correlationId").asText("-"));
    } catch (Exception unreadable) {
      // A malformed payload is still identified by its topic position.
    }
    return "topic=%s partition=%d offset=%d eventId=%s correlationId=%s"
        .formatted(record.topic(), record.partition(), record.offset(), eventId, correlationId);
  }

  private static String safe(String value) {
    return value.matches("[a-zA-Z0-9-]{1,64}") ? value : "-";
  }

  private static String root(Throwable error) {
    while (error.getCause() != null && error.getCause() != error) error = error.getCause();
    return error.getClass().getSimpleName();
  }
}
