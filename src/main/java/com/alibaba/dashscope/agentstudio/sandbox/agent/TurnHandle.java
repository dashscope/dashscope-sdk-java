package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.AgentHttp;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.function.Consumer;

public final class TurnHandle {
    private final AgentHttp http;
    private final String id;
    private final String path;

    TurnHandle(AgentHttp http, String id) {
        this.http = http;
        this.id = id;
        this.path = "/turns/" + PlatformHttp.id(id);
    }

    public String id() {
        return id;
    }

    public TurnResult get() {
        return TurnResult.from(id, http.get(path, http.requestTimeout));
    }

    /**
     * Returns current turn state; use awaitResult to distinguish a request from confirmed
     * cancellation.
     */
    public TurnResult cancel() {
        return TurnResult.from(id, http.write("POST", path + "/cancel", null));
    }

    public TurnResult awaitResult(Duration timeout) {
        return TurnResult.from(id, http.await(path, id, timeout, false));
    }

    public EventSubscription subscribe(Consumer<JsonNode> handler) {
        return subscribe(0, handler);
    }

    public EventSubscription subscribe(long afterSequence, Consumer<JsonNode> handler) {
        if (afterSequence < 0) {
            throw new IllegalArgumentException("afterSequence must be nonnegative");
        }
        return EventSubscription.open(http, path, id, afterSequence, handler);
    }
}
