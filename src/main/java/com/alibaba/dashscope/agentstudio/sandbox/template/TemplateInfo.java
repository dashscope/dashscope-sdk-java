package com.alibaba.dashscope.agentstudio.sandbox.template;

import com.alibaba.dashscope.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 模板公开信息；id 是 templateID/templateCode，不使用数据库或供应商内部 ID。 */
public final class TemplateInfo {
    private final JsonNode data;
    private final String id;

    TemplateInfo(JsonNode data) {
        this.data = data.deepCopy();
        id = PlatformHttp.string(data, "templateID");
    }

    public String id() {
        return id;
    }

    public String name() {
        String name = data.path("templateName").asText(null);
        return name != null ? name : data.path("names").path(0).asText(null);
    }

    public String buildId() {
        return data.hasNonNull("buildID")
                ? data.get("buildID").asText()
                : data.path("builds").path(0).path("buildID").asText(null);
    }

    public String buildStatus() {
        return data.hasNonNull("buildStatus")
                ? data.get("buildStatus").asText()
                : data.path("builds").path(0).path("status").asText(null);
    }

    public Integer spawnCount() {
        return integer("spawnCount");
    }

    public Integer buildCount() {
        return integer("buildCount");
    }

    public String envdVersion() {
        return data.path("envdVersion").asText(null);
    }

    public String regionId() {
        return data.path("regionId").asText(null);
    }

    public String templateType() {
        return data.path("templateType").asText(null);
    }

    /** 镜像类别 BASE / MANAGED，与模板来源 templateType 独立。 */
    public String imageType() {
        return data.path("imageType").asText(null);
    }

    /** GET 返回当前版本的构建列表；与 buildStatus() 的指定构建查询分开。 */
    public List<BuildInfo> builds() {
        List<BuildInfo> result = new ArrayList<>();
        for (JsonNode build : data.path("builds")) {
            result.add(
                    new BuildInfo(
                            PlatformHttp.string(build, "buildID"),
                            PlatformHttp.string(build, "status"),
                            build.path("createdAt").asText(null),
                            build.path("updatedAt").asText(null),
                            build.path("finishedAt").asText(null),
                            integer(build, "cpuCount"),
                            integer(build, "memoryMB"),
                            integer(build, "diskSizeMB"),
                            build.path("envdVersion").asText(null)));
        }
        return Java8.immutableList(result);
    }

    public static final class BuildInfo {
        private final String buildId;
        private final String status;
        private final String createdAt;
        private final String updatedAt;
        private final String finishedAt;
        private final Integer cpuCount;
        private final Integer memoryMB;
        private final Integer diskSizeMB;
        private final String envdVersion;

        public BuildInfo(
                String buildId,
                String status,
                String createdAt,
                String updatedAt,
                String finishedAt,
                Integer cpuCount,
                Integer memoryMB,
                Integer diskSizeMB,
                String envdVersion) {
            this.buildId = buildId;
            this.status = status;
            this.createdAt = createdAt;
            this.updatedAt = updatedAt;
            this.finishedAt = finishedAt;
            this.cpuCount = cpuCount;
            this.memoryMB = memoryMB;
            this.diskSizeMB = diskSizeMB;
            this.envdVersion = envdVersion;
        }

        public String buildId() {
            return buildId;
        }

        public String status() {
            return status;
        }

        public String createdAt() {
            return createdAt;
        }

        public String updatedAt() {
            return updatedAt;
        }

        public String finishedAt() {
            return finishedAt;
        }

        public Integer cpuCount() {
            return cpuCount;
        }

        public Integer memoryMB() {
            return memoryMB;
        }

        public Integer diskSizeMB() {
            return diskSizeMB;
        }

