package com.example.cache.mariadb;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.lang.Nullable;

import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MariaDB-backed CacheManager — drop-in replacement for RedisCacheManager.
 */
public class MariaDbCacheManager implements CacheManager {

    private final CacheEntryRepository repository;
    private final Duration defaultTtl;
    private final Map<String, MariaDbCache> cacheMap = new ConcurrentHashMap<>();
    private final Map<String, Duration> perCacheTtls;

    public MariaDbCacheManager(CacheEntryRepository repository, Duration defaultTtl) {
        this(repository, defaultTtl, Collections.emptyMap());
    }

    public MariaDbCacheManager(CacheEntryRepository repository, Duration defaultTtl, Map<String, Duration> perCacheTtls) {
        this.repository = repository;
        this.defaultTtl = defaultTtl;
        this.perCacheTtls = perCacheTtls;
    }

    @Override
    @Nullable
    public Cache getCache(String name) {
        return cacheMap.computeIfAbsent(name, cacheName -> {
            Duration ttl = perCacheTtls.getOrDefault(cacheName, defaultTtl);
            return new MariaDbCache(cacheName, repository, ttl.toMillis());
        });
    }

    @Override
    public Collection<String> getCacheNames() {
        return Collections.unmodifiableSet(cacheMap.keySet());
    }

    /** Optional: manually clear all caches */
    public void clearAll() {
        cacheMap.values().forEach(Cache::clear);
    }
}
