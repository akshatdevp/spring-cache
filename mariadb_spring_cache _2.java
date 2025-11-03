package com.example.cache.mariadb;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.support.SimpleValueWrapper;
import org.springframework.stereotype.Service;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assertions;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Callable;

/**
 * MariaDb-backed Cache implementation with JSON serialization and support for generic types.
 */
class MariaDbCache implements Cache {
    private final String name;
    private final CacheEntryRepository repository;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final long ttlMillis; // optional TTL per cache instance

    public MariaDbCache(String name, CacheEntryRepository repository) {
        this(name, repository, 0);
    }

    public MariaDbCache(String name, CacheEntryRepository repository, long ttlMillis) {
        this.name = name;
        this.repository = repository;
        this.ttlMillis = ttlMillis;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public Object getNativeCache() {
        return repository;
    }

    @Override
    public ValueWrapper get(Object key) {
        Optional<CacheEntry> entryOpt = repository.findById(makeKey(key));
        if (entryOpt.isEmpty()) return null;

        CacheEntry entry = entryOpt.get();
        if (isExpired(entry)) {
            repository.deleteById(entry.getCacheKey());
            return null;
        }

        try {
            Object value = deserialize(entry.getCacheValue(), Object.class);
            return new SimpleValueWrapper(value);
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize cache value for key: " + key, e);
        }
    }

    @Override
    public <T> T get(Object key, Class<T> type) {
        Optional<CacheEntry> entryOpt = repository.findById(makeKey(key));
        if (entryOpt.isEmpty()) return null;

        CacheEntry entry = entryOpt.get();
        if (isExpired(entry)) {
            repository.deleteById(entry.getCacheKey());
            return null;
        }

        try {
            return deserialize(entry.getCacheValue(), type);
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize cache value for key: " + key, e);
        }
    }

    @Override
    public <T> T get(Object key, Callable<T> valueLoader) {
        ValueWrapper existing = get(key);
        if (existing != null) return (T) existing.get();

        try {
            T value = valueLoader.call();
            put(key, value);
            return value;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void put(Object key, Object value) {
        try {
            byte[] serialized = serialize(value);
            Long expiresAt = ttlMillis > 0 ? Instant.now().toEpochMilli() + ttlMillis : null;
            CacheEntry entry = new CacheEntry(makeKey(key), serialized, expiresAt);
            repository.save(entry);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize cache value for key: " + key, e);
        }
    }

    @Override
    public ValueWrapper putIfAbsent(Object key, Object value) {
        Optional<CacheEntry> existing = repository.findById(makeKey(key));
        if (existing.isPresent() && !isExpired(existing.get())) {
            try {
                Object existingValue = deserialize(existing.get().getCacheValue(), Object.class);
                return new SimpleValueWrapper(existingValue);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
        put(key, value);
        return null;
    }

    @Override
    public void evict(Object key) {
        repository.deleteById(makeKey(key));
    }

    @Override
    public void clear() {
        repository.deleteAll();
    }

    /* ------------------------ Helpers ------------------------ */

    private String makeKey(Object key) {
        return name + ":" + key.toString();
    }

    private boolean isExpired(CacheEntry entry) {
        Long expiresAt = entry.getExpiresAt();
        return expiresAt != null && expiresAt < Instant.now().toEpochMilli();
    }

    private byte[] serialize(Object value) throws Exception {
        if (value == null) return new byte[0];
        String json = objectMapper.writeValueAsString(value);
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private <T> T deserialize(byte[] data, Class<T> type) throws Exception {
        if (data == null || data.length == 0) return null;
        String json = new String(data, StandardCharsets.UTF_8);

        if (type.equals(Object.class)) {
            return objectMapper.readValue(json, new TypeReference<T>() {});
        }

        Type genericSuperclass = type.getGenericSuperclass();
        if (genericSuperclass instanceof ParameterizedType) {
            ParameterizedType pType = (ParameterizedType) genericSuperclass;
            return objectMapper.readValue(json, objectMapper.getTypeFactory().constructType(pType));
        }

        return objectMapper.readValue(json, type);
    }
}

/* ------------------------ Integration Test Example ------------------------ */

@Service
class UserService {
    private final Map<String, List<String>> userData = new HashMap<>();

    public UserService() {
        userData.put("A", Arrays.asList("Alice", "Alex"));
        userData.put("B", Arrays.asList("Bob", "Bella"));
    }

    @Cacheable("userCache")
    public List<String> getUsersByGroup(String groupId) {
        System.out.println("Fetching from DB for group: " + groupId);
        return userData.getOrDefault(groupId, Collections.emptyList());
    }
}

@SpringBootTest
class MariaDbCacheIntegrationTest {

    @Autowired
    private UserService userService;

    @Test
    void testGenericListCaching() {
        // First call should hit the DB
        List<String> firstCall = userService.getUsersByGroup("A");

        // Second call should hit cache, no DB print
        List<String> secondCall = userService.getUsersByGroup("A");

        Assertions.assertEquals(firstCall, secondCall);
        Assertions.assertTrue(secondCall.contains("Alice"));
    }
}