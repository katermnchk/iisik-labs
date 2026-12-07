package by.bsuir.travel.gateway.config;

import static org.mockito.Mockito.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

class DirectionCacheTest {
  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

  @Test
  void evictsBothVariantsOfTheCatalog() {
    new DirectionCache(redis).evictDirections();
    verify(redis).delete(List.of("travel:cache:directions:true", "travel:cache:directions:false"));
  }

  @Test
  void unavailableRedisDoesNotFailTheOperation() {
    when(redis.delete(anyList())).thenThrow(new RedisConnectionFailureException("down"));
    new DirectionCache(redis).evictDirections();
  }
}
