package com.example.cache.mariadb;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.cache.Cache;
import org.springframework.cache.support.SimpleValueWrapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Callable;

/**
 * MariaDB-backed Cache implementation with JSON serialization (including type metadata).
 */
public class MariaDbCache implements Cache {
    private final String name;
    private final CacheEntryRepository repository;
    private final ObjectMapper objectMapper;
    private final long ttlMillis;

    public MariaDbCache(String name, CacheEntryRepository repository, long ttlMillis) {
        this.name = name;
        this.repository = repository;
        this.ttlMillis = ttlMillis;
        this.objectMapper = new ObjectMapper();
        // enable type metadata
        this.objectMapper.activateDefaultTyping(
            objectMapper.getPolymorphicTypeValidator(),
            ObjectMapper.DefaultTyping.NON_FINAL,
            JsonTypeInfo.As.PROPERTY
        );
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
        if (entryOpt.isEmpty()) {
            return null;
        }

        CacheEntry entry = entryOpt.get();
        if (isExpired(entry)) {
            repository.deleteById(entry.getCacheKey());
            return null;
        }

        try {
            Object value = deserialize(entry.getCacheValue());
            return new SimpleValueWrapper(value);
        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize cache value for key: " + key, e);
        }
    }

    @Override
    public <T> T get(Object key, Class<T> type) {
        // Optional: you can still support this, but @Cacheable uses get(Object) path.
        ValueWrapper vw = get(key);
        if (vw == null) {
            return null;
        }
        Object value = vw.get();
        return type.cast(value);
    }

    @Override
    public <T> T get(Object key, Callable<T> valueLoader) {
        ValueWrapper vw = get(key);
        if (vw != null) {
            return (T) vw.get();
        }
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
                Object existingValue = deserialize(existing.get().getCacheValue());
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

    // ---- helper methods ----

    private String makeKey(Object key) {
        return name + ":" + key.toString();
    }

    private boolean isExpired(CacheEntry entry) {
        Long expiresAt = entry.getExpiresAt();
        return expiresAt != null && expiresAt < Instant.now().toEpochMilli();
    }

    private byte[] serialize(Object value) throws Exception {
        if (value == null) {
            return new byte[0];
        }
        String json = objectMapper.writeValueAsString(value);
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private Object deserialize(byte[] data) throws Exception {
        if (data == null || data.length == 0) {
            return null;
        }
        String json = new String(data, StandardCharsets.UTF_8);
        // Because default typing is activated, the JSON contains type info → we can readValue into Object
        return objectMapper.readValue(json, Object.class);
    }
}
