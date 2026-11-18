package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/** Current status and optional result or error of an instance operation. */
public final class AgentOperationInfo {
    private final String operationId;
    private final String instanceId;
    private final String status;
    private final Result result;
    private final AgentError error;

    @JsonCreator
    public AgentOperationInfo(
            @JsonProperty("operationId") String operationId,
            @JsonProperty("instanceId") String instanceId,
            @JsonProperty("status") String status,
            @JsonProperty("result") Result result,
            @JsonProperty("error") AgentError error) {
        this.operationId = operationId;
        this.instanceId = instanceId;
        this.status = status;
        this.result = result;
        this.error = error;
    }

    @JsonProperty("operationId")
    public String operationId() {
        return operationId;
    }

    @JsonProperty("instanceId")
    public String instanceId() {
        return instanceId;
    }

    @JsonProperty("status")
    public String status() {
        return status;
    }

    @JsonProperty("result")
    public Result result() {
        return result;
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
        if (!(other instanceof AgentOperationInfo)) {
            return false;
        }
        AgentOperationInfo that = (AgentOperationInfo) other;
        return Objects.equals(operationId, that.operationId)
                && Objects.equals(instanceId, that.instanceId)
                && Objects.equals(status, that.status)
                && Objects.equals(result, that.result)
                && Objects.equals(error, that.error);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(operationId);
        hash = 31 * hash + Objects.hashCode(instanceId);
        hash = 31 * hash + Objects.hashCode(status);
        hash = 31 * hash + Objects.hashCode(result);
        hash = 31 * hash + Objects.hashCode(error);
        return hash;
    }

    @Override
    public String toString() {
        return "AgentOperationInfo[operationId=" + operationId
                + ", instanceId=" + instanceId
                + ", status=" + status
                + ", result=" + result
                + ", error=" + error
                + ']';
    }

    public static final class Result {
        private final String instanceId;
        private final String defaultSessionId;
        private final String templateId;
        private final String templateSource;
        private final String imageName;
        private final String imageUrl;

        @JsonCreator
        public Result(
                @JsonProperty("instanceId") String instanceId,
                @JsonProperty("defaultSessionId") String defaultSessionId,
                @JsonProperty("templateId") String templateId,
                @JsonProperty("templateSource") String templateSource,
                @JsonProperty("imageName") String imageName,
                @JsonProperty("imageUrl") String imageUrl) {
            this.instanceId = instanceId;
            this.defaultSessionId = defaultSessionId;
            this.templateId = templateId;
            this.templateSource = templateSource;
            this.imageName = imageName;
            this.imageUrl = imageUrl;
        }

        @JsonProperty("instanceId")
        public String instanceId() {
            return instanceId;
        }

        @JsonProperty("defaultSessionId")
        public String defaultSessionId() {
            return defaultSessionId;
        }

        @JsonProperty("templateId")
        public String templateId() {
            return templateId;
        }

        @JsonProperty("templateSource")
        public String templateSource() {
            return templateSource;
        }

        @JsonProperty("imageName")
        public String imageName() {
            return imageName;
        }

        @JsonProperty("imageUrl")
        public String imageUrl() {
            return imageUrl;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Result)) {
                return false;
            }
            Result that = (Result) other;
            return Objects.equals(instanceId, that.instanceId)
                    && Objects.equals(defaultSessionId, that.defaultSessionId)
                    && Objects.equals(templateId, that.templateId)
                    && Objects.equals(templateSource, that.templateSource)
                    && Objects.equals(imageName, that.imageName)
                    && Objects.equals(imageUrl, that.imageUrl);
        }

        @Override
        public int hashCode() {
            int hash = Objects.hashCode(instanceId);
            hash = 31 * hash + Objects.hashCode(defaultSessionId);
            hash = 31 * hash + Objects.hashCode(templateId);
            hash = 31 * hash + Objects.hashCode(templateSource);
            hash = 31 * hash + Objects.hashCode(imageName);
            hash = 31 * hash + Objects.hashCode(imageUrl);
            return hash;
        }

        @Override
        public String toString() {
            return "Result[instanceId=" + instanceId
                    + ", defaultSessionId=" + defaultSessionId
                    + ", templateId=" + templateId
                    + ", templateSource=" + templateSource
                    + ", imageName=" + imageName
                    + ", imageUrl=" + imageUrl
                    + ']';
        }
    }

    static AgentOperationInfo from(JsonNode data) {
        JsonNode result = data.path("result");
        return new AgentOperationInfo(
                PlatformHttp.string(data, "operation_id"),
                data.path("instance_id").asText(null),
                PlatformHttp.string(data, "status"),
                result.isObject()
                        ? new Result(
                                result.path("instance_id").asText(null),
                                result.path("default_session_id").asText(null),
                                result.path("template_id").asText(null),
                                result.path("template_source").asText(null),
                                result.path("image_name").asText(null),
                                result.path("image_url").asText(null))
                        : null,
                AgentError.from(data.path("error")));
    }
}
