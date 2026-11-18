package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.SandboxApiException;
import com.alibaba.dashscope.agentstudio.sandbox.internal.AgentHttp;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Duration;

public final class OperationHandle {
    private final AgentHttp http;
    private final String id;
    private final String path;

    OperationHandle(AgentHttp http, String id) {
        this.http = http;
        this.id = id;
        this.path = "/operations/" + PlatformHttp.id(id);
    }

    public String id() {
        return id;
    }

    public JsonNode get() {
        return http.get(path, http.requestTimeout);
    }

    public AgentOperationInfo getInfo() {
        return AgentOperationInfo.from(get());
    }

    public AgentOperationInfo awaitInfo(Duration timeout) {
        return AgentOperationInfo.from(await(timeout));
    }

    public JsonNode await(Duration timeout) {
        JsonNode data = http.await(path, id, timeout, true);
        String status = data.path("status").asText();
        if ("FAILED".equals(status) || "UNKNOWN".equals(status)) {
            JsonNode error = data.path("error");
            String errorCode = error.path("code").asText("OPERATION_" + status);
            String errorMessage =
                    error.path("message")
                            .asText("operation " + status.toLowerCase(java.util.Locale.ROOT));
            throw new SandboxApiException(
                    0, errorCode, "Operation " + id + ": " + errorMessage, null, null);
        }
        return data;
    }
}
