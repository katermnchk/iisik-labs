package by.bsuir.travel.gateway.config;

import by.bsuir.travel.contracts.*;
import by.bsuir.travel.contracts.Identity.*;
import by.bsuir.travel.contracts.Model.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import org.slf4j.*;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class AuthClient {
  private static final Logger log = LoggerFactory.getLogger(AuthClient.class);
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
  private final String base;
  private final ObjectMapper mapper;

  public AuthClient(Environment e, ObjectMapper m) {
    base = e.getProperty("AUTH_URL", "http://localhost:8190");
    mapper = m;
  }

  public <T> T call(String path, Object input, String token, Class<T> type) {
    return call(path, input, token, type, null);
  }

  public <T> T call(String path, Object input, String token, Class<T> type, String correlationId) {
    // Only the token check changes nothing; registration, login and logout are sent once.
    int attempts = path.equals("/auth/validate") ? 3 : 1;
    for (int n = 1; ; n++) {
      long start = System.nanoTime();
      try {
        var result = send(path, input, token, type, correlationId);
        log.info(
            "http client target=auth path={} correlationId={} attempt={} durationMs={}",
            path,
            correlationId,
            n,
            (System.nanoTime() - start) / 1000000);
        return result;
      } catch (DomainException e) {
        log.warn(
            "http failure target=auth path={} correlationId={} attempt={} code={}",
            path,
            correlationId,
            n,
            e.getCode());
        if (n >= attempts || !"SERVICE_UNAVAILABLE".equals(e.getCode())) throw e;
        try {
          Thread.sleep(100L * n);
        } catch (InterruptedException x) {
          Thread.currentThread().interrupt();
          throw new DomainException("SERVICE_UNAVAILABLE", "Authentication interrupted");
        }
      }
    }
  }

  private <T> T send(String path, Object input, String token, Class<T> type, String correlationId) {
    try {
      var b =
          HttpRequest.newBuilder(URI.create(base + path))
              // Auth spends at most 2.7 s on its own calls, so an attempt here outlives it.
              .timeout(Duration.ofMillis(path.equals("/auth/validate") ? 3000 : 4000))
              .header("Content-Type", "application/json");
      if (correlationId != null) b.header("X-Correlation-Id", correlationId);
      if (token != null) b.header("Authorization", "Bearer " + token);
      var response =
          http.send(
              b.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(input))).build(),
              HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        var err = mapper.readTree(response.body());
        throw new DomainException(
            err.path("code").asText("SERVICE_UNAVAILABLE"),
            err.path("message").asText("Authentication service unavailable"));
      }
      return mapper.readValue(response.body(), type);
    } catch (DomainException e) {
      throw e;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new DomainException("SERVICE_UNAVAILABLE", "Authentication interrupted");
    } catch (Exception e) {
      throw new DomainException("SERVICE_UNAVAILABLE", "Authentication service unavailable");
    }
  }
}
