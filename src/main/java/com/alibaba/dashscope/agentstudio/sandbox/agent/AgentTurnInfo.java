package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/** Turn metadata. Use AgentsClient.turn(turnId).get() for output when it is available. */
public final class AgentTurnInfo {
    private final String turnId;
    private final String sessionId;
    private final String instanceId;
    private final String status;
    private final String createdAt;
    private final AgentError error;

    @JsonCreator
    public AgentTurnInfo(
            @JsonProperty("turnId") String turnId,
            @JsonProperty("sessionId") String sessionId,
            @JsonProperty("instanceId") String instanceId,
            @JsonProperty("status") String status,
            @JsonProperty("createdAt") String createdAt,
            @JsonProperty("error") AgentError error) {
        this.turnId = turnId;
        this.sessionId = sessionId;
        this.instanceId = instanceId;
        this.status = status;
        this.createdAt = createdAt;
        this.error = error;
    }

    @JsonProperty("turnId")
    public String turnId() {
        return turnId;
    }

    @JsonProperty("sessionId")
    public String sessionId() {
        return sessionId;
    }

    @JsonProperty("instanceId")
    public String instanceId() {
        return instanceId;
    }

    @JsonProperty("status")
    public String status() {
        return status;
    }

    @JsonProperty("createdAt")
    public String createdAt() {
        return createdAt;
    }

    @JsonProperty("error")
    public AgentError error() {
        return error;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AgentTurnInfo)) {
            return false;
        }
        AgentTurnInfo that = (AgentTurnInfo) other;
        return Objects.equals(turnId, that.turnId)
                && Objects.equals(sessionId, that.sessionId)
                && Objects.equals(instanceId, that.instanceId)
                && Objects.equals(status, that.status)
                && Objects.equals(createdAt, that.createdAt)
                && Objects.equals(error, that.error);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(turnId);
        hash = 31 * hash + Objects.hashCode(sessionId);
        hash = 31 * hash + Objects.hashCode(instanceId);
        hash = 31 * hash + Objects.hashCode(status);
        hash = 31 * hash + Objects.hashCode(createdAt);
        hash = 31 * hash + Objects.hashCode(error);
        return hash;
    }

    @Override
    public String toString() {
        return "AgentTurnInfo[turnId=" + turnId
                + ", sessionId=" + sessionId
                + ", instanceId=" + instanceId
                + ", status=" + status
                + ", createdAt=" + createdAt
                + ", error=" + error
                + ']';
    }

    static AgentTurnInfo from(JsonNode data) {
        return new AgentTurnInfo(
                PlatformHttp.string(data, "turn_id"),
                PlatformHttp.string(data, "session_id"),
                PlatformHttp.string(data, "instance_id"),
                PlatformHttp.string(data, "status"),
                data.path("created_at").asText(null),
                AgentError.from(data.path("error")));
    }
}
