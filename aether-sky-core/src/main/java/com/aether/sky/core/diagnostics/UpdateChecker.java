package com.aether.sky.core.diagnostics;

import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight asynchronous GitHub Releases update checker for AetherSky.
 */
public final class UpdateChecker {

    private static final String RELEASES_API = "https://api.github.com/repos/Noogear/AetherSky/releases/latest";
    private static final Pattern TAG_PATTERN = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"");

    private final String currentVersion;
    private final Executor ioExecutor;
    private volatile @Nullable String latestVersion;

    public UpdateChecker(String currentVersion, Executor ioExecutor) {
        this.currentVersion = currentVersion != null ? currentVersion : "unknown";
        this.ioExecutor = ioExecutor;
    }

    public String currentVersion() {
        return currentVersion;
    }

    public @Nullable String latestVersion() {
        return latestVersion;
    }

    public CompletableFuture<@Nullable String> checkAsync() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(4))
                        .build();
                HttpRequest req = HttpRequest.newBuilder(URI.create(RELEASES_API))
                        .timeout(Duration.ofSeconds(5))
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "AetherSky/" + currentVersion)
                        .GET()
                        .build();
                HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200) {
                    Matcher m = TAG_PATTERN.matcher(resp.body());
                    if (m.find()) {
                        this.latestVersion = m.group(1);
                        return this.latestVersion;
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }, ioExecutor);
    }
}
