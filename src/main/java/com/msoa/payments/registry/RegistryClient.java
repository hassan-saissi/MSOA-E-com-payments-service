package com.msoa.payments.registry;

import jakarta.json.Json;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * Registry client of the Payments service.
 *
 * Sends POST {gatewayUrl}/registry/register with {"name": "...", "address": "..."}
 * to the API gateway. While the gateway does not confirm the registration (no answer,
 * connection refused, timeout or a non-2xx status), the request is sent again after a
 * random delay between retryMinMs and retryMaxMs (3-5 seconds by default).
 *
 * Registration runs on its own daemon thread, so it never blocks the deployment of the
 * service: Payments starts and serves requests even if the gateway is not up yet.
 */
public class RegistryClient {

    public record Settings(String gatewayUrl,
                           String serviceName,
                           String serviceAddress,
                           long retryMinMs,
                           long retryMaxMs,
                           long requestTimeoutMs) {
    }

    private static final Logger LOG = Logger.getLogger(RegistryClient.class.getName());

    private final Settings settings;
    private final HttpClient http;
    private final AtomicInteger attempts = new AtomicInteger();
    private final AtomicBoolean registered = new AtomicBoolean(false);
    private volatile ScheduledExecutorService scheduler;

    public RegistryClient(Settings settings) {
        this.settings = settings;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(settings.requestTimeoutMs()))
                .build();
    }

    /** Starts the registration loop in the background (first attempt immediately). */
    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "registry-client");
            t.setDaemon(true);
            return t;
        });
        scheduler.execute(this::attempt);
    }

    /** Stops any pending retry (called when the application is undeployed). */
    public synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    public boolean isRegistered() {
        return registered.get();
    }

    public int getAttempts() {
        return attempts.get();
    }

    private void attempt() {
        int n = attempts.incrementAndGet();
        String reason;
        try {
            int status = sendRegistration();
            if (status >= 200 && status < 300) {
                registered.set(true);
                LOG.info("[Payments][Registry] Registered '" + settings.serviceName() + "' -> "
                        + settings.serviceAddress() + " on the gateway (attempt " + n + ")");
                return;
            }
            reason = "gateway answered HTTP " + status;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (Exception e) {
            reason = e.toString();
        }

        long delay = nextDelayMs();
        LOG.warning("[Payments][Registry] Registration attempt " + n + " failed (" + reason
                + "). Retrying in " + delay + " ms...");
        scheduleNext(delay);
    }

    private int sendRegistration() throws Exception {
        String body = Json.createObjectBuilder()
                .add("name", settings.serviceName())
                .add("address", settings.serviceAddress())
                .build()
                .toString();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(stripTrailingSlash(settings.gatewayUrl()) + "/registry/register"))
                .timeout(Duration.ofMillis(settings.requestTimeoutMs()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        return http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private void scheduleNext(long delayMs) {
        ScheduledExecutorService s = scheduler;
        if (s == null || s.isShutdown()) {
            return;
        }
        try {
            s.schedule(this::attempt, delayMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // application is shutting down
        }
    }

    private long nextDelayMs() {
        long min = Math.max(0, settings.retryMinMs());
        long max = Math.max(min, settings.retryMaxMs());
        return ThreadLocalRandom.current().nextLong(min, max + 1);
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}