package com.aether.sky.core.sync;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import redis.clients.jedis.Jedis;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "AETHER_TEST_REDIS_PORT", matches = "[0-9]+")
class RedisClusterSyncBusIntegrationTest {
    @Test
    void routesPubSubAndReleasesOnlyTheOwnersLeaseAcrossReconnect() throws Exception {
        String host = System.getenv().getOrDefault("AETHER_TEST_REDIS_HOST", "127.0.0.1");
        int port = Integer.parseInt(System.getenv("AETHER_TEST_REDIS_PORT"));
        String channel = "aether-test-" + UUID.randomUUID();
        var kind = new NamespacedKey("aether", "integration");
        var received = new LinkedBlockingQueue<String>();
        try (var io = Executors.newVirtualThreadPerTaskExecutor();
             var admin = new Jedis(host, port);
             var first = new RedisClusterSyncBus(host, port, "", channel, "first", io);
             var second = new RedisClusterSyncBus(host, port, "", channel, "second", io);
             var subscription = second.subscribeCustom(kind, message -> received.add(message.payload()))) {
            second.startSubscriber();
            awaitSubscriber(admin, channel);
            first.publishCustom(kind, null, null, "before").get(5, TimeUnit.SECONDS);
            assertEquals("before", received.poll(5, TimeUnit.SECONDS));

            var lease = Duration.ofSeconds(30);
            assertTrue(first.tryAcquireLock("island", lease).get(5, TimeUnit.SECONDS));
            assertFalse(second.tryAcquireLock("island", lease).get(5, TimeUnit.SECONDS));
            second.releaseLock("island").get(5, TimeUnit.SECONDS);
            assertFalse(second.tryAcquireLock("island", lease).get(5, TimeUnit.SECONDS));
            first.releaseLock("island").get(5, TimeUnit.SECONDS);
            assertTrue(second.tryAcquireLock("island", lease).get(5, TimeUnit.SECONDS));
            second.releaseLock("island").get(5, TimeUnit.SECONDS);

            String address = admin.clientList().lines()
                    .filter(line -> line.contains(" sub=1 "))
                    .flatMap(line -> java.util.Arrays.stream(line.split(" ")))
                    .filter(field -> field.startsWith("addr="))
                    .map(field -> field.substring(5))
                    .findFirst().orElseThrow();
            admin.clientKill(address);
            awaitSubscriber(admin, channel);
            first.publishCustom(kind, null, null, "after").get(5, TimeUnit.SECONDS);
            assertEquals("after", received.poll(5, TimeUnit.SECONDS));
        }
    }

    private static void awaitSubscriber(Jedis admin, String channel) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (admin.pubsubNumSub(channel).getOrDefault(channel, 0L) == 0L && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
        assertEquals(1L, admin.pubsubNumSub(channel).get(channel));
    }
}
