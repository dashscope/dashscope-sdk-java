package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/** Read-only instance metadata. Fields populated during provisioning may be null. */
public final class AgentInstanceInfo {
    private final String instanceId;
    private final String state;
    private final String harnessType;
    private final String imageName;
    private final String imageUrl;
    private final String templateId;
    private final Integer templateVersion;
    private final String templateSource;
    private final String buildId;
    private final String sandboxId;
    private final String defaultSessionId;
    private final String credentialSource;
    private final String createdAt;
    private final String expiresAt;
    private final long maxUploadBytes;
    private final Model modelConfig;
    private final AgentTemplateConfig.Compute compute;
    private final Capabilities capabilities;

    @JsonCreator
    public AgentInstanceInfo(
            @JsonProperty("instanceId") String instanceId,
            @JsonProperty("state") String state,
            @JsonProperty("harnessType") String harnessType,
            @JsonProperty("imageName") String imageName,
            @JsonProperty("imageUrl") String imageUrl,
            @JsonProperty("templateId") String templateId,
            @JsonProperty("templateVersion") Integer templateVersion,
            @JsonProperty("templateSource") String templateSource,
            @JsonProperty("buildId") String buildId,
            @JsonProperty("sandboxId") String sandboxId,
            @JsonProperty("defaultSessionId") String defaultSessionId,
            @JsonProperty("credentialSource") String credentialSource,
            @JsonProperty("createdAt") String createdAt,
            @JsonProperty("expiresAt") String expiresAt,
            @JsonProperty("maxUploadBytes") long maxUploadBytes,
            @JsonProperty("modelConfig") Model modelConfig,
            @JsonProperty("compute") AgentTemplateConfig.Compute compute,
            @JsonProperty("capabilities") Capabilities capabilities) {
        this.instanceId = instanceId;
        this.state = state;
        this.harnessType = harnessType;
        this.imageName = imageName;
        this.imageUrl = imageUrl;
        this.templateId = templateId;
        this.templateVersion = templateVersion;
        this.templateSource = templateSource;
        this.buildId = buildId;
        this.sandboxId = sandboxId;
        this.defaultSessionId = defaultSessionId;
        this.credentialSource = credentialSource;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.maxUploadBytes = maxUploadBytes;
        this.modelConfig = modelConfig;
        this.compute = compute;
        this.capabilities = capabilities;
    }

    @JsonProperty("instanceId")
    public String instanceId() {
        return instanceId;
    }

    @JsonProperty("state")
    public String state() {
        return state;
    }

    @JsonProperty("harnessType")
    public String harnessType() {
        return harnessType;
    }

    @JsonProperty("imageName")
    public String imageName() {
        return imageName;
    }

    @JsonProperty("imageUrl")
    public String imageUrl() {
        return imageUrl;
    }

    @JsonProperty("templateId")
    public String templateId() {
        return templateId;
    }

    @JsonProperty("templateVersion")
    public Integer templateVersion() {
        return templateVersion;
    }

    @JsonProperty("templateSource")
    public String templateSource() {
        return templateSource;
    }

    @JsonProperty("buildId")
    public String buildId() {
        return buildId;
    }

    /** FC Sandbox ID for use with the Sandbox API, available after allocation. */
    @JsonProperty("sandboxId")
    public String sandboxId() {
        return sandboxId;
    }

    @JsonProperty("defaultSessionId")
    public String defaultSessionId() {
        return defaultSessionId;
    }

    @JsonProperty("credentialSource")
    public String credentialSource() {
        return credentialSource;
    }

    @JsonProperty("createdAt")
    public String createdAt() {
        return createdAt;
    }

    @JsonProperty("expiresAt")
    public String expiresAt() {
        return expiresAt;
    }

    @JsonProperty("maxUploadBytes")
    public long maxUploadBytes() {
        return maxUploadBytes;
    }

    @JsonProperty("modelConfig")
    public Model modelConfig() {
        return modelConfig;
    }

    @JsonProperty("compute")
    public AgentTemplateConfig.Compute compute() {
        return compute;
    }

