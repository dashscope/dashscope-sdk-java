package com.alibaba.dashscope.agentstudio.sandbox.template;

import com.alibaba.dashscope.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 更新只发送显式设置的字段；空集合和空描述按原样发送，不补创建默认值。 */
public final class TemplateUpdateRequest {
    private final ObjectNode fields;

    private TemplateUpdateRequest(Builder builder) {
        fields = builder.fields.deepCopy();
    }

    public static Builder builder() {
        return new Builder();
    }

    public ObjectNode json() {
        return fields.deepCopy();
    }

    public static final class Builder {
        private final ObjectNode fields = PlatformHttp.JSON.createObjectNode();

        private Builder() {}

        public Builder name(String value) {
            fields.put("name", PlatformHttp.required(value, "name"));
            return this;
        }

        public Builder cpuCount(int value) {
            fields.put("cpuCount", TemplateCreateRequest.positive(value, "cpuCount"));
            return this;
        }

        public Builder memoryMB(int value) {
            fields.put("memoryMB", TemplateCreateRequest.positive(value, "memoryMB"));
            return this;
        }

        public Builder fromImage(String value) {
            fields.put("fromImage", PlatformHttp.required(value, "fromImage"));
            return this;
        }

        /** 更新 MANAGED 模板时填写原 Harness；保留镜像版本时同时传入原 fromImage。 */
        public Builder harnessType(String value) {
            fields.put("harnessType", TemplateCreateRequest.validatedHarnessType(value));
            return this;
        }

        public Builder imageName(String value) {
            fields.put("imageName", PlatformHttp.required(value, "imageName"));
            return this;
        }

        public Builder mount(String fileId, String path) {
            fields.withArray("mntConfig")
                    .add(new TemplateCreateRequest.FileMount(fileId, path).json());
            return this;
        }

        public Builder mounts(List<TemplateCreateRequest.FileMount> value) {
            fields.set("mntConfig", TemplateCreateRequest.mountsJson(value));
            return this;
        }

        public Builder networkConfig(TemplateCreateRequest.NetworkConfig value) {
            fields.set("networkConfig", value.json());
            return this;
        }

        public Builder envConfig(Map<String, String> value) {
            fields.set("envConfig", PlatformHttp.JSON.valueToTree(Java8.immutableMap(value)));
            return this;
        }

        public Builder hookConfig(TemplateCreateRequest.HookConfig value) {
            fields.set("hookConfig", value.json());
            return this;
        }

        public Builder autoPauseTime(Duration value) {
            fields.put(
                    "autoPauseTime",
                    TemplateCreateRequest.lifecycleSeconds(value, "autoPauseTime"));
            return this;
        }

        public Builder maxRunningTimeout(Duration value) {
            fields.put(
                    "maxRunningTimeout",
                    TemplateCreateRequest.lifecycleSeconds(value, "maxRunningTimeout"));
            return this;
        }

        public Builder description(String value) {
            fields.put("description", Objects.requireNonNull(value, "description"));
            return this;
        }

        public TemplateUpdateRequest build() {
            if (fields.has("cpuCount") != fields.has("memoryMB")) {
                throw new IllegalArgumentException(
                        "cpuCount and memoryMB must be provided together");
            }
            return new TemplateUpdateRequest(this);
        }
    }
}
