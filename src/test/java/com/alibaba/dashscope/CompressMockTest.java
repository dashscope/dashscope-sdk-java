// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.types.common.JobStatus;
import com.alibaba.dashscope.types.finetunes.CompressJob;
import com.alibaba.dashscope.types.finetunes.CompressJobCreateParams;
import com.alibaba.dashscope.types.finetunes.CompressJobList;
import com.alibaba.dashscope.types.finetunes.CompressJobListParams;
import com.alibaba.dashscope.types.finetunes.CompressTemplate;
import com.alibaba.dashscope.types.finetunes.CompressTemplate.HyperParameter;
import com.alibaba.dashscope.types.finetunes.CompressTemplateList;
import com.alibaba.dashscope.types.finetunes.CompressTemplateList.CustomModel;
import com.alibaba.dashscope.types.finetunes.JobLogs;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer tests for compress() templates + jobs CRUD/pagination (spec §1.3/§2.x). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class CompressMockTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final String CATALOG =
      "{\"output\":{\"base_models\":[\"qwen-turbo\"],\"custom_models\":[{"
          + "\"model\":\"ft-1\",\"model_name\":\"my-ft\",\"base_model\":\"qwen-turbo\","
          + "\"templates\":[{\"template_id\":\"tpl-1\",\"template_name\":\"int8\","
          + "\"description\":\"8-bit quant\",\"compress_type\":\"quantization\","
          + "\"hyper_parameters\":[{\"name\":\"bits\",\"type\":\"string\","
          + "\"display_name\":\"Bits\",\"description\":\"width\",\"defaultValue\":\"8\","
          + "\"recommend_value\":\"8\",\"required\":true,\"support_values\":[\"4\",\"8\"]},"
          + "{\"name\":\"group_size\",\"type\":\"number\",\"data_range\":[\"32\",\"128\"],"
          + "\"step\":32}]}]}]},\"request_id\":\"r1\"}";

  private MockWebServer server;
  private DashScopeClient client;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  private static JsonNode bodyOf(RecordedRequest request) throws IOException {
    return MAPPER.readTree(request.getBody().readUtf8());
  }

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  @Test
  void createPostsRequiredAndOptionalFields() throws Exception {
    server.enqueue(
        okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"PENDING\"},\"request_id\":\"r1\"}"));
    CompressJob job =
        client
            .fineTunes()
            .compress()
            .jobs()
            .create(
                CompressJobCreateParams.builder()
                    .model("ft-1")
                    .templateId("tpl-1")
                    .jobName("name")
                    .jobDescription("desc")
                    .hyperParameters(Collections.singletonMap("bits", "8"))
                    .customCalibrationFileIds("file-1")
                    .outputModelSuffix("abc123")
                    .build());
    assertEquals("cj-1", job.getJobId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/fine-tunes/compress/jobs", request.getPath());
    JsonNode body = bodyOf(request);
    assertEquals("ft-1", body.get("model").asText());
    assertEquals("tpl-1", body.get("template_id").asText());
    assertEquals("name", body.get("job_name").asText());
    assertEquals("desc", body.get("job_description").asText());
    assertEquals("8", body.get("hyper_parameters").get("bits").asText());
    assertTrue(body.get("custom_calibration_file_ids").isArray());
    assertEquals("file-1", body.get("custom_calibration_file_ids").get(0).asText());
    assertEquals("abc123", body.get("output_model_suffix").asText());
  }

  @Test
  void createOmitsAbsentOptionals() throws Exception {
    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\"}}"));
    client
        .fineTunes()
        .compress()
        .jobs()
        .create(CompressJobCreateParams.builder().model("ft-1").templateId("tpl-1").build());
    JsonNode body = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    assertFalse(body.has("job_name"));
    assertFalse(body.has("job_description"));
    assertFalse(body.has("hyper_parameters"));
    assertFalse(body.has("custom_calibration_file_ids"));
    assertFalse(body.has("output_model_suffix"));
  }

  @Test
  void createDefaultsToZeroRetriesEvenWhenClientRetries() throws Exception {
    try (DashScopeClient retrying =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(2)
            .build()) {
      server.enqueue(new MockResponse().setResponseCode(500).setBody("{}"));
      assertThrows(
          DashScopeException.class,
          () ->
              retrying
                  .fineTunes()
                  .compress()
                  .jobs()
                  .create(CompressJobCreateParams.builder().model("m").templateId("t").build()));
      assertEquals(1, server.getRequestCount()); // no idempotency key: never auto-retry create
    }
  }

  @Test
  void createExplicitMaxRetriesIsHonored() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(500).setBody("{}"));
    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\"}}"));
    CompressJob job =
        client
            .fineTunes()
            .compress()
            .jobs()
            .create(
                CompressJobCreateParams.builder().model("m").templateId("t").build(),
                RequestOptions.builder().maxRetries(1).build());
    assertEquals("cj-1", job.getJobId());
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void getEncodesIdExactlyOnce() throws Exception {
    server.enqueue(okJson("{\"output\":{\"job_id\":\"ft/a b\",\"status\":\"RUNNING\"}}"));
    client.fineTunes().compress().jobs().get("ft/a b");
    assertEquals(
        "/fine-tunes/compress/jobs/ft%2Fa%20b", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void fetchAliasesGetForBothOverloads() throws Exception {
    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"RUNNING\"}}"));
    CompressJob first = client.fineTunes().compress().jobs().fetch("cj/1 a");
    assertEquals("cj-1", first.getJobId());
    assertEquals(
        "/fine-tunes/compress/jobs/cj%2F1%20a", server.takeRequest(5, TimeUnit.SECONDS).getPath());

    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-2\",\"status\":\"RUNNING\"}}"));
    CompressJob second = client.fineTunes().compress().jobs().fetch("cj/2 b", RequestOptions.NONE);
    assertEquals("cj-2", second.getJobId());
    assertEquals(
        "/fine-tunes/compress/jobs/cj%2F2%20b", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void jobParsesAllFieldsIncludingUsageAndError() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"job_id\":\"cj-2\",\"job_name\":\"n\","
                + "\"job_description\":\"d\",\"status\":\"FAILED\",\"model\":\"ft-1\","
                + "\"base_model\":\"qwen-turbo\",\"template_id\":\"tpl\",\"template_name\":\"int8\","
                + "\"template_description\":\"td\",\"training_type\":\"efficient_sft\","
                + "\"compress_type\":\"quantization\",\"hyper_parameters\":{\"bits\":\"8\"},"
                + "\"custom_calibration_file_ids\":[\"f1\"],\"quantized_output\":\"q-out\","
                + "\"create_time\":\"2026-12-01\",\"start_time\":\"2026-12-02\",\"end_time\":\"2026-12-03\","
                + "\"error\":{\"code\":\"InternalError\",\"message\":\"boom\"},\"group\":\"g\",\"usage\":1234},"
                + "\"request_id\":\"r2\"}"));
    CompressJob job = client.fineTunes().compress().jobs().get("cj-2");
    assertEquals("cj-2", job.getTaskId());
    assertEquals(Integer.valueOf(1234), job.getUsage()); // GPU seconds stay a bare Integer
    assertEquals("InternalError", job.getError().getCode());
    assertEquals("boom", job.getError().getMessage());
    assertEquals("q-out", job.getQuantizedOutput());
    assertEquals("2026-12-03", job.getEndTime());
    assertFalse(job.isFinished() && job.isSucceeded());
    assertTrue(job.isFinished());
  }

  @Test
  void listSendsAllFiltersAndParsesPage() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"jobs\":[{\"job_id\":\"j1\",\"status\":\"SUCCEEDED\"},"
                + "{\"job_id\":\"j2\",\"status\":\"FAILED\",\"code\":\"InternalError\",\"message\":\"boom\"}],"
                + "\"page_no\":2,\"page_size\":2,\"total\":5},\"request_id\":\"r3\"}"));
    CompressJobList page =
        client
            .fineTunes()
            .compress()
            .jobs()
            .list(
                CompressJobListParams.builder()
                    .pageNo(2)
                    .pageSize(2)
                    .status("FAILED")
                    .model("m")
                    .templateId("t")
                    .quantSpec("int8")
                    .quantMethod("gptq")
                    .startTime("s")
                    .endTime("e")
                    .jobName("n")
                    .jobId("j")
                    .searchKey("sk")
                    .selectKey("sel")
                    .sortBy("create_time")
                    .sortOrder("desc")
                    .build());
    assertEquals(5, page.getTotalCount());
    assertEquals(2, page.getJobs().size());
    assertTrue(page.getJobs().get(1).isError()); // per-job envelope, parent parity
    String path = server.takeRequest(5, TimeUnit.SECONDS).getPath();
    for (String kv :
        new String[] {
          "page_no=2",
          "page_size=2",
          "status=FAILED",
          "model=m",
          "template_id=t",
          "quant_spec=int8",
          "quant_method=gptq",
          "start_time=s",
          "end_time=e",
          "job_name=n",
          "job_id=j",
          "search_key=sk",
          "select_key=sel",
          "sort_by=create_time",
          "sort_order=desc"
        }) {
      assertTrue(path.contains(kv), path + " missing " + kv);
    }
  }

  @Test
  void listTotalFallsBackToJobsSizeWhenAbsent() throws Exception {
    server.enqueue(okJson("{\"output\":{\"jobs\":[{\"job_id\":\"j1\"}]}}"));
    CompressJobList page = client.fineTunes().compress().jobs().list();
    assertEquals(1, page.getTotalCount());
    assertTrue(page.isTotalUnknown());
    assertEquals(1, page.getPageNo());
    assertEquals(10, page.getPageSize());
  }

  @Test
  void listNonArrayJobsReadsEmpty() throws Exception {
    server.enqueue(okJson("{\"output\":{\"jobs\":\"oops\",\"total\":7}}"));
    CompressJobList page = client.fineTunes().compress().jobs().list();
    assertTrue(page.getJobs().isEmpty());
    assertEquals(7, page.getTotalCount());
  }

  @Test
  void listPaginationWalksPagesPreservingFilters() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"jobs\":[{\"job_id\":\"j1\"}],\"page_no\":1,\"page_size\":1,\"total\":2}}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"jobs\":[{\"job_id\":\"j2\"}],\"page_no\":2,\"page_size\":1,\"total\":2}}"));
    CompressJobList first =
        client
            .fineTunes()
            .compress()
            .jobs()
            .list(
                CompressJobListParams.builder().pageNo(1).pageSize(1).status("SUCCEEDED").build());
    List<String> ids = new ArrayList<>();
    for (CompressJobList p : first.iterPages()) {
      for (CompressJob j : p.getJobs()) {
        ids.add(j.getJobId());
      }
    }
    assertEquals(Arrays.asList("j1", "j2"), ids);
    server.takeRequest(5, TimeUnit.SECONDS);
    String second = server.takeRequest(5, TimeUnit.SECONDS).getPath();
    assertTrue(second.contains("page_no=2"));
    assertTrue(second.contains("status=SUCCEEDED"));
  }

  @Test
  void logsUsesSingularLineAndEchoesRawJobId() throws Exception {
    server.enqueue(okJson("{\"output\":{\"logs\":\"line1\\nline2\"},\"request_id\":\"r4\"}"));
    JobLogs logs = client.fineTunes().compress().jobs().logs("ft/a");
    assertEquals("ft/a", logs.getJobId()); // raw id, not ft%2Fa
    assertEquals("line1\nline2", logs.getContent());
    assertEquals(
        "/fine-tunes/compress/jobs/ft%2Fa/logs?offset=0&line=100",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void logsEmptyStringFallback() throws Exception {
    server.enqueue(okJson("{\"output\":{}}"));
    assertEquals("", client.fineTunes().compress().jobs().logs("cj-1", 5, 20).getContent());
    assertEquals(
        "/fine-tunes/compress/jobs/cj-1/logs?offset=5&line=20",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void cancelPostsNoBodyAndParsesJobStatus() throws Exception {
    server.enqueue(okJson("{\"output\":{\"status\":\"CANCELED\"}}"));
    JobStatus status = client.fineTunes().compress().jobs().cancel("cj-1");
    assertEquals("CANCELED", status.getStatus());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/fine-tunes/compress/jobs/cj-1/cancel", request.getPath());
    assertEquals(0, request.getBodySize());
  }

  @Test
  void deleteParsesJobStatus() throws Exception {
    server.enqueue(okJson("{\"output\":{\"status\":\"DELETED\"}}"));
    assertEquals("DELETED", client.fineTunes().compress().jobs().delete("cj-1").getStatus());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("DELETE", request.getMethod());
    assertEquals("/fine-tunes/compress/jobs/cj-1", request.getPath());
  }

  @Test
  void relativeDeleteIdsRejectedBeforeIo() {
    server.enqueue(okJson("{\"output\":{\"status\":\"DELETED\"}}"));
    server.enqueue(okJson("{\"output\":{\"status\":\"DELETED\"}}"));

    assertThrows(
        IllegalArgumentException.class, () -> client.fineTunes().compress().jobs().delete("."));
    assertThrows(
        IllegalArgumentException.class, () -> client.fineTunes().compress().jobs().delete(".."));

    assertEquals(0, server.getRequestCount());
  }

  // Captured from the live service (2026-12-09): cancel/delete answer with a bare-string
  // output instead of the documented {"status": ...} object.
  private static final String LIVE_STATUS_RECEIPT =
      "{\"request_id\":\"e2d11324-3da1-90b0-b7c0-34a17996e49d\",\"output\":\"success\"}";

  @Test
  void cancelAcceptsLiveBareStringReceipt() throws Exception {
    server.enqueue(okJson(LIVE_STATUS_RECEIPT));
    JobStatus status = client.fineTunes().compress().jobs().cancel("cj-1");
    assertEquals("success", status.getStatus());
    assertEquals("e2d11324-3da1-90b0-b7c0-34a17996e49d", status.getRequestId());
  }

  @Test
  void deleteAcceptsLiveBareStringReceipt() throws Exception {
    server.enqueue(okJson(LIVE_STATUS_RECEIPT));
    JobStatus status = client.fineTunes().compress().jobs().delete("cj-1");
    assertEquals("success", status.getStatus());
    assertEquals("e2d11324-3da1-90b0-b7c0-34a17996e49d", status.getRequestId());
  }

  @Test
  void businessErrorEnvelopeWhenRaiseOnErrorFalse() throws Exception {
    try (DashScopeClient compat =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      server.enqueue(
          okJson("{\"code\":\"InvalidParameter\",\"message\":\"bad\",\"request_id\":\"r5\"}"));
      CompressJob job = compat.fineTunes().compress().jobs().get("cj-1");
      assertTrue(job.isError());
      assertEquals("InvalidParameter", job.getCode());
      server.enqueue(okJson("{\"code\":\"NotFound\",\"message\":\"gone\"}"));
      JobStatus status = compat.fineTunes().compress().jobs().cancel("cj-1");
      assertTrue(status.isError());
    }
  }

  @Test
  void templatesParsesNestedCatalog() throws Exception {
    server.enqueue(okJson(CATALOG));
    CompressTemplateList catalog = client.fineTunes().compress().templates().list();
    assertEquals(Collections.singletonList("qwen-turbo"), catalog.getBaseModels());
    assertEquals(1, catalog.getCustomModels().size());
    CustomModel m = catalog.getCustomModels().get(0);
    assertEquals("ft-1", m.getModel());
    assertEquals("my-ft", m.getModelName());
    assertEquals("qwen-turbo", m.getBaseModel());
    CompressTemplate t = m.getTemplates().get(0);
    assertEquals("tpl-1", t.getTemplateId());
    // Wire field is description, NOT template_description.
    assertEquals("8-bit quant", t.getDescription());
    HyperParameter bits = t.getHyperParameters().get(0);
    // defaultValue is camelCase on the wire amid snake_case siblings.
    assertEquals("8", bits.getDefaultValue());
    assertEquals("8", bits.getRecommendValue());
    assertEquals(Boolean.TRUE, bits.getRequired());
    assertEquals(Arrays.asList("4", "8"), bits.getSupportValues());
    HyperParameter gs = t.getHyperParameters().get(1);
    assertEquals(Arrays.asList("32", "128"), gs.getDataRange());
    assertEquals(Integer.valueOf(32), gs.getStep());
    // templates() flattens across custom models.
    assertEquals(1, catalog.getTemplates().size());
    assertEquals("r1", catalog.getRequestId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/fine-tunes/compress/templates", request.getPath());
    assertTrue(request.getHeader("x-dashscope-sdk-client").contains("finetune"));
  }

  @Test
  void templatesQueryOnlyNonNullModelAndLang() throws Exception {
    server.enqueue(okJson(CATALOG));
    client.fineTunes().compress().templates().list("ft-1", null);
    assertEquals(
        "/fine-tunes/compress/templates?model=ft-1",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
    server.enqueue(okJson(CATALOG));
    client.fineTunes().compress().templates().list(null, "zh-CN");
    assertEquals(
        "/fine-tunes/compress/templates?lang=zh-CN",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void templatesNonListFieldsReadAsEmpty() throws Exception {
    server.enqueue(okJson("{\"output\":{\"base_models\":\"oops\",\"custom_models\":42}}"));
    CompressTemplateList catalog = client.fineTunes().compress().templates().list();
    assertTrue(catalog.getBaseModels().isEmpty());
    assertTrue(catalog.getCustomModels().isEmpty());
    assertTrue(catalog.getTemplates().isEmpty());
  }
}
