package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/** Session reference and public metadata. Sessions can be reused by ID while the Agent is ready. */
public final class AgentSessionInfo {
    private final String sessionId;
    private final String instanceId;
    private final String state;
    private final String createdAt;

    @JsonCreator
    public AgentSessionInfo(
            @JsonProperty("sessionId") String sessionId,
            @JsonProperty("instanceId") String instanceId,
            @JsonProperty("state") String state,
            @JsonProperty("createdAt") String createdAt) {
        this.sessionId = sessionId;
        this.instanceId = instanceId;
        this.state = state;
        this.createdAt = createdAt;
    }

    @JsonProperty("sessionId")
    public String sessionId() {
        return sessionId;
    }

    @JsonProperty("instanceId")
    public String instanceId() {
        return instanceId;
    }

    @JsonProperty("state")
    public String state() {
        return state;
    }

    @JsonProperty("createdAt")
    public String createdAt() {
        return createdAt;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AgentSessionInfo)) {
            return false;
        }
        AgentSessionInfo that = (AgentSessionInfo) other;
        return Objects.equals(sessionId, that.sessionId)
                && Objects.equals(instanceId, that.instanceId)
                && Objects.equals(state, that.state)
                && Objects.equals(createdAt, that.createdAt);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(sessionId);
        hash = 31 * hash + Objects.hashCode(instanceId);
        hash = 31 * hash + Objects.hashCode(state);
        hash = 31 * hash + Objects.hashCode(createdAt);
        return hash;
    }

    @Override
    public String toString() {
        return "AgentSessionInfo[sessionId=" + sessionId
                + ", instanceId=" + instanceId
                + ", state=" + state
                + ", createdAt=" + createdAt
                + ']';
    }

    static AgentSessionInfo from(JsonNode data) {
        return new AgentSessionInfo(
                PlatformHttp.string(data, "session_id"),
                PlatformHttp.string(data, "instance_id"),
                data.path("state").asText(null),
                data.path("created_at").asText(null));
    }
}
