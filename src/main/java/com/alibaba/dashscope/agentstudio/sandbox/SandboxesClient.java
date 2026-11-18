package com.alibaba.dashscope.agentstudio.sandbox;

import com.alibaba.dashscope.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.alibaba.dashscope.agentstudio.sandbox.template.OfficialImage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 普通 Sandbox 公开接口；Agent 实例的归属与拒绝语义由平台执行。 */
public final class SandboxesClient {
    private final PlatformHttp http;

    public SandboxesClient(PlatformHttp http) {
        this.http = Objects.requireNonNull(http, "http");
    }

    /** 一次列表查询，不承诺完整扫描、总数或下一页。 */
    public static final class Query {
        private final String templateId;
        private final String sandboxId;
        private final String state;
        private final Integer limit;

        public Query(String templateId, String sandboxId, String state, Integer limit) {
            if (templateId != null) {
                PlatformHttp.required(templateId, "templateId");
            }
            if (sandboxId != null) {
                PlatformHttp.required(sandboxId, "sandboxId");
            }
            if (state != null) {
                PlatformHttp.required(state, "state");
            }
            if (limit != null && limit <= 0) {
                throw new IllegalArgumentException("limit must be positive");
            }
            this.templateId = templateId;
            this.sandboxId = sandboxId;
            this.state = state;
            this.limit = limit;
        }

        public Query() {
            this(null, null, null, null);
        }

        public String templateId() {
            return templateId;
        }

        public String sandboxId() {
            return sandboxId;
        }

        public String state() {
            return state;
        }

        public Integer limit() {
            return limit;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Query)) {
                return false;
            }
            Query that = (Query) other;
            return Objects.equals(templateId, that.templateId)
                    && Objects.equals(sandboxId, that.sandboxId)
                    && Objects.equals(state, that.state)
                    && Objects.equals(limit, that.limit);
        }

        @Override
        public int hashCode() {
            int hash = Objects.hashCode(templateId);
            hash = 31 * hash + Objects.hashCode(sandboxId);
            hash = 31 * hash + Objects.hashCode(state);
            return 31 * hash + Objects.hashCode(limit);
        }

        @Override
        public String toString() {
            return "Query[templateId=" + templateId
                    + ", sandboxId=" + sandboxId
                    + ", state=" + state
                    + ", limit=" + limit + "]";
        }
    }

    /** connect/resume 可选生命周期，按公开协议以秒发送。 */
    public static final class ConnectionOptions {
        private final Duration lifetime;

        public ConnectionOptions(Duration lifetime) {
            if (lifetime != null) {
                PlatformHttp.wholeSeconds(lifetime, "lifetime");
            }
            this.lifetime = lifetime;
        }

        public ConnectionOptions() {
            this(null);
        }

        public Duration lifetime() {
            return lifetime;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof ConnectionOptions)) {
                return false;
            }
            ConnectionOptions that = (ConnectionOptions) other;
            return Objects.equals(lifetime, that.lifetime);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(lifetime);
        }

        @Override
        public String toString() {
            return "ConnectionOptions[lifetime=" + lifetime + "]";
        }

        private ObjectNode json() {
            ObjectNode fields = PlatformHttp.JSON.createObjectNode();
            if (lifetime != null) {
                fields.put("timeout", lifetime.getSeconds());
            }
            return fields;
        }
    }

    /** 启动临时 Sandbox，并返回可在本机浏览器打开的原生 Web UI。 */
    public SandboxWebUi openWebUi(OfficialImage image) {
        return openWebUi(image, new SandboxWebUi.Options(null, null, null, null, null));
    }

    /** 从已有 Sandbox、指定模板或官方镜像打开原生 Web UI。仅清理本次创建的资源。 */
    public SandboxWebUi openWebUi(OfficialImage image, SandboxWebUi.Options options) {
        return SandboxWebUi.open(this, http, image, options);
    }

    public SandboxHandle create(SandboxCreateRequest request) {
        return handle(
                http.write(
                        "POST",
                        PlatformHttp.SANDBOX_PREFIX,
                        "/sandboxes",
                        request.json(),
                        http.requestTimeout));
    }

    public List<SandboxInfo> list() {
        return list(new Query());
    }

    public List<SandboxInfo> list(Query query) {
        List<String> filters = new ArrayList<>();
        add(filters, "templateID", query.templateId());
        add(filters, "sandboxID", query.sandboxId());
        add(filters, "state", query.state());
        if (query.limit() != null) {
            add(filters, "limit", query.limit().toString());
        }
        String path = "/v2/sandboxes" + (filters.isEmpty() ? "" : "?" + String.join("&", filters));
        JsonNode values = http.get(PlatformHttp.SANDBOX_PREFIX, path, http.requestTimeout);
        if (!values.isArray()) {
            throw new SandboxApiException(
                    200, "INVALID_RESPONSE", "Sandbox list must be an array", null, null);
        }
        List<SandboxInfo> result = new ArrayList<>();
        for (JsonNode value : values) {
            result.add(new SandboxInfo(value));
        }
        return Java8.immutableList(result);
    }

    public SandboxInfo get(String sandboxId) {
        return new SandboxInfo(
                http.get(PlatformHttp.SANDBOX_PREFIX, path(sandboxId), http.requestTimeout));
    }

    public SandboxHandle connect(String sandboxId) {
        return connect(sandboxId, new ConnectionOptions());
    }

    public SandboxHandle connect(String sandboxId, ConnectionOptions options) {
        return handle(
                http.write(
                        "POST",
                        PlatformHttp.SANDBOX_PREFIX,
                        path(sandboxId) + "/connect",
                        options.json(),
                        http.requestTimeout));
    }

    public void pause(String sandboxId) {
        http.write(
                "POST",
                PlatformHttp.SANDBOX_PREFIX,
                path(sandboxId) + "/pause",
                PlatformHttp.JSON.createObjectNode(),
                http.requestTimeout);
    }

    public SandboxHandle resume(String sandboxId) {
        return resume(sandboxId, new ConnectionOptions());
    }

    public SandboxHandle resume(String sandboxId, ConnectionOptions options) {
        return handle(
                http.write(
                        "POST",
                        PlatformHttp.SANDBOX_PREFIX,
                        path(sandboxId) + "/resume",
                        options.json(),
                        http.requestTimeout));
    }

    public void release(String sandboxId) {
        http.write(
                "DELETE", PlatformHttp.SANDBOX_PREFIX, path(sandboxId), null, http.requestTimeout);
    }

    private SandboxHandle handle(JsonNode data) {
        return new SandboxHandle(this, new SandboxInfo(data));
    }

    private String path(String id) {
        return "/sandboxes/" + PlatformHttp.id(id);
    }

    private static void add(List<String> fields, String key, String value) {
        if (value != null) {
            fields.add(
                    key
                            + "="
                            + Java8.urlEncode(value).replace("+", "%20"));
        }
    }
}