    @JsonProperty("capabilities")
    public Capabilities capabilities() {
        return capabilities;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AgentInstanceInfo)) {
            return false;
        }
        AgentInstanceInfo that = (AgentInstanceInfo) other;
        return Objects.equals(instanceId, that.instanceId)
                && Objects.equals(state, that.state)
                && Objects.equals(harnessType, that.harnessType)
                && Objects.equals(imageName, that.imageName)
                && Objects.equals(imageUrl, that.imageUrl)
                && Objects.equals(templateId, that.templateId)
                && Objects.equals(templateVersion, that.templateVersion)
                && Objects.equals(templateSource, that.templateSource)
                && Objects.equals(buildId, that.buildId)
                && Objects.equals(sandboxId, that.sandboxId)
                && Objects.equals(defaultSessionId, that.defaultSessionId)
                && Objects.equals(credentialSource, that.credentialSource)
                && Objects.equals(createdAt, that.createdAt)
                && Objects.equals(expiresAt, that.expiresAt)
                && maxUploadBytes == that.maxUploadBytes
                && Objects.equals(modelConfig, that.modelConfig)
                && Objects.equals(compute, that.compute)
                && Objects.equals(capabilities, that.capabilities);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(instanceId);
        hash = 31 * hash + Objects.hashCode(state);
        hash = 31 * hash + Objects.hashCode(harnessType);
        hash = 31 * hash + Objects.hashCode(imageName);
        hash = 31 * hash + Objects.hashCode(imageUrl);
        hash = 31 * hash + Objects.hashCode(templateId);
        hash = 31 * hash + Objects.hashCode(templateVersion);
        hash = 31 * hash + Objects.hashCode(templateSource);
        hash = 31 * hash + Objects.hashCode(buildId);
        hash = 31 * hash + Objects.hashCode(sandboxId);
        hash = 31 * hash + Objects.hashCode(defaultSessionId);
        hash = 31 * hash + Objects.hashCode(credentialSource);
        hash = 31 * hash + Objects.hashCode(createdAt);
        hash = 31 * hash + Objects.hashCode(expiresAt);
        hash = 31 * hash + Long.hashCode(maxUploadBytes);
        hash = 31 * hash + Objects.hashCode(modelConfig);
        hash = 31 * hash + Objects.hashCode(compute);
        hash = 31 * hash + Objects.hashCode(capabilities);
        return hash;
    }

    @Override
    public String toString() {
        return "AgentInstanceInfo[instanceId=" + instanceId
                + ", state=" + state
                + ", harnessType=" + harnessType
                + ", imageName=" + imageName
                + ", imageUrl=" + imageUrl
                + ", templateId=" + templateId
                + ", templateVersion=" + templateVersion
                + ", templateSource=" + templateSource
                + ", buildId=" + buildId
                + ", sandboxId=" + sandboxId
                + ", defaultSessionId=" + defaultSessionId
                + ", credentialSource=" + credentialSource
                + ", createdAt=" + createdAt
                + ", expiresAt=" + expiresAt
                + ", maxUploadBytes=" + maxUploadBytes
                + ", modelConfig=" + modelConfig
                + ", compute=" + compute
                + ", capabilities=" + capabilities
                + ']';
    }

    /** Effective model selection. The platform does not expose the model key. */
    public static final class Model {
        private final String baseUrl;
        private final String modelId;

        @JsonCreator
        public Model(
                @JsonProperty("baseUrl") String baseUrl,
                @JsonProperty("modelId") String modelId) {
            this.baseUrl = baseUrl;
            this.modelId = modelId;
        }

        @JsonProperty("baseUrl")
        public String baseUrl() {
            return baseUrl;
        }

        @JsonProperty("modelId")
        public String modelId() {
            return modelId;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Model)) {
                return false;
            }
            Model that = (Model) other;
            return Objects.equals(baseUrl, that.baseUrl)
                    && Objects.equals(modelId, that.modelId);
        }

        @Override
        public int hashCode() {
            int hash = Objects.hashCode(baseUrl);
            hash = 31 * hash + Objects.hashCode(modelId);
            return hash;
        }

        @Override
        public String toString() {
            return "Model[baseUrl=" + baseUrl
                    + ", modelId=" + modelId
                    + ']';
        }
    }

    public static final class Capabilities {
        private final String multiTurn;
        private final String textEvents;
        private final String tokenStream;
        private final String eventReplay;
        private final String cancel;
        private final String sessionResume;
        private final String processRestartResume;

        @JsonCreator
        public Capabilities(
                @JsonProperty("multiTurn") String multiTurn,
                @JsonProperty("textEvents") String textEvents,
                @JsonProperty("tokenStream") String tokenStream,
                @JsonProperty("eventReplay") String eventReplay,
                @JsonProperty("cancel") String cancel,
                @JsonProperty("sessionResume") String sessionResume,
                @JsonProperty("processRestartResume") String processRestartResume) {
            this.multiTurn = multiTurn;
            this.textEvents = textEvents;
            this.tokenStream = tokenStream;
            this.eventReplay = eventReplay;
            this.cancel = cancel;
            this.sessionResume = sessionResume;
            this.processRestartResume = processRestartResume;
        }

        @JsonProperty("multiTurn")
        public String multiTurn() {
            return multiTurn;
        }

        @JsonProperty("textEvents")
        public String textEvents() {
            return textEvents;
        }

        @JsonProperty("tokenStream")
        public String tokenStream() {
            return tokenStream;
        }

        @JsonProperty("eventReplay")
        public String eventReplay() {
            return eventReplay;
        }

        @JsonProperty("cancel")
        public String cancel() {
            return cancel;
        }

        @JsonProperty("sessionResume")
        public String sessionResume() {
            return sessionResume;
        }

        @JsonProperty("processRestartResume")
        public String processRestartResume() {
            return processRestartResume;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Capabilities)) {
                return false;
            }
            Capabilities that = (Capabilities) other;
            return Objects.equals(multiTurn, that.multiTurn)
                    && Objects.equals(textEvents, that.textEvents)
                    && Objects.equals(tokenStream, that.tokenStream)
                    && Objects.equals(eventReplay, that.eventReplay)
                    && Objects.equals(cancel, that.cancel)
                    && Objects.equals(sessionResume, that.sessionResume)
                    && Objects.equals(processRestartResume, that.processRestartResume);
        }

        @Override
        public int hashCode() {
            int hash = Objects.hashCode(multiTurn);
            hash = 31 * hash + Objects.hashCode(textEvents);
            hash = 31 * hash + Objects.hashCode(tokenStream);
            hash = 31 * hash + Objects.hashCode(eventReplay);
            hash = 31 * hash + Objects.hashCode(cancel);
            hash = 31 * hash + Objects.hashCode(sessionResume);
            hash = 31 * hash + Objects.hashCode(processRestartResume);
            return hash;
        }

        @Override
        public String toString() {
            return "Capabilities[multiTurn=" + multiTurn
                    + ", textEvents=" + textEvents
                    + ", tokenStream=" + tokenStream
                    + ", eventReplay=" + eventReplay
                    + ", cancel=" + cancel
                    + ", sessionResume=" + sessionResume
                    + ", processRestartResume=" + processRestartResume
                    + ']';
        }
    }

    static AgentInstanceInfo from(JsonNode data) {
        JsonNode model = data.path("model_config");
        JsonNode capabilities = data.path("capabilities");
        return new AgentInstanceInfo(
                PlatformHttp.string(data, "instance_id"),
                PlatformHttp.string(data, "state"),
                data.path("harness_type").asText(null),
                data.path("image_name").asText(null),
                data.path("image_url").asText(null),
                data.path("template_id").asText(null),
                integer(data.path("template_version")),
                data.path("template_source").asText(null),
                data.path("build_id").asText(null),
                data.path("sandbox_id").asText(null),
                data.path("default_session_id").asText(null),
                data.path("credential_source").asText(null),
                data.path("created_at").asText(null),
                data.path("expires_at").asText(null),
                data.path("max_upload_bytes").asLong(),
                model.isObject()
                        ? new Model(
                                model.path("base_url").asText(null),
                                model.path("model_id").asText(null))
                        : null,
                AgentTemplateConfig.Compute.from(data.path("compute")),
                capabilities.isObject()
                        ? new Capabilities(
                                capabilities.path("multi_turn").asText(null),
                                capabilities.path("text_events").asText(null),
                                capabilities.path("token_stream").asText(null),
                                capabilities.path("event_replay").asText(null),
                                capabilities.path("cancel").asText(null),
                                capabilities.path("session_resume").asText(null),
                                capabilities.path("process_restart_resume").asText(null))
                        : null);
    }

    private static Integer integer(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
    }
}
