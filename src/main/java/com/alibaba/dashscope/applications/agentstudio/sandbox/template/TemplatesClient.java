package com.alibaba.dashscope.applications.agentstudio.sandbox.template;

import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxApiException;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxWaitTimeoutException;
import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** Personal template management; API route versions are encapsulated inside the facet. */
public final class TemplatesClient {
  private final PlatformHttp http;

  public TemplatesClient(PlatformHttp http) {
    this.http = Objects.requireNonNull(http, "http");
  }

  /** Query criteria for the first page of the template list. */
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

  /**
   * Build failures keep the full status and the server-side reason so callers can present the cause
   * accurately.
   */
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
      // FC templates use dsh; the deepseek-harness protocol of the managed Agent API stays
      // unchanged.
      String harnessType = image == OfficialImage.DEEPSEEK_HARNESS ? "dsh" : "openclaw";
      if (fields.has("harnessType") && !harnessType.equals(fields.path("harnessType").asText())) {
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
    // Finish the read-only resolution first; on legacy platforms or catalog misconfiguration, do
    // not submit a creation request that might pick the wrong image.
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

  /**
   * Queries a specific page, with page numbers starting at 1. The platform returns at most 100
   * items per page.
   */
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
    http.write("DELETE", PlatformHttp.SANDBOX_PREFIX, path(templateId), null, http.requestTimeout);
  }

  /**
   * Each HTTP request and poll interval together consume the total budget; the build request is
   * never re-sent.
   */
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
