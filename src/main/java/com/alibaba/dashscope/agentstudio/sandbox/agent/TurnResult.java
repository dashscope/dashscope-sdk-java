package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/** Status and complete server result, including optional error, output and usage fields. */
public final class TurnResult {
    private final String turnId;
    private final String status;
    private final JsonNode data;

    @JsonCreator
    public TurnResult(
            @JsonProperty("turnId") String turnId,
            @JsonProperty("status") String status,
            @JsonProperty("data") JsonNode data) {
        this.turnId = turnId;
        this.status = status;
        this.data = data;
    }

    @JsonProperty("turnId")
    public String turnId() {
        return turnId;
    }

    @JsonProperty("status")
    public String status() {
        return status;
    }

    @JsonProperty("data")
    public JsonNode data() {
        return data;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof TurnResult)) {
            return false;
        }
        TurnResult that = (TurnResult) other;
        return Objects.equals(turnId, that.turnId)
                && Objects.equals(status, that.status)
                && Objects.equals(data, that.data);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(turnId);
        hash = 31 * hash + Objects.hashCode(status);
        hash = 31 * hash + Objects.hashCode(data);
        return hash;
    }

    @Override
    public String toString() {
        return "TurnResult[turnId=" + turnId
                + ", status=" + status
                + ", data=" + data
                + ']';
    }

    static TurnResult from(String turnId, JsonNode data) {
        return new TurnResult(turnId, PlatformHttp.string(data, "status"), data);
    }

    public String stopReason() {
        return data.path("stop_reason").asText(null);
    }

    public String outputStatus() {
        return data.path("output_status").asText(null);
    }

    public AgentError error() {
        return AgentError.from(data.path("error"));
    }

    public String text() {
        StringBuilder text = new StringBuilder();
        for (JsonNode part : data.path("output")) {
            if ("text".equals(part.path("type").asText())) {
                text.append(part.path("text").asText(""));
            }
        }
        return text.toString();
    }
}
