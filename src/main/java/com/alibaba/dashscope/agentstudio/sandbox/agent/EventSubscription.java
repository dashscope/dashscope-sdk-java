package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.AgentHttp;
import com.alibaba.dashscope.agentstudio.sandbox.internal.HttpTransport;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.alibaba.dashscope.agentstudio.sandbox.internal.SdkThreads;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * One platform event subscription. Closing it disconnects the stream without cancelling the Turn.
 */
public final class EventSubscription implements AutoCloseable {
    private final InputStream input;
    private final String turnId;
    private final Consumer<JsonNode> handler;
    private final CompletableFuture<Void> completion = new CompletableFuture<>();
    private volatile long lastSequence;
    private volatile boolean closed;

    private EventSubscription(
            InputStream input, String turnId, long cursor, Consumer<JsonNode> handler) {
        this.input = input;
        this.turnId = turnId;
        this.handler = handler;
        lastSequence = cursor;
    }

    static EventSubscription open(
            AgentHttp http, String path, String turnId, long cursor, Consumer<JsonNode> handler) {
        Objects.requireNonNull(handler, "handler");
        HttpTransport.Request request =
                http.request(path + "/events?after_seq=" + cursor, http.requestTimeout)
                        .header("Accept", "text/event-stream");
        long deadline = System.nanoTime() + http.requestTimeout.toNanos();
        HttpTransport.Response<InputStream> response = http.sendStream(request);
        InputStream input = response.body();
        if (response.statusCode() != 200) {
            JsonNode error = null;
            FutureTask<JsonNode> read =
                    new FutureTask<>(() -> PlatformHttp.JSON.readTree(HttpTransport.readBytes(input, 64 * 1024)));
            SdkThreads.startDaemon("sandbox-sse-error", read);
            try (InputStream ignoredInput = input) {
                error = read.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            } catch (IOException | ExecutionException | TimeoutException ignored) {
                /* HTTP status still identifies the failure. */
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                read.cancel(true);
            }
            throw PlatformHttp.error(response.statusCode(), error, response);
        }
        String contentType = response.header("Content-Type");
        String mediaType = contentType == null ? "" : contentType.split(";", 2)[0].trim();
        if (!"text/event-stream".equalsIgnoreCase(mediaType)) {
            try (InputStream ignoredInput = input) {
                throw PlatformHttp.invalid("Expected text/event-stream");
            } catch (IOException e) {
                throw PlatformHttp.invalid("Unable to close invalid event response");
            }
        }
        EventSubscription subscription = new EventSubscription(input, turnId, cursor, handler);
        SdkThreads.startDaemon("sandbox-sse-reader", subscription::readEvents);
        return subscription;
    }

    private void readEvents() {
        try (BufferedReader reader =
                new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            StringBuilder data = new StringBuilder();
            String line;
            while (!closed && (line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    if (data.length() > 0) {
                        if (deliver(data.toString())) {
                            completion.complete(null);
                            return;
                        }
                        data.setLength(0);
                    }
                } else if (line.equals("data") || line.startsWith("data:")) {
                    if (data.length() > 0) {
                        data.append('\n');
                    }
                    int start = line.startsWith("data: ") ? 6 : Math.min(5, line.length());
                    data.append(line, start, line.length());
                }
            }
            if (!closed && data.length() > 0) {
                throw new IOException("Incomplete event for turn " + turnId);
            }
            // The final result is queried separately; an empty replay can end at its terminal
            // cursor.
            completion.complete(null);
        } catch (Exception e) {
            if (closed) {
                completion.complete(null);
            } else {
                completion.completeExceptionally(e);
            }
        }
    }

    private boolean deliver(String data) throws IOException {
        JsonNode event = PlatformHttp.JSON.readTree(data);
        if (event == null
                || !turnId.equals(event.path("turn_id").asText())
                || !event.path("sequence").isIntegralNumber()
                || !event.path("sequence").canConvertToLong()) {
            throw PlatformHttp.invalid("Invalid event for turn " + turnId);
        }
        long sequence = event.get("sequence").longValue();
        if (sequence <= lastSequence) {
            return false;
        }
        if (sequence != lastSequence + 1) {
            throw PlatformHttp.invalid("Gap in event sequence for turn " + turnId);
        }
        String type = PlatformHttp.string(event, "type");
        handler.accept(event);
        lastSequence = sequence;
        return type.equals("turn.completed")
                || type.equals("turn.cancelled")
                || type.equals("turn.failed");
    }

    public long lastSequence() {
        return lastSequence;
    }

    public CompletionStage<Void> completion() {
        return completion.thenApply(value -> value);
    }

    @Override
    public void close() {
        closed = true;
        try {
            input.close();
        } catch (IOException e) {
            completion.completeExceptionally(e);
        }
    }
}
