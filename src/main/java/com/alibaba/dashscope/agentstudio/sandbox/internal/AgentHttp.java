package com.alibaba.dashscope.agentstudio.sandbox.internal;

import com.alibaba.dashscope.agentstudio.sandbox.SandboxApiException;
import com.alibaba.dashscope.agentstudio.sandbox.SandboxWaitTimeoutException;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Agent response envelope and polling over the shared platform transport. */
public final class AgentHttp implements AutoCloseable {
    private final PlatformHttp platform;
    public final Duration requestTimeout;
    public final Duration pollInterval;

    public AgentHttp(PlatformHttp platform) {
        this.platform = platform;
        requestTimeout = platform.requestTimeout;
        pollInterval = platform.pollInterval;
    }

    public AgentHttp(
            String baseUrl,
            Supplier<String> credential,
            Duration requestTimeout,
            Duration pollInterval) {
        this(new PlatformHttp(baseUrl, credential, requestTimeout, pollInterval));
    }

    public HttpTransport.Request request(String path, Duration timeout) {
        return platform.request(PlatformHttp.AGENT_PREFIX, path, timeout);
    }

    public JsonNode get(String path, Duration timeout) {
        return unwrap(platform.get(PlatformHttp.AGENT_PREFIX, path, timeout));
    }

    public JsonNode getPage(String path, int limit, String cursor) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        String query = "?limit=" + limit;
        if (cursor != null) {
            PlatformHttp.required(cursor, "cursor");
            query += "&cursor=" + PlatformHttp.formEncode(cursor)
                    .replace("+", "%20");
        }
        return get(path + query, requestTimeout);
    }

    public JsonNode write(String method, String path, JsonNode body) {
        return write(method, path, body, requestTimeout);
    }

    public JsonNode write(String method, String path, JsonNode body, Duration timeout) {
        return unwrap(platform.write(method, PlatformHttp.AGENT_PREFIX, path, body, timeout));
    }

    public JsonNode upload(String path, HttpTransport.Body content) {
        return unwrap(
                platform.exchange(
                        request(path, requestTimeout)
                                .header("Content-Type", "application/octet-stream")
                                .method("POST", content)));
    }

    public HttpTransport.Response<InputStream> sendStream(HttpTransport.Request request) {
        return platform.sendStream(request);
    }

    @Override
    public void close() {
        platform.close();
    }

    private static JsonNode unwrap(JsonNode document) {
        if (!document.path("data").isObject()) {
            throw PlatformHttp.invalid("Missing response data");
        }
        return document.get("data");
    }

    /**
     * Recompute timeout for every request so a slow poll cannot exceed the caller's wait budget.
     */
    public JsonNode await(String path, String resourceId, Duration timeout, boolean operation) {
        long deadline = System.nanoTime() + PlatformHttp.positive(timeout, "timeout").toNanos();
        String status = "UNKNOWN";
        while (true) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new SandboxWaitTimeoutException(resourceId, status);
            }
            JsonNode data;
            try {
                data = get(path, Duration.ofNanos(remaining));
            } catch (SandboxApiException ex) {
                if ("REQUEST_TIMEOUT".equals(ex.code()) && remaining <= requestTimeout.toNanos()) {
                    throw new SandboxWaitTimeoutException(resourceId, status);
                }
                throw ex;
            }
            status = PlatformHttp.string(data, "status");
            if ("SUCCEEDED".equals(status)
                    || "FAILED".equals(status)
                    || "UNKNOWN".equals(status)
                    || (!operation && "CANCELLED".equals(status))) {
                return data;
            }
            long sleep = Math.min(pollInterval.toNanos(), deadline - System.nanoTime());
            if (sleep > 0) {
                try {
                    TimeUnit.NANOSECONDS.sleep(sleep);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SandboxApiException(
                            0, "INTERRUPTED", "Wait interrupted for " + resourceId, null, e);
                }
            }
        }
    }
}
