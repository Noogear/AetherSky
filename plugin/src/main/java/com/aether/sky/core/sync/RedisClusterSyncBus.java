package com.aether.sky.core.sync;

import com.aether.sky.api.sync.ClusterSyncBus;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Zero-dependency pure-Java RESP2 Redis {@link ClusterSyncBus} providing sub-millisecond
 * Pub/Sub invalidation, team chat/invite/presence fan-out, and atomic {@code SET NX PX}
 * distributed lease locks.
 */
public final class RedisClusterSyncBus implements ClusterSyncBus, AutoCloseable {

    private static final String RELEASE_LOCK_LUA =
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";

    private final String host;
    private final int port;
    private final String username;
    private final String password;
    private final int database;
    private final boolean useTls;
    private final int timeoutMs;
    private final String channel;
    private final String nodeId;
    private final Executor ioExecutor;
    private final CopyOnWriteArrayList<Consumer<SyncMessage>> listeners = new CopyOnWriteArrayList<>();
    private final java.util.concurrent.ConcurrentHashMap<NamespacedKey, CopyOnWriteArrayList<Consumer<CustomSyncMessage>>> customListeners =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final CountDownLatch closeLatch = new CountDownLatch(1);
    private volatile @Nullable Thread subscriberThread;
    private volatile @Nullable Socket subSocket;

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
        this.host = host != null && !host.isBlank() ? host : "127.0.0.1";
        this.port = port > 0 ? port : 6379;
        this.username = username != null ? username.trim() : "";
        this.password = password != null ? password : "";
        this.database = Math.max(0, Math.min(15, database));
        this.useTls = useTls;
        this.timeoutMs = Math.max(500, timeoutMs);
        this.channel = channel != null && !channel.isBlank() ? channel : "aethersky:sync";
        this.nodeId = nodeId != null && !nodeId.isBlank() ? nodeId : "node-1";
        this.ioExecutor = ioExecutor;
    }

    public void startSubscriber() {
        if (subscriberThread != null || closed.get()) {
            return;
        }
        Thread t = new Thread(this::subscriberLoop, "AetherSky-RedisSub");
        t.setDaemon(true);
        this.subscriberThread = t;
        t.start();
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
        String encoded = encodeMessage(message);
        return CompletableFuture.runAsync(() -> {
            try {
                executeCommand("PUBLISH", channel, encoded);
            } catch (IOException ex) {
                throw new RuntimeException("Redis PUBLISH failed: " + ex.getMessage(), ex);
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
        String encoded = encodeCustomMessage(new CustomSyncMessage(channelKey, islandId, targetPlayerId, nodeId, payload));
        return CompletableFuture.runAsync(() -> {
            try {
                executeCommand("PUBLISH", channel, encoded);
            } catch (IOException ex) {
                throw new RuntimeException("Redis PUBLISH failed: " + ex.getMessage(), ex);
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
                Object resp = executeCommand("SET", redisKey, nodeId, "NX", "PX", String.valueOf(leaseMs));
                return "OK".equals(resp);
            } catch (IOException ex) {
                return false;
            }
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<Void> releaseLock(String lockKey) {
        String redisKey = channel + ":lock:" + lockKey;
        return CompletableFuture.runAsync(() -> {
            try {
                executeCommand("EVAL", RELEASE_LOCK_LUA, "1", redisKey, nodeId);
            } catch (IOException ignored) {
            }
        }, ioExecutor);
    }

    @Override
    public void close() {
        closed.set(true);
        Socket s = subSocket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
        Thread t = subscriberThread;
        if (t != null) {
            t.interrupt();
        }
    }

    private Socket openSocket(boolean setReadTimeout) throws IOException {
        Socket socket = useTls ? SSLSocketFactory.getDefault().createSocket() : new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            if (setReadTimeout) {
                socket.setSoTimeout(timeoutMs);
            }
            if (socket instanceof SSLSocket ssl) {
                ssl.startHandshake();
            }
            return socket;
        } catch (IOException ex) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            throw ex;
        }
    }

    private void authenticateAndSelect(OutputStream out, BufferedInputStream in) throws IOException {
        if (!password.isEmpty()) {
            if (!username.isEmpty()) {
                writeRespArray(out, "AUTH", username, password);
            } else {
                writeRespArray(out, "AUTH", password);
            }
            readResp(in);
        }
        if (database > 0) {
            writeRespArray(out, "SELECT", String.valueOf(database));
            readResp(in);
        }
    }

    private void subscriberLoop() {
        while (!closed.get()) {
            try (Socket socket = openSocket(false)) {
                this.subSocket = socket;
                OutputStream out = socket.getOutputStream();
                BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
                authenticateAndSelect(out, in);
                writeRespArray(out, "SUBSCRIBE", channel);
                while (!closed.get()) {
                    Object frame = readResp(in);
                    if (frame instanceof List<?> arr && arr.size() == 3 && "message".equals(arr.get(0))) {
                        String raw = String.valueOf(arr.get(2));
                        if (raw.startsWith(SqlClusterSyncBus.CUSTOM_PREFIX)) {
                            CustomSyncMessage customMsg = decodeCustomMessage(raw);
                            if (customMsg != null && !nodeId.equals(customMsg.sourceNode())) {
                                CopyOnWriteArrayList<Consumer<CustomSyncMessage>> subs = customListeners.get(customMsg.channel());
                                if (subs != null) {
                                    for (Consumer<CustomSyncMessage> sub : subs) {
                                        try {
                                            sub.accept(customMsg);
                                        } catch (Throwable ignored) {
                                        }
                                    }
                                }
                            }
                            continue;
                        }
                        SyncMessage msg = decodeMessage(raw);
                        if (msg != null && !nodeId.equals(msg.sourceNode())) {
                            for (Consumer<SyncMessage> listener : listeners) {
                                try {
                                    listener.accept(msg);
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                if (closed.get()) {
                    return;
                }
                try {
                    if (closeLatch.await(2000L, TimeUnit.MILLISECONDS)) {
                        return;
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            } finally {
                this.subSocket = null;
            }
        }
    }

    private @Nullable Object executeCommand(String... args) throws IOException {
        try (Socket socket = openSocket(true)) {
            OutputStream out = socket.getOutputStream();
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            authenticateAndSelect(out, in);
            writeRespArray(out, args);
            return readResp(in);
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

    private static void writeRespArray(OutputStream out, String... args) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        buf.write(("*" + args.length + "\r\n").getBytes(StandardCharsets.UTF_8));
        for (String arg : args) {
            byte[] b = arg.getBytes(StandardCharsets.UTF_8);
            buf.write(("$" + b.length + "\r\n").getBytes(StandardCharsets.UTF_8));
            buf.write(b);
            buf.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        out.write(buf.toByteArray());
        out.flush();
    }

    private static @Nullable Object readResp(InputStream in) throws IOException {
        int prefix = in.read();
        if (prefix == -1) {
            throw new IOException("EOF from Redis");
        }
        return switch (prefix) {
            case '+' -> readLine(in);
            case '-' -> throw new IOException("Redis error: " + readLine(in));
            case ':' -> Long.parseLong(readLine(in));
            case '$' -> {
                int len = Integer.parseInt(readLine(in));
                if (len < 0) {
                    yield null;
                }
                byte[] data = in.readNBytes(len);
                in.read();
                in.read();
                yield new String(data, StandardCharsets.UTF_8);
            }
            case '*' -> {
                int count = Integer.parseInt(readLine(in));
                if (count < 0) {
                    yield null;
                }
                List<Object> list = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    list.add(readResp(in));
                }
                yield list;
            }
            default -> throw new IOException("Unexpected RESP prefix: " + (char) prefix);
        };
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int prev = -1;
        int cur;
        while ((cur = in.read()) != -1) {
            if (prev == '\r' && cur == '\n') {
                byte[] all = baos.toByteArray();
                return new String(all, 0, Math.max(0, all.length - 1), StandardCharsets.UTF_8);
            }
            baos.write(cur);
            prev = cur;
        }
        throw new IOException("Unexpected EOF reading RESP line");
    }
}