        public String envdVersion() {
            return envdVersion;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof BuildInfo)) {
                return false;
            }
            BuildInfo that = (BuildInfo) other;
            return Objects.equals(buildId, that.buildId)
                    && Objects.equals(status, that.status)
                    && Objects.equals(createdAt, that.createdAt)
                    && Objects.equals(updatedAt, that.updatedAt)
                    && Objects.equals(finishedAt, that.finishedAt)
                    && Objects.equals(cpuCount, that.cpuCount)
                    && Objects.equals(memoryMB, that.memoryMB)
                    && Objects.equals(diskSizeMB, that.diskSizeMB)
                    && Objects.equals(envdVersion, that.envdVersion);
        }

        @Override
        public int hashCode() {
            int hash = Objects.hashCode(buildId);
            hash = 31 * hash + Objects.hashCode(status);
            hash = 31 * hash + Objects.hashCode(createdAt);
            hash = 31 * hash + Objects.hashCode(updatedAt);
            hash = 31 * hash + Objects.hashCode(finishedAt);
            hash = 31 * hash + Objects.hashCode(cpuCount);
            hash = 31 * hash + Objects.hashCode(memoryMB);
            hash = 31 * hash + Objects.hashCode(diskSizeMB);
            return 31 * hash + Objects.hashCode(envdVersion);
        }

        @Override
        public String toString() {
            return "BuildInfo[buildId=" + buildId
                    + ", status=" + status
                    + ", createdAt=" + createdAt
                    + ", updatedAt=" + updatedAt
                    + ", finishedAt=" + finishedAt
                    + ", cpuCount=" + cpuCount
                    + ", memoryMB=" + memoryMB
                    + ", diskSizeMB=" + diskSizeMB
                    + ", envdVersion=" + envdVersion + "]";
        }
    }

    public Integer version() {
        return integer("version");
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

    public String imageName() {
        return data.path("imageName").asText(null);
    }

    public String fromImage() {
        return data.path("fromImage").asText(null);
    }

    public String description() {
        return data.path("description").asText(null);
    }

    public String createdAt() {
        return data.path("createdAt").asText(null);
    }

    public String updatedAt() {
        return data.path("updatedAt").asText(null);
    }

    public List<String> aliases() {
        return strings(data.path("aliases"));
    }

    public List<String> names() {
        return strings(data.path("names"));
    }

    public Boolean publicTemplate() {
        JsonNode value = data.path("public");
        return value.isBoolean() ? value.booleanValue() : null;
    }

    public Map<String, String> envConfig() {
        JsonNode value = data.path("envConfig");
        return value.isObject()
                ? Java8.immutableMap(
                        PlatformHttp.JSON.convertValue(
                                value, new TypeReference<Map<String, String>>() {}))
                : Collections.emptyMap();
    }

    public List<TemplateCreateRequest.FileMount> mounts() {
        List<TemplateCreateRequest.FileMount> values = new ArrayList<>();
        for (JsonNode value : data.path("mntConfig")) {
            values.add(
                    new TemplateCreateRequest.FileMount(
                            PlatformHttp.string(value, "originFileId"),
                            PlatformHttp.string(value, "mountPath"),
                            value.path("originFileName").asText(null)));
        }
        return Java8.immutableList(values);
    }

    public TemplateCreateRequest.NetworkConfig networkConfig() {
        JsonNode value = data.path("networkConfig");
        return value.isObject()
                ? new TemplateCreateRequest.NetworkConfig(
                        strings(value.path("allowOut")), strings(value.path("denyOut")))
                : null;
    }

    public TemplateCreateRequest.HookConfig hookConfig() {
        JsonNode value = data.path("hookConfig").path("afterClaimHookScirpt");
        return value.isTextual() ? new TemplateCreateRequest.HookConfig(value.textValue()) : null;
    }

    public Duration autoPauseTime() {
        return duration("autoPauseTime");
    }

    public Duration maxRunningTimeout() {
        return duration("maxRunningTimeout");
    }

    private Integer integer(String name) {
        return integer(data, name);
    }

    private static Integer integer(JsonNode source, String name) {
        JsonNode value = source.path(name);
        return value.isIntegralNumber() ? value.intValue() : null;
    }

    private Duration duration(String name) {
        JsonNode value = data.path(name);
        return value.isIntegralNumber() ? Duration.ofSeconds(value.longValue()) : null;
    }

    private static List<String> strings(JsonNode values) {
        List<String> result = new ArrayList<>();
        for (JsonNode value : values) {
            result.add(value.asText());
        }
        return Java8.immutableList(result);
    }

    @Override
    public String toString() {
        return "TemplateInfo[id="
                + id
                + ", name="
                + name()
                + ", buildId="
                + buildId()
                + ", buildStatus="
                + buildStatus()
                + "]";
    }
}
