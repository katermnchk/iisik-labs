package by.bsuir.travel.gateway.config;

import static org.junit.jupiter.api.Assertions.*;

import by.bsuir.travel.contracts.DomainException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;

class AuthClientRetryTest {
  private HttpServer server;
  private final AtomicInteger calls = new AtomicInteger();
  private volatile int failures;
  private volatile String code = "SERVICE_UNAVAILABLE";
  private AuthClient client;

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          boolean fail = calls.incrementAndGet() <= failures;
          byte[] body = (fail ? "{\"code\":\"" + code + "\"}" : "true").getBytes();
          exchange.sendResponseHeaders(fail ? 503 : 200, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
    client =
        new AuthClient(
            new MockEnvironment()
                .withProperty("AUTH_URL", "http://127.0.0.1:" + server.getAddress().getPort()),
            new ObjectMapper());
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private Boolean call(String path) {
    return client.call(path, Map.of(), "token", Boolean.class);
  }

  @Test
  void tokenCheckRecoversFromTemporaryFailure() {
    failures = 2;
    assertTrue(call("/auth/validate"));
    assertEquals(3, calls.get());
  }

  @Test
  void tokenCheckStopsAfterThreeAttempts() {
    failures = 10;
    assertThrows(DomainException.class, () -> call("/auth/validate"));
    assertEquals(3, calls.get());
  }

  @Test
  void writesAndRejectionsAreNotRepeated() {
    failures = 10;
    assertThrows(DomainException.class, () -> call("/auth/register"));
    assertEquals(1, calls.get());
    code = "UNAUTHENTICATED";
    assertThrows(DomainException.class, () -> call("/auth/validate"));
    assertEquals(2, calls.get());
  }
}
