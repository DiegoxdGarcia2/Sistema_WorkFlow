package com.bpm.inteligente.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;

/**
 * Bloqueo distribuido para schedulers multi-instancia (Cloud Run).
 * Usa Redis SETNX si está disponible y cae limpiamente a MongoDB findAndModify.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DistributedLockService {

    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final RedisTemplate<String, Object> redisTemplate;
    private final MongoTemplate mongoTemplate;

    public void executeWithLock(String lockKey, Duration ttl, Runnable task) {
        String owner = UUID.randomUUID().toString();
        boolean acquired = tryAcquire(lockKey, owner, ttl);
        if (!acquired) {
            log.debug("Lock '{}' ocupado por otra réplica; omitiendo ejecución.", lockKey);
            return;
        }
        try {
            task.run();
        } finally {
            release(lockKey, owner);
        }
    }

    public boolean tryAcquire(String lockKey, String owner, Duration ttl) {
        try {
            if (redisTemplate != null) {
                Boolean ok = redisTemplate.opsForValue().setIfAbsent(lockKey, owner, ttl);
                if (ok != null) {
                    return ok;
                }
            }
        } catch (Exception e) {
            log.debug("Redis lock fallback a MongoDB para '{}': {}", lockKey, e.getMessage());
        }

        if (mongoTemplate == null) {
            return true;
        }

        try {
            Instant now = Instant.now();
            Instant expiresAt = now.plus(ttl);
            Query q = Query.query(new Criteria().andOperator(
                    Criteria.where("_id").is(lockKey),
                    new Criteria().orOperator(
                            Criteria.where("expiresAt").lte(now),
                            Criteria.where("expiresAt").is(null)
                    )
            ));
            Update u = new Update()
                    .set("_id", lockKey)
                    .set("owner", owner)
                    .set("expiresAt", expiresAt);
            Map<?, ?> res = mongoTemplate.findAndModify(
                    q, u, FindAndModifyOptions.options().upsert(true).returnNew(true), Map.class, "distributed_locks");
            return res != null && owner.equals(res.get("owner"));
        } catch (Exception e) {
            return false;
        }
    }

    public void release(String lockKey, String owner) {
        try {
            if (redisTemplate != null) {
                redisTemplate.execute(RELEASE_LOCK_SCRIPT, Collections.singletonList(lockKey), owner);
            }
        } catch (Exception ignored) {}

        if (mongoTemplate != null) {
            try {
                mongoTemplate.remove(
                        Query.query(Criteria.where("_id").is(lockKey).and("owner").is(owner)),
                        "distributed_locks");
            } catch (Exception ignored) {}
        }
    }
}
