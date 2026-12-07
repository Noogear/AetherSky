package com.aether.sky.core.sync;

import com.aether.sky.api.sync.ClusterSyncBus;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.JedisPubSub;
import redis.clients.jedis.exceptions.JedisException;
import redis.clients.jedis.params.SetParams;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Redis Pub/Sub and atomic leases for cluster synchronization. */
public final class RedisClusterSyncBus implements ClusterSyncBus, AutoCloseable {

    private static final String RELEASE_LOCK_LUA =
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";

    private final HostAndPort endpoint;
    private final DefaultJedisClientConfig config;
    private final JedisPooled commands;
    private final String channel;
    private final String nodeId;
    private final Executor ioExecutor;
    private final CopyOnWriteArrayList<Consumer<SyncMessage>> listeners = new CopyOnWriteArrayList<>();
    private final java.util.concurrent.ConcurrentHashMap<NamespacedKey, CopyOnWriteArrayList<Consumer<CustomSyncMessage>>> customListeners =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final CountDownLatch closeLatch = new CountDownLatch(1);
    private volatile @Nullable Thread subscriberThread;
    private volatile @Nullable Jedis activeSubConnection;
    private static final System.Logger LOGGER = System.getLogger(RedisClusterSyncBus.class.getName());

    public RedisClusterSyncBus(
            String host,
            int port,
            String password,
            String channel,
            String nodeId,
            Executor ioExecutor
    ) {
        this(host, port, "", password, 0, false, 3000, channel, nodeId, ioExecutor);
    }

    public RedisClusterSyncBus(
            String host,
            int port,
            String username,
            String password,
            int database,
            boolean useTls,
            int timeoutMs,
            String channel,
            String nodeId,
            Executor ioExecutor
    ) {
        this.endpoint = new HostAndPort(host != null && !host.isBlank() ? host : "127.0.0.1",
                port > 0 ? port : 6379);
        var builder = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(Math.max(500, timeoutMs))
                .socketTimeoutMillis(Math.max(500, timeoutMs))
                .database(database)
                .ssl(useTls);
        if (username != null && !username.isBlank()) {
            builder.user(username.trim());
        }
        if (password != null && !password.isEmpty()) {
            builder.password(password);
        }
        this.config = builder.build();
        this.commands = new JedisPooled(endpoint, config);
        this.channel = channel != null && !channel.isBlank() ? channel : "aethersky:sync";
        this.nodeId = nodeId != null && !nodeId.isBlank() ? nodeId : "node-1";
        this.ioExecutor = ioExecutor;
    }

    public synchronized void startSubscriber() {
        if (subscriberThread != null || closed.get()) {
            return;
        }
        subscriberThread = Thread.ofVirtual().name("AetherSky-Redis-Sub").start(this::subscriberLoop);
    }

    @Override
    public String nodeId() {
        return nodeId;
    }

    @Override
    public boolean isDistributed() {
        return true;
    }

    @Override
    public CompletableFuture<Void> publish(SyncMessage message) {
        if (closed.get()) {
            return CompletableFuture.completedFuture(null);
        }
        String encoded = encodeMessage(message);
        return CompletableFuture.runAsync(() -> {
            if (closed.get()) {
                return;
            }
            try {
                commands.publish(channel, encoded);
            } catch (JedisException ex) {
                LOGGER.log(System.Logger.Level.WARNING, "Redis sync publish failed", ex);
            }
        }, ioExecutor);
    }

