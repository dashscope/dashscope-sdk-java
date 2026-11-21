package com.alibaba.dashscope.agentstudio.sandbox.template;

import com.alibaba.dashscope.agentstudio.sandbox.SandboxApiException;
import com.alibaba.dashscope.agentstudio.sandbox.SandboxWaitTimeoutException;
import com.alibaba.dashscope.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** 个人模板管理；接口路由版本封装在分面内部。 */
public final class TemplatesClient {
    private final PlatformHttp http;

    public TemplatesClient(PlatformHttp http) {
        this.http = Objects.requireNonNull(http, "http");
    }

    /** 模板列表首页的查询条件。 */
    public static final class Query {
        private final Integer limit;

        public Query(Integer limit) {
            if (limit != null && limit <= 0) {
                throw new IllegalArgumentException("limit must be positive");
            }
            this.limit = limit;
        }

        public Query() {
            this(null);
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
            return Objects.equals(limit, that.limit);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(limit);
        }

        @Override
        public String toString() {
            return "Query[limit=" + limit + "]";
        }
    }

    /** 构建失败保留完整状态和服务端 reason，方便调用方准确呈现原因。 */
    public static final class BuildFailedException extends SandboxApiException {
        private final BuildStatus buildStatus;

        private BuildFailedException(BuildStatus status) {
            super(
                    200,
                    "TEMPLATE_BUILD_FAILED",
                    "Template "
                            + status.templateId()
                            + "/"
                            + status.buildId()
                            + " build "
                            + status.status()
                            + ": "
                            + status.reason(),
                    null,
                    null);
            buildStatus = status;
        }

        public BuildStatus buildStatus() {
            return buildStatus;
        }
    }

    public TemplateInfo create(TemplateCreateRequest request) {
        return new TemplateInfo(
                http.write(
                        "POST",
                        PlatformHttp.SANDBOX_PREFIX,
                        "/v3/templates",
                        creationFields(request),
                        http.requestTimeout));
    }

    private ObjectNode creationFields(TemplateCreateRequest request) {
        ObjectNode fields = request.json();
        OfficialImage image = request.image();
        if (image == null) {
            return fields;
        }
        if (image.supportsAgent()) {
            // FC 模板使用 dsh；托管 Agent API 的 deepseek-harness 协议保持不变。
            String harnessType = image == OfficialImage.DEEPSEEK_HARNESS ? "dsh" : "openclaw";
            if (fields.has("harnessType")
                    && !harnessType.equals(fields.path("harnessType").asText())) {
                throw new IllegalArgumentException("harnessType does not match the selected image");
            }
            fields.put("harnessType", harnessType);
            fields.put("imageType", "MANAGED");
        } else if (fields.has("harnessType")) {
            throw new IllegalArgumentException("harnessType requires a Harness image");
        }
        String exactUrl = fields.path("fromImage").asText(null);
        String route = "/images/" + image.imageName();
        if (exactUrl != null) {
            route += "?imageUrl=" + Java8.urlEncode(exactUrl);
        }
        // 先完成只读解析；旧平台或目录配置异常时，不提交可能选错镜像的创建请求。
        JsonNode resolved = http.get(PlatformHttp.SANDBOX_PREFIX, route, http.requestTimeout);
        JsonNode url = resolved.path("imageUrl");
        if (!image.imageName().equals(resolved.path("imageName").asText(null))
                || !url.isTextual()
                || Java8.isBlank(url.asText())
                || (exactUrl != null && !exactUrl.equals(url.asText()))) {
            throw new SandboxApiException(
                    200,
                    "INVALID_RESPONSE",
                    "Official image resolution did not match the selected image",
                    null,
                    null);
        }
        fields.put("fromImage", url.asText());
        if (!fields.has("imageName")) {
            fields.put("imageName", image.imageName());
        }
        return fields;
    }

    public List<TemplateInfo> list() {
        return list(new Query());
    }

