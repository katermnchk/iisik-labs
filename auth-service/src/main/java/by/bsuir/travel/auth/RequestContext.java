package by.bsuir.travel.auth;

import io.grpc.Context;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.*;
import org.slf4j.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Continues the gateway's correlationId and limits the time spent on outgoing gRPC calls. */
@Component
public class RequestContext extends OncePerRequestFilter {
  private static final Logger log = LoggerFactory.getLogger(RequestContext.class);
  private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String cid = request.getHeader("X-Correlation-Id");
    if (cid == null || !cid.matches("[a-zA-Z0-9-]{1,64}")) cid = UUID.randomUUID().toString();
    var budget = Context.current().withDeadlineAfter(2700, TimeUnit.MILLISECONDS, scheduler);
    var previous = budget.attach();
    MDC.put("correlationId", cid);
    try {
      chain.doFilter(request, response);
    } finally {
      if (request.getRequestURI().startsWith("/auth/"))
        log.info(
            "auth operation={} status={} correlationId={}",
            request.getRequestURI().substring("/auth/".length()).replaceAll("[^a-z]", ""),
            response.getStatus(),
            cid);
      MDC.remove("correlationId");
      budget.detach(previous);
      budget.cancel(null);
    }
  }

  @Override
  public void destroy() {
    scheduler.shutdownNow();
  }
}
