package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/** A public Agent failure. The operation phase is optional. */
public final class AgentError {
    private final String code;
    private final String message;
    private final String phase;

    @JsonCreator
    public AgentError(
            @JsonProperty("code") String code,
            @JsonProperty("message") String message,
            @JsonProperty("phase") String phase) {
        this.code = code;
        this.message = message;
        this.phase = phase;
    }

    @JsonProperty("code")
    public String code() {
        return code;
    }

    @JsonProperty("message")
    public String message() {
        return message;
    }

    @JsonProperty("phase")
    public String phase() {
        return phase;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AgentError)) {
            return false;
        }
        AgentError that = (AgentError) other;
        return Objects.equals(code, that.code)
                && Objects.equals(message, that.message)
                && Objects.equals(phase, that.phase);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(code);
        hash = 31 * hash + Objects.hashCode(message);
        hash = 31 * hash + Objects.hashCode(phase);
        return hash;
    }

    @Override
    public String toString() {
        return "AgentError[code=" + code
                + ", message=" + message
                + ", phase=" + phase
                + ']';
    }

    static AgentError from(JsonNode data) {
        return data.isObject()
                ? new AgentError(
                        data.path("code").asText(null),
                        data.path("message").asText(null),
                        data.path("phase").asText(null))
                : null;
    }
}
