package com.alibaba.dashscope.agentstudio.sandbox;

import com.alibaba.dashscope.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Collections;
import java.util.Map;

/** 普通实例只读信息；id 始终为公开 sandboxID，而非平台内部主键。 */
public final class SandboxInfo {
    private final JsonNode data;
    private final String id;
    private final Map<String, String> metadata;
    private final SandboxConnection connection;

    SandboxInfo(JsonNode data) {
        this.data = data.deepCopy();
        id = PlatformHttp.string(data, "sandboxID");
        JsonNode values = data.path("metadata");
        metadata =
                values.isObject()
                        ? Java8.immutableMap(
                                PlatformHttp.JSON.convertValue(
                                        values, new TypeReference<Map<String, String>>() {}))
                        : Collections.emptyMap();
        connection = SandboxConnection.fromJson(data);
    }

    public String id() {
        return id;
    }

    public String templateId() {
        return data.path("templateID").asText(null);
    }

    public String state() {
        return data.path("state").asText(null);
    }

    public String alias() {
        return data.path("alias").asText(null);
    }

    public String clientId() {
        return data.path("clientID").asText(null);
    }

    public String bailianSandboxId() {
        return data.path("bailianSandboxId").asText(null);
    }

    public Integer cpuCount() {
        return integer("cpuCount");
    }

    public Integer memoryMB() {
        return integer("memoryMB");
    }

    public Integer diskSizeMB() {
        return integer("diskSizeMB");
    }

    public String startedAt() {
        return data.path("startedAt").asText(null);
    }

    public String endAt() {
        return data.path("endAt").asText(null);
    }

    public Map<String, String> metadata() {
        return metadata;
    }

    public Boolean allowInternetAccess() {
        JsonNode value = data.path("allowInternetAccess");
        return value.isBoolean() ? value.booleanValue() : null;
    }

    public JsonNode network() {
        return data.path("network").deepCopy();
    }

    public JsonNode lifecycle() {
        return data.path("lifecycle").deepCopy();
    }

    public SandboxConnection connection() {
        return connection;
    }

    private Integer integer(String field) {
        JsonNode value = data.path(field);
        return value.isIntegralNumber() ? value.intValue() : null;
    }

    @Override
    public String toString() {
        return "SandboxInfo[id=" + id + ", templateId=" + templateId() + ", state=" + state() + "]";
    }
}