    @Override
    public AutoCloseable subscribe(Consumer<SyncMessage> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    @Override
    public CompletableFuture<Void> publishCustom(
            NamespacedKey channelKey,
            @Nullable UUID islandId,
            @Nullable UUID targetPlayerId,
            @Nullable String payload
    ) {
        if (closed.get()) {
            return CompletableFuture.completedFuture(null);
        }
        String encoded = encodeCustomMessage(new CustomSyncMessage(channelKey, islandId, targetPlayerId, nodeId, payload));
        return CompletableFuture.runAsync(() -> {
            if (closed.get()) {
                return;
            }
            try {
                commands.publish(channel, encoded);
            } catch (JedisException ex) {
                LOGGER.log(System.Logger.Level.WARNING, "Redis custom sync publish failed", ex);
            }
        }, ioExecutor);
    }

    @Override
    public AutoCloseable subscribeCustom(NamespacedKey channelKey, Consumer<CustomSyncMessage> listener) {
        customListeners.computeIfAbsent(channelKey, k -> new CopyOnWriteArrayList<>()).add(listener);
        return () -> {
            CopyOnWriteArrayList<Consumer<CustomSyncMessage>> list = customListeners.get(channelKey);
            if (list != null) {
                list.remove(listener);
            }
        };
    }

    @Override
    public CompletableFuture<Boolean> tryAcquireLock(String lockKey, Duration lease) {
        long leaseMs = Math.max(1000L, lease != null ? lease.toMillis() : 10_000L);
        String redisKey = channel + ":lock:" + lockKey;
        return CompletableFuture.supplyAsync(() -> {
            try {
                String resp = commands.set(redisKey, nodeId, SetParams.setParams().nx().px(leaseMs));
                return "OK".equals(resp);
            } catch (JedisException _) {
                return false;
            }
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<Void> releaseLock(String lockKey) {
        String redisKey = channel + ":lock:" + lockKey;
        return CompletableFuture.runAsync(() -> {
            try {
                commands.eval(RELEASE_LOCK_LUA, List.of(redisKey), List.of(nodeId));
            } catch (JedisException _) {
            }
        }, ioExecutor);
    }

    @Override
    public synchronized void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        closeLatch.countDown();
        Jedis conn = activeSubConnection;
        Thread subThread = subscriberThread;
        try {
            if (conn != null) {
                try {
                    conn.close();
                } catch (RuntimeException _) {
                }
            }
            if (subThread != null) {
                subThread.interrupt();
                if (Thread.currentThread() != subThread) {
                    try {
                        subThread.join(2000L);
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        } finally {
            commands.close();
        }
    }

    private void subscriberLoop() {
        var delayMs = new AtomicLong(250L);
        while (!closed.get()) {
            var subscriber = new JedisPubSub() {
                @Override
                public void onSubscribe(String channel, int count) {
                    delayMs.set(250L);
                    if (closed.get()) {
                        unsubscribe();
                    }
                }

                @Override
                public void onMessage(String channel, String message) {
                    receive(message);
                }
            };
            try (Jedis connection = new Jedis(endpoint, config)) {
                activeSubConnection = connection;
                if (closed.get()) {
                    return;
                }
                connection.subscribe(subscriber, channel);
            } catch (JedisException ex) {
                if (!closed.get()) {
                    LOGGER.log(System.Logger.Level.WARNING, "Redis subscription disconnected", ex);
                }
            } finally {
                activeSubConnection = null;
            }
            if (closed.get()) {
                return;
            }
            try {
                if (closeLatch.await(delayMs.get(), TimeUnit.MILLISECONDS)) {
                    return;
                }
                delayMs.updateAndGet(d -> Math.min(5000L, d * 2L));
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void receive(String raw) {
        if (raw.startsWith(SqlClusterSyncBus.CUSTOM_PREFIX)) {
            CustomSyncMessage message = decodeCustomMessage(raw);
            if (message != null && !nodeId.equals(message.sourceNode())) {
                var targets = customListeners.get(message.channel());
                if (targets != null) {
                    dispatch(targets, message);
                }
            }
        } else {
            SyncMessage message = decodeMessage(raw);
            if (message != null && !nodeId.equals(message.sourceNode())) {
                dispatch(listeners, message);
            }
        }
    }

    private static <T> void dispatch(List<Consumer<T>> listeners, T message) {
        for (var listener : listeners) {
            try {
                listener.accept(message);
            } catch (RuntimeException ex) {
                LOGGER.log(System.Logger.Level.WARNING, "Redis sync listener failed", ex);
            }
        }
    }

    static String encodeMessage(SyncMessage msg) {
        String payloadB64 = msg.payload() != null
                ? Base64.getEncoder().encodeToString(msg.payload().getBytes(StandardCharsets.UTF_8))
                : "";
        return msg.action().name() + "|"
                + (msg.islandId() != null ? msg.islandId() : "") + "|"
                + (msg.templateId() != null ? msg.templateId() : "") + "|"
                + (msg.targetPlayerId() != null ? msg.targetPlayerId() : "") + "|"
                + msg.sourceNode().replace("|", "_") + "|"
                + payloadB64;
    }

    static @Nullable SyncMessage decodeMessage(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String[] parts = raw.split("\\|", -1);
        if (parts.length < 6) {
            return null;
        }
        try {
            SyncAction action = SyncAction.valueOf(parts[0]);
            UUID islandId = parts[1].isEmpty() ? null : UUID.fromString(parts[1]);
            UUID templateId = parts[2].isEmpty() ? null : UUID.fromString(parts[2]);
            UUID targetId = parts[3].isEmpty() ? null : UUID.fromString(parts[3]);
            String source = parts[4];
            String payload = parts[5].isEmpty() ? null
                    : new String(Base64.getDecoder().decode(parts[5]), StandardCharsets.UTF_8);
            return new SyncMessage(action, islandId, templateId, targetId, source, payload);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static String encodeCustomMessage(CustomSyncMessage msg) {
        String payloadB64 = msg.payload() != null
                ? Base64.getEncoder().encodeToString(msg.payload().getBytes(StandardCharsets.UTF_8))
                : "";
        return SqlClusterSyncBus.CUSTOM_PREFIX + msg.channel().asString() + "|"
                + (msg.islandId() != null ? msg.islandId() : "") + "|"
                + (msg.targetPlayerId() != null ? msg.targetPlayerId() : "") + "|"
                + msg.sourceNode().replace("|", "_") + "|"
                + payloadB64;
    }

    static @Nullable CustomSyncMessage decodeCustomMessage(String raw) {
        if (raw == null || !raw.startsWith(SqlClusterSyncBus.CUSTOM_PREFIX)) {
            return null;
        }
        String[] parts = raw.split("\\|", -1);
        if (parts.length < 5) {
            return null;
        }
        try {
            NamespacedKey ch = NamespacedKey.fromString(parts[0].substring(SqlClusterSyncBus.CUSTOM_PREFIX.length()));
            if (ch == null) {
                return null;
            }
            UUID islandId = parts[1].isEmpty() ? null : UUID.fromString(parts[1]);
            UUID targetId = parts[2].isEmpty() ? null : UUID.fromString(parts[2]);
            String source = parts[3];
            String payload = parts[4].isEmpty() ? null
                    : new String(Base64.getDecoder().decode(parts[4]), StandardCharsets.UTF_8);
            return new CustomSyncMessage(ch, islandId, targetId, source, payload);
        } catch (Throwable ignored) {
            return null;
        }
    }

}
