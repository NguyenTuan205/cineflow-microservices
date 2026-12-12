package com.cineflow.showtime.config;

import com.cineflow.showtime.dto.MovieResponse;
import com.cineflow.showtime.dto.ShowtimeResponse;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Configuration
@EnableCaching
public class RedisCacheConfig {

    public static final String CACHE_MOVIES = "movies";
    public static final String CACHE_MOVIE = "movie";
    public static final String CACHE_SHOWTIMES = "showtimes";
    public static final String CACHE_SHOWTIME = "showtime";

    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        ObjectMapper objectMapper = createCacheObjectMapper();

        RedisCacheConfiguration defaultConfig = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(10))
                .disableCachingNullValues()
                .prefixCacheNameWith("showtime:")
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()));

        JavaType movieListType = objectMapper.getTypeFactory()
                .constructCollectionType(List.class, MovieResponse.class);
        JavaType showtimeListType = objectMapper.getTypeFactory()
                .constructCollectionType(List.class, ShowtimeResponse.class);

        Map<String, RedisCacheConfiguration> cacheConfigs = Map.of(
                CACHE_MOVIES, withJsonSerializer(defaultConfig, Duration.ofMinutes(10), objectMapper, movieListType),
                CACHE_MOVIE, withJsonSerializer(defaultConfig, Duration.ofMinutes(10), objectMapper, MovieResponse.class),
                CACHE_SHOWTIMES, withJsonSerializer(defaultConfig, Duration.ofMinutes(5), objectMapper, showtimeListType),
                CACHE_SHOWTIME, withJsonSerializer(defaultConfig, Duration.ofMinutes(5), objectMapper, ShowtimeResponse.class)
        );

        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaultConfig)
                .withInitialCacheConfigurations(cacheConfigs)
                .build();
    }

    private ObjectMapper createCacheObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE);
        return mapper;
    }

    private RedisCacheConfiguration withJsonSerializer(
            RedisCacheConfiguration baseConfig,
            Duration ttl,
            ObjectMapper objectMapper,
            Class<?> targetType
    ) {
        Jackson2JsonRedisSerializer<?> serializer = new Jackson2JsonRedisSerializer<>(objectMapper, targetType);
        return baseConfig
                .entryTtl(ttl)
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(serializer));
    }

    private RedisCacheConfiguration withJsonSerializer(
            RedisCacheConfiguration baseConfig,
            Duration ttl,
            ObjectMapper objectMapper,
            JavaType targetType
    ) {
        Jackson2JsonRedisSerializer<?> serializer = new Jackson2JsonRedisSerializer<>(objectMapper, targetType);
        return baseConfig
                .entryTtl(ttl)
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(serializer));
    }
}
