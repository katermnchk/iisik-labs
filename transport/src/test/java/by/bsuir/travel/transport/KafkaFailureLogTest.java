package by.bsuir.travel.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

class KafkaFailureLogTest {
  private final KafkaFailureLog log = new KafkaFailureLog(new ObjectMapper());

  @Test
  void identifiesEventAndScenario() {
    var record =
        new ConsumerRecord<>(
            "payment.events.v1", 1, 7, "k", "{\"eventId\":\"e-1\",\"correlationId\":\"c-1\"}");
    assertEquals(
        "topic=payment.events.v1 partition=1 offset=7 eventId=e-1 correlationId=c-1",
        log.describe(record));
  }

  @Test
  void malformedOrHostilePayloadCannotInjectLogText() {
    for (String payload : new String[] {"not json", "{\"eventId\":\"a\\nERROR forged\"}"}) {
      var record = new ConsumerRecord<>("t", 0, 0, "k", payload);
      assertEquals("topic=t partition=0 offset=0 eventId=- correlationId=-", log.describe(record));
    }
  }
}
