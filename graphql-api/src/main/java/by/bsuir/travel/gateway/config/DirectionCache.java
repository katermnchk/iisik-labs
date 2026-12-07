package by.bsuir.travel.gateway.config;

import java.util.List;
import org.slf4j.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Keys of the cached direction catalog and their invalidation after administrative changes. */
@Component
public class DirectionCache {
  private static final Logger log = LoggerFactory.getLogger(DirectionCache.class);
  private final StringRedisTemplate redis;

  public DirectionCache(StringRedisTemplate redis) {
    this.redis = redis;
  }

  static String key(boolean activeOnly) {
    return "travel:cache:directions:" + activeOnly;
  }

  public void evictDirections() {
    try {
      redis.delete(List.of(key(true), key(false)));
      log.info("cache evict keys={},{}", key(true), key(false));
    } catch (Exception e) {
      log.warn("cache eviction unavailable; entries expire by TTL error={}", e.toString());
    }
  }
}