    public List<TemplateInfo> list(int limit) {
        return list(new Query(limit));
    }

    /** 查询指定页，页码从 1 开始。平台每页最多返回 100 条。 */
    public List<TemplateInfo> list(int limit, int pageNo) {
        if (limit <= 0 || pageNo <= 0) {
            throw new IllegalArgumentException("limit and pageNo must be positive");
        }
        return listTemplates("/v2/templates?limit=" + limit + "&pageNo=" + pageNo);
    }

    public List<TemplateInfo> list(Query query) {
        String route = "/v2/templates" + (query.limit() == null ? "" : "?limit=" + query.limit());
        return listTemplates(route);
    }

    private List<TemplateInfo> listTemplates(String route) {
        JsonNode data = http.get(PlatformHttp.SANDBOX_PREFIX, route, http.requestTimeout);
        if (!data.isArray()) {
            throw new SandboxApiException(
                    200, "INVALID_RESPONSE", "Template list must be an array", null, null);
        }
        List<TemplateInfo> templates = new ArrayList<>();
        for (JsonNode value : data) {
            templates.add(new TemplateInfo(value));
        }
        return Java8.immutableList(templates);
    }

    public TemplateInfo get(String templateId) {
        return new TemplateInfo(
                http.get(PlatformHttp.SANDBOX_PREFIX, path(templateId), http.requestTimeout));
    }

    public TemplateInfo update(String templateId, TemplateUpdateRequest request) {
        return new TemplateInfo(
                http.write(
                        "PUT",
                        PlatformHttp.SANDBOX_PREFIX,
                        path(templateId),
                        request.json(),
                        http.requestTimeout));
    }

    public BuildStatus buildStatus(String templateId, String buildId) {
        return buildStatus(templateId, buildId, http.requestTimeout);
    }

    public void delete(String templateId) {
        http.write(
                "DELETE", PlatformHttp.SANDBOX_PREFIX, path(templateId), null, http.requestTimeout);
    }

    /** 每次 HTTP 请求与轮询间隔共同消耗总预算，不重发构建请求。 */
    public BuildStatus awaitReady(String templateId, String buildId, Duration wait) {
        PlatformHttp.id(templateId);
        PlatformHttp.id(buildId);
        long budget = PlatformHttp.positive(wait, "wait").toNanos();
        long started = System.nanoTime();
        String lastStatus = null;
        while (true) {
            long remaining = budget - (System.nanoTime() - started);
            if (remaining <= 0) {
                throw new SandboxWaitTimeoutException(templateId, buildId, lastStatus);
            }
            BuildStatus status;
            try {
                status = buildStatus(templateId, buildId, Duration.ofNanos(remaining));
            } catch (SandboxApiException failure) {
                if ("REQUEST_TIMEOUT".equals(failure.code())
                        && remaining <= http.requestTimeout.toNanos()) {
                    throw new SandboxWaitTimeoutException(templateId, buildId, lastStatus);
                }
                throw failure;
            }
            lastStatus = status.status();
            if (status.ready()) {
                return status;
            }
            if (status.failed()) {
                throw new BuildFailedException(status);
            }
            remaining = budget - (System.nanoTime() - started);
            if (remaining <= 0) {
                throw new SandboxWaitTimeoutException(templateId, buildId, lastStatus);
            }
            try {
                TimeUnit.NANOSECONDS.sleep(Math.min(http.pollInterval.toNanos(), remaining));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new SandboxApiException(
                        0, "INTERRUPTED", "Template build wait interrupted", null, interrupted);
            }
        }
    }

    private BuildStatus buildStatus(String templateId, String buildId, Duration timeout) {
        return new BuildStatus(
                http.get(
                        PlatformHttp.SANDBOX_PREFIX,
                        path(templateId) + "/builds/" + PlatformHttp.id(buildId) + "/status",
                        timeout));
    }

    private String path(String id) {
        return "/templates/" + PlatformHttp.id(id);
    }
}
