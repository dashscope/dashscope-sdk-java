package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Immutable creation-time model selection and write-only credential. */
public final class ModelConfig {
    private final ObjectNode fields;

    private ModelConfig(Builder builder) {
        fields = builder.fields.deepCopy();
        if (fields.has("model_id")
                && !fields.get("model_id")
                        .textValue()
                        .matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}")) {
            throw new IllegalArgumentException(
                    "modelId must be a model identifier of at most 128 characters");
        }
        if (fields.has("base_url")) {
            fields.put(
                    "base_url",
                    PlatformHttp.httpBaseUrl(fields.get("base_url").textValue(), "baseUrl"));
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 显式序列化请求配置；返回副本，包含填写的模型凭据。 */
    public ObjectNode json() {
        return fields.deepCopy();
    }

    public static final class Builder {
        private final ObjectNode fields = JsonNodeFactory.instance.objectNode();

        private Builder() {}

        /** Optional model identifier. With a model URL, blank selects qwen3.7-plus. */
        public Builder modelId(String value) {
            putOptional("model_id", value == null ? null : Java8.strip(value));
            return this;
        }

        /** Write-only model credential. Blank leaves the credential unset. */
        public Builder apiKey(String value) {
            putOptional("api_key", value);
            return this;
        }

        /** Complete model API base URL. Omit all model fields to use the Sandbox image settings. */
        public Builder baseUrl(String value) {
            putOptional("base_url", value);
            return this;
        }

        private void putOptional(String field, String value) {
            if (value == null || Java8.isBlank(value)) {
                fields.remove(field);
            } else {
                fields.put(field, value);
            }
        }

        public ModelConfig build() {
            return new ModelConfig(this);
        }
    }
}
