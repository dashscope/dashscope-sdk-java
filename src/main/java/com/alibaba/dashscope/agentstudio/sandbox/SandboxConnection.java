package com.alibaba.dashscope.agentstudio.sandbox;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/** 服务端返回的数据面连接材料；调用方可显式读取 Token，默认文本表示始终隐藏 Token。 */
public final class SandboxConnection {
    private final String domain;
    private final String envdUrl;
    private final String envdAccessToken;
    private final String trafficAccessToken;
    private final String envdVersion;

    public SandboxConnection(
            String domain,
            String envdUrl,
            String envdAccessToken,
            String trafficAccessToken,
            String envdVersion) {
        this.domain = domain;
        this.envdUrl = envdUrl;
        this.envdAccessToken = envdAccessToken;
        this.trafficAccessToken = trafficAccessToken;
        this.envdVersion = envdVersion;
    }

    public String domain() {
        return domain;
    }

    public String envdUrl() {
        return envdUrl;
    }

    public String envdAccessToken() {
        return envdAccessToken;
    }

    public String trafficAccessToken() {
        return trafficAccessToken;
    }

    public String envdVersion() {
        return envdVersion;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof SandboxConnection)) {
            return false;
        }
        SandboxConnection that = (SandboxConnection) other;
        return Objects.equals(domain, that.domain)
                && Objects.equals(envdUrl, that.envdUrl)
                && Objects.equals(envdAccessToken, that.envdAccessToken)
                && Objects.equals(trafficAccessToken, that.trafficAccessToken)
                && Objects.equals(envdVersion, that.envdVersion);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(domain);
        hash = 31 * hash + Objects.hashCode(envdUrl);
        hash = 31 * hash + Objects.hashCode(envdAccessToken);
        hash = 31 * hash + Objects.hashCode(trafficAccessToken);
        return 31 * hash + Objects.hashCode(envdVersion);
    }

    static SandboxConnection fromJson(JsonNode value) {
        return new SandboxConnection(
                value.path("domain").asText(null),
                value.path("envdUrl").asText(null),
                value.path("envdAccessToken").asText(null),
                value.path("trafficAccessToken").asText(null),
                value.path("envdVersion").asText(null));
    }

    @Override
    public String toString() {
        return "SandboxConnection[domain="
                + domain
                + ", envdUrl="
                + envdUrl
                + ", envdAccessToken=<redacted>, trafficAccessToken=<redacted>, envdVersion="
                + envdVersion
                + "]";
    }
}
