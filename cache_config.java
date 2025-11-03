@Configuration
@EnableCaching
public class CacheConfig {

    @Bean
    @Primary // ensures Spring uses MariaDbCacheManager instead of RedisCacheManager
    public CacheManager cacheManager(CacheEntryRepository repository) {
        // default TTL 10 minutes
        Duration defaultTtl = Duration.ofMinutes(10);

        // optional: per-cache TTL overrides
        Map<String, Duration> cacheTtls = Map.of(
            "shortCache", Duration.ofSeconds(30),
            "longCache", Duration.ofHours(1)
        );

        return new MariaDbCacheManager(repository, defaultTtl, cacheTtls);
    }
}
