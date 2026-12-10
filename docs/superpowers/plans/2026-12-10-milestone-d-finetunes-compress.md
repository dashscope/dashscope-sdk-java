# 里程碑 D：fineTunes().compress() 实施计划

> **给执行计划的 agent：** 必需子技能：使用 superpowers:subagent-driven-development（推荐）或 superpowers:executing-plans 逐任务实施本计划。步骤使用复选框（`- [ ]`）语法跟踪进度。

**目标：** 在 `client.fineTunes().compress()` 下新增模型压缩（量化）任务面 —— 模板目录 + 任务 create/get/list/cancel/delete/logs/wait，同步 + 异步孪生接口。

**架构：** REST 资源嵌套在 `/api/v1/fine-tunes/compress` 下，镜像父级 `FineTunesService`（原生信封、`HttpTransport.execute*`、MODULE 标签 `finetune`）。wait 复用 FineTunes 的 1s×2→8s 轮询循环；异步 wait 复用 Batches 的调度器延时 CompletableFuture 链。offset 分页复用 `CatalogPage` 的 bindPagination 回调。

**技术栈：** Java 8、Jackson（`JsonSupport` 中的字段可见性 mapper）、OkHttp + MockWebServer、JUnit 5 + junit-pioneer、google-java-format 1.16.0。

**规格：** 钉钉文档《里程碑 D：Java SDK设计（模型压缩（fineTunes.compress））》（节点 `ZX6GRezwJlzeYoPLFjZyjjdqWdqbropQ`，本地副本 `/tmp/milestone-d.md`）；Python 参照实现 `target/python-ref/fine_tunes_compress.py`（PR dashscope/dashscope-sdk-python#239，sha fa08a7a —— 已拉取）。

## 全局约束

- **绝不 commit/stage/merge。** 每个任务结束时变更保持未提交留在工作区（用户的长期规则；覆盖任何技能中的提交步骤）。基线：HEAD `46e0862`，分支 `dev/v3.1.0`，干净工作区。
- Java 8 源码级别；每文件一个公共顶层类；final 类 + 私有字段 + getter；响应类型继承 `ResponseBase`（`CompressError` 这类纯嵌套模型不继承）。
- 线上字段名通过 `@JsonProperty` 使用 snake_case，例外：`CompressHyperParameter.defaultValue`（线上为 camelCase）和 `CompressTemplate.description`（不是 `template_description`）。
- logs 查询参数为单数 **`line`**（Java 参数名保持 `lines`）；`JobLogs.jobId` 回显**原始**（未编码）id。
- 路径 id：先校验非空，再通过 `ResourceIds.encodePathId(id, "job_id")` **恰好一次**百分号编码；`wait` 校验后用原始 id 轮询（get 每次调用自行编码 —— 传入已编码 id 会导致二次编码）。
- 当调用方 `RequestOptions.getMaxRetries()` 为 null 时，`jobs.create` 默认 `maxRetries=0`（无幂等键；重试会产生重复计费任务）。调用方显式指定的值优先。其余操作继承客户端默认重试。
- 终态为大写 `SUCCEEDED/FAILED/CANCELED`（复用 `FineTune` 常量；不是 batch 的小写状态）。
- 不做地域/LoRA 硬校验，compress 不做 SSE，除新增 `compress()` 访问器外不改动既有 FineTunes 训练面或 `JobsService`。
- 格式化门禁：`bash .superpowers/sdd/2026-12-08-milestone-a-models-region/gjf.sh -i <files>` 之后 `--dry-run` 必须退出码 0（使用 Homebrew openjdk@17）。
- Surefire 陷阱（固定使用已弃用 provider）：按完整测试类运行 `-Dtest=ClassA,ClassB -DfailIfNoTests=false`；绝不使用 `Class#method` 选择器；不用 `@Nested` 测试类（会被静默跳过）；运行前 `touch` 已编辑的测试源文件；在 `target/surefire-reports/TEST-*.xml` 中核对每类 `tests="N"`。
- 测试环境注解（每个 MockWebServer 测试类都要复制）：
  对 `DASHSCOPE_WORKSPACE`、`DASHSCOPE_BASE_URL`、`DASHSCOPE_HTTP_BASE_URL`、`DASHSCOPE_REGION` 使用 `@ClearEnvironmentVariable`；`@SetEnvironmentVariable(key="DASHSCOPE_CONFIG", value="/nonexistent/dashscope-config.toml")` —— 全部加在扁平类上。
- 全量回归必须保持绿色：任务 6 运行 `mvn test` 并与任务 1 记录的基线数对比（预期 1221/0/0/3 + 新增测试）。

## 文件结构

新建（生产代码，15 个文件）：
- `src/main/java/com/alibaba/dashscope/types/finetunes/CompressError.java` —— 失败任务携带的 code/message 对。
- `src/main/java/com/alibaba/dashscope/types/finetunes/CompressJob.java` —— 单个压缩任务（ResponseBase）。
- `src/main/java/com/alibaba/dashscope/types/finetunes/CompressJobCreateParams.java` —— builder + 本地校验。
- `src/main/java/com/alibaba/dashscope/types/finetunes/CompressJobListParams.java` —— builder，分页 + 13 个过滤器，`toBuilder()`。
- `src/main/java/com/alibaba/dashscope/types/finetunes/CompressJobList.java` —— 继承 `CatalogPage<CompressJob, CompressJobList>`。
- `src/main/java/com/alibaba/dashscope/types/finetunes/CompressHyperParameter.java` —— 模板可调参数描述符。
- `src/main/java/com/alibaba/dashscope/types/finetunes/CompressTemplate.java` —— 单个模板。
- `src/main/java/com/alibaba/dashscope/types/finetunes/CompressCustomModel.java` —— 可量化模型及其模板。
- `src/main/java/com/alibaba/dashscope/types/finetunes/CompressTemplateList.java` —— 目录（ResponseBase）+ `templates()` 扁平化。
- `src/main/java/com/alibaba/dashscope/resources/finetunes/CompressTemplatesService.java`
- `src/main/java/com/alibaba/dashscope/resources/finetunes/CompressJobsService.java`
- `src/main/java/com/alibaba/dashscope/resources/finetunes/CompressService.java` —— 容器：`templates()` + `jobs()`。
- `src/main/java/com/alibaba/dashscope/resources/finetunes/CompressTemplatesAsyncService.java`
- `src/main/java/com/alibaba/dashscope/resources/finetunes/CompressJobsAsyncService.java`
- `src/main/java/com/alibaba/dashscope/resources/finetunes/CompressAsyncService.java` —— 容器 + `close()`。

修改（生产代码，3 个文件）：
- `FineTunesService.java` —— 新增 `compress()` 访问器（急初始化 final 字段）。
- `FineTunesAsyncService.java` —— 3 参构造器（scheduler）、`compress()`、`close()`。
- `DashScopeAsyncClient.java` —— 向 FineTunesAsyncService 传入 `batchWaitScheduler`；`close()` 调用 `fineTunes.close()`。

新建（测试，4 个文件）：
- `src/test/java/com/alibaba/dashscope/types/finetunes/CompressParamsTest.java`
- `src/test/java/com/alibaba/dashscope/CompressTemplatesMockTest.java`
- `src/test/java/com/alibaba/dashscope/CompressMockTest.java`
- `src/test/java/com/alibaba/dashscope/resources/finetunes/CompressWaitMockTest.java`（同步 wait）
- `src/test/java/com/alibaba/dashscope/resources/finetunes/CompressAsyncMockTest.java`（异步孪生 + wait）

新建（示例，1 个文件）：`examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/finetunes/CompressJobLifecycle.java`

修改（文档，4 个文件）：`docs/zh/guides/files-finetunes.md`、`docs/en/guides/files-finetunes.md`、`docs/zh/release-notes.md`（## 未发布）、`docs/en/release-notes.md`（## Unreleased）。

---

### 任务 1：任务类型 + 参数 builder（校验矩阵）

**文件：**
- 新建：`types/finetunes/CompressError.java`, `CompressJob.java`, `CompressJobCreateParams.java`, `CompressJobListParams.java`（均在 `src/main/java/com/alibaba/dashscope/` 下）
- 测试：`src/test/java/com/alibaba/dashscope/types/finetunes/CompressParamsTest.java`

**接口：**
- 依赖：`ResponseBase`、`FineTune.SUCCEEDED/FAILED/CANCELED` 常量。
- 产出：`CompressJob` 的 getter：`getJobId/getJobName/getJobDescription/getStatus/getModel/getBaseModel/getTemplateId/getTemplateName/getTemplateDescription/getTrainingType/getCompressType/getHyperParameters/getCustomCalibrationFileIds/getQuantizedOutput/getCreateTime/getStartTime/getEndTime/getError/getGroup/getUsage` + `getTaskId()/isSucceeded()/isFinished()`；`CompressJobCreateParams.builder().model(String).templateId(String).jobName(String).jobDescription(String).hyperParameters(Map<String,Object>).customCalibrationFileIds(List<String>|String).outputModelSuffix(String).build()`；`CompressJobListParams.builder().pageNo(int).pageSize(int).status/model/templateId/quantSpec/quantMethod/startTime/endTime/jobName/jobId/searchKey/selectKey/sortBy/sortOrder(String).build()` + `toBuilder()` + getter（`getPageNo()/getPageSize()` 返回 int，过滤器返回 String 或 null）。

- [ ] **步骤 0：记录回归基线**

运行：`mvn test -q`（全量套件）。记录最终汇总中的 total/failures/errors/skipped（预期 1221/0/0/3）。任务 6 必须复现该数字加上新增测试。

- [ ] **步骤 1：编写失败测试** — `CompressParamsTest.java`：

```java
// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.finetunes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;

/** Local validation matrix for compress parameter builders (spec §2.2/§2.3). */
class CompressParamsTest {
  private static CompressJobCreateParams.Builder base() {
    return CompressJobCreateParams.builder().model("m").templateId("t");
  }

  @Test
  void createRequiresModelAndTemplateId() {
    assertThrows(IllegalArgumentException.class,
        () -> CompressJobCreateParams.builder().templateId("t").build());
    assertThrows(IllegalArgumentException.class,
        () -> CompressJobCreateParams.builder().model("m").build());
  }

  @Test
  void jobNameLengthBoundary() {
    String fifty = String.join("", Collections.nCopies(50, "a"));
    assertEquals(fifty, base().jobName(fifty).build().getJobName());
    assertThrows(IllegalArgumentException.class,
        () -> base().jobName(fifty + "a").build());
  }

  @Test
  void jobDescriptionLengthBoundary() {
    String twoHundred = String.join("", Collections.nCopies(200, "a"));
    assertEquals(twoHundred, base().jobDescription(twoHundred).build().getJobDescription());
    assertThrows(IllegalArgumentException.class,
        () -> base().jobDescription(twoHundred + "a").build());
  }

  @Test
  void suffixAcceptsLowercaseDigitsUpToEight() {
    assertEquals("abc123", base().outputModelSuffix("abc123").build().getOutputModelSuffix());
    base().outputModelSuffix("a").build();
    base().outputModelSuffix("12345678").build();
  }

  @Test
  void suffixRejectsEmptyNineUppercaseAndDash() {
    for (String bad : Arrays.asList("", "abcdefghi", "ABC", "ab-cd", "ab_cd")) {
      assertThrows(IllegalArgumentException.class,
          () -> base().outputModelSuffix(bad).build(), "suffix=" + bad);
    }
  }

  @Test
  void singleCalibrationIdIsWrappedIntoList() {
    CompressJobCreateParams p = base().customCalibrationFileIds("file-1").build();
    assertEquals(Collections.singletonList("file-1"), p.getCustomCalibrationFileIds());
  }

  @Test
  void listParamsDefaultsAndNullFilters() {
    CompressJobListParams p = CompressJobListParams.builder().build();
    assertEquals(1, p.getPageNo());
    assertEquals(10, p.getPageSize());
    assertNull(p.getStatus());
    assertNull(p.getSortOrder());
  }

  @Test
  void listParamsToBuilderCopiesEverything() {
    CompressJobListParams p = CompressJobListParams.builder()
        .pageNo(3).pageSize(20).status("RUNNING").model("m").templateId("t")
        .quantSpec("int8").quantMethod("gptq").startTime("s").endTime("e")
        .jobName("n").jobId("j").searchKey("sk").selectKey("sel")
        .sortBy("create_time").sortOrder("desc").build();
    CompressJobListParams copy = p.toBuilder().pageNo(4).build();
    assertEquals(4, copy.getPageNo());
    assertEquals(20, copy.getPageSize());
    assertEquals("gptq", copy.getQuantMethod());
    assertEquals("desc", copy.getSortOrder());
  }
}
```

- [ ] **步骤 2：运行验证 RED** — `mvn test -Dtest=CompressParamsTest -DfailIfNoTests=false` → 编译失败（类型缺失）。

- [ ] **步骤 3：实现四个类型。**

`CompressError`（纯 final 模型，Jackson 字段可见性负责（反）序列化）：

```java
// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.finetunes;

import com.fasterxml.jackson.annotation.JsonProperty;

/** The {@code error} object a failed compress job carries alongside the response envelope. */
public final class CompressError {
  @JsonProperty("code")
  private String code;

  @JsonProperty("message")
  private String message;

  public String getCode() { return code; }

  public String getMessage() { return message; }
}
```

`CompressJob` —— 继承 `ResponseBase`；常量复用父级的（`public static final String SUCCEEDED = FineTune.SUCCEEDED;` FAILED/CANCELED 同理）。字段（全部私有，`@JsonProperty` snake_case，getter 见接口清单）：

| Java 字段 | 线上字段名 | 类型 |
|---|---|---|
| jobId | job_id | String |
| jobName | job_name | String |
| jobDescription | job_description | String |
| status | status | String |
| model | model | String |
| baseModel | base_model | String |
| templateId | template_id | String |
| templateName | template_name | String |
| templateDescription | template_description | String |
| trainingType | training_type | String |
| compressType | compress_type | String |
| hyperParameters | hyper_parameters | Map<String, Object> |
| customCalibrationFileIds | custom_calibration_file_ids | List<String> |
| quantizedOutput | quantized_output | String |
| createTime | create_time | String |
| startTime | start_time | String |
| endTime | end_time | String |
| error | error | CompressError |
| group | group | String |
| usage | usage | Integer（GPU 秒数；仅 SUCCEEDED/CANCELED 有值 —— 不要执行 FineTunesSupport.normalizeUsage） |

便捷方法（javadoc：`Job` 对同一标识符的拼写是 `taskId`）：

```java
public String getTaskId() { return jobId; }

public boolean isSucceeded() { return SUCCEEDED.equals(status); }

/** Terminal: SUCCEEDED / FAILED / CANCELED (uppercase native Job statuses, not batch's). */
public boolean isFinished() {
  return SUCCEEDED.equals(status) || FAILED.equals(status) || CANCELED.equals(status);
}
```

`CompressJobCreateParams` —— 不可变，私有构造器接收 Builder，全部 7 个字段提供 getter。Builder 字段：`model/templateId/jobName/jobDescription/outputModelSuffix` String，`hyperParameters` Map<String,Object>，`customCalibrationFileIds` List<String>。两个重载：

```java
public Builder customCalibrationFileIds(List<String> ids) { this.customCalibrationFileIds = ids; return this; }

/** A single calibration file id is wrapped into a one-element list (Python parity). */
public Builder customCalibrationFileIds(String id) {
  this.customCalibrationFileIds = id == null ? null : Collections.singletonList(id);
  return this;
}

public CompressJobCreateParams build() {
  if (model == null || model.isEmpty()) {
    throw new IllegalArgumentException("model is required");
  }
  if (templateId == null || templateId.isEmpty()) {
    throw new IllegalArgumentException("template_id is required");
  }
  if (jobName != null && jobName.length() > 50) {
    throw new IllegalArgumentException("job_name must be at most 50 characters");
  }
  if (jobDescription != null && jobDescription.length() > 200) {
    throw new IllegalArgumentException("job_description must be at most 200 characters");
  }
  // The server names the quantized model {base}-{suffix}-{job_id}.
  if (outputModelSuffix != null && !outputModelSuffix.matches("[a-z0-9]{1,8}")) {
    throw new IllegalArgumentException("output_model_suffix must be 1-8 lowercase letters/digits");
  }
  return new CompressJobCreateParams(this);
}
```

`CompressJobListParams` —— 不可变；Builder 持有 `int pageNo = 1; int pageSize = 10;` 加 13 个可空 String 过滤器（`status, model, templateId, quantSpec, quantMethod, startTime, endTime, jobName, jobId, searchKey, selectKey, sortBy, sortOrder`），流式 setter，`build()` 不做任何值校验（由服务端裁决，规格 §2.3）。`toBuilder()` 复制全部 15 个字段。全部提供 getter。

- [ ] **步骤 4：运行验证 GREEN** — `touch` 测试文件，`mvn test -Dtest=CompressParamsTest -DfailIfNoTests=false`；检查 `target/surefire-reports/TEST-com.alibaba.dashscope.types.finetunes.CompressParamsTest.xml` 中 `tests="8"`。

- [ ] **步骤 5：格式化** — 对 5 个新文件执行 `bash .superpowers/sdd/2026-12-08-milestone-a-models-region/gjf.sh -i`，然后 `--dry-run` 退出码 0。保持未提交。

---

### 任务 2：模板目录类型 + CompressTemplatesService + 同步访问器

**文件：**
- 新建：`types/finetunes/CompressHyperParameter.java`, `CompressTemplate.java`, `CompressCustomModel.java`, `CompressTemplateList.java`; `resources/finetunes/CompressTemplatesService.java`, `CompressService.java`
- 修改：`resources/finetunes/FineTunesService.java`（新增 compress 字段 + 访问器）
- 测试：`src/test/java/com/alibaba/dashscope/CompressTemplatesMockTest.java`

**接口：**
- 依赖：`HttpTransport.executeGet(path, (Map<String,String>) null | query, MODULE, options)`, `JsonSupport.flattenEnvelope/mapper`, `ResponseBase.fillEnvelope`.
- 产出：`client.fineTunes().compress()` → `CompressService`；`compress().templates()` → `CompressTemplatesService`，提供 `list()`、`list(String model, String lang)`、`list(String model, String lang, RequestOptions options)` → `CompressTemplateList`（`getBaseModels()` List<String>、`getCustomModels()` List<CompressCustomModel>、`getTemplates()` 扁平化 List<CompressTemplate>）。`CompressService.jobs()` 在任务 3 中加入。

- [ ] **步骤 1：编写失败测试** — `CompressTemplatesMockTest.java`（包 `com.alibaba.dashscope`，环境注解见全局约束，setUp/tearDown/okJson/bodyOf 辅助方法复制自 `FineTunesMockTest`）：

```java
/** MockWebServer tests for compress().templates() (spec §1.3/§2.1). */
class CompressTemplatesMockTest {
  // ... server/client/setUp/tearDown/okJson identical to FineTunesMockTest ...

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

  @Test
  void templatesParsesNestedCatalog() throws Exception {
    server.enqueue(okJson(CATALOG));
    CompressTemplateList catalog = client.fineTunes().compress().templates().list();
    assertEquals(Collections.singletonList("qwen-turbo"), catalog.getBaseModels());
    assertEquals(1, catalog.getCustomModels().size());
    CompressCustomModel m = catalog.getCustomModels().get(0);
    assertEquals("ft-1", m.getModel());
    assertEquals("my-ft", m.getModelName());
    assertEquals("qwen-turbo", m.getBaseModel());
    CompressTemplate t = m.getTemplates().get(0);
    assertEquals("tpl-1", t.getTemplateId());
    // Wire field is description, NOT template_description.
    assertEquals("8-bit quant", t.getDescription());
    CompressHyperParameter bits = t.getHyperParameters().get(0);
    // defaultValue is camelCase on the wire amid snake_case siblings.
    assertEquals("8", bits.getDefaultValue());
    assertEquals("8", bits.getRecommendValue());
    assertEquals(Boolean.TRUE, bits.getRequired());
    assertEquals(Arrays.asList("4", "8"), bits.getSupportValues());
    CompressHyperParameter gs = t.getHyperParameters().get(1);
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
    assertEquals("/fine-tunes/compress/templates?model=ft-1",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
    server.enqueue(okJson(CATALOG));
    client.fineTunes().compress().templates().list(null, "zh-CN");
    assertEquals("/fine-tunes/compress/templates?lang=zh-CN",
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
```

- [ ] **步骤 2：运行验证 RED** — `mvn test -Dtest=CompressTemplatesMockTest -DfailIfNoTests=false` → 编译失败。

- [ ] **步骤 3：实现。**

`CompressHyperParameter` 字段：`name/type/displayName(display_name)/description/defaultValue(defaultValue —— 线上 camelCase)/recommendValue(recommend_value)` String；`required` Boolean；`supportValues(support_values)/dataRange(data_range)` List<String>；`step` Integer。仅 getter。

`CompressTemplate` 字段：`templateId(template_id)/templateName(template_name)/description(description)/compressType(compress_type)` String；`hyperParameters(hyper_parameters)` List<CompressHyperParameter>。仅 getter。

`CompressCustomModel` 字段：`model/modelName(model_name)/baseModel(base_model)` String；`templates` List<CompressTemplate>。仅 getter。

`CompressTemplateList` 继承 ResponseBase；字段 `baseModels(base_models)` List<String>、`customModels(custom_models)` List<CompressCustomModel>；getter 在 null 时返回空列表；另加：

```java
/** Every template across all custom models, flattened for convenience. */
public List<CompressTemplate> getTemplates() {
  List<CompressTemplate> out = new ArrayList<>();
  for (CompressCustomModel m : getCustomModels()) {
    if (m.getTemplates() != null) {
      out.addAll(m.getTemplates());
    }
  }
  return out;
}
```

`CompressTemplatesService`:

```java
// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.finetunes.CompressCustomModel;
import com.alibaba.dashscope.types.finetunes.CompressTemplateList;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code compress().templates()} — the quantization catalog (not paginated, spec §1.3). */
public final class CompressTemplatesService {
  static final String BASE_PATH = "/fine-tunes/compress";
  static final String MODULE = "finetune";

  private final HttpTransport transport;

  public CompressTemplatesService(HttpTransport transport) {
    this.transport = transport;
  }

  public CompressTemplateList list() {
    return list(null, null, RequestOptions.NONE);
  }

  public CompressTemplateList list(String model, String lang) {
    return list(model, lang, RequestOptions.NONE);
  }

  public CompressTemplateList list(String model, String lang, RequestOptions options) {
    Map<String, String> query = new LinkedHashMap<>();
    if (model != null) {
      query.put("model", model);
    }
    if (lang != null) {
      query.put("lang", lang);
    }
    ResponseEnvelope envelope =
        transport.executeGet(BASE_PATH + "/templates", query, MODULE, options);
    ObjectNode flat = JsonSupport.flattenEnvelope(envelope.getBody());
    CompressTemplateList result = new CompressTemplateList();
    // Non-list wire values read as empty (Python _parse_templates parity).
    result.setBaseModels(stringList(flat.get("base_models")));
    result.setCustomModels(modelList(flat.get("custom_models")));
    CompressSupport.fillFromFlat(result, flat, envelope);
    return result;
  }
  // stringList/modelList: null-or-non-array → empty list; else mapper.convertValue per element.
}
```

注意：`CompressTemplateList` 需要包私有 setter `setBaseModels/setCustomModels`（字段保持私有；Jackson 通过字段反序列化，服务通过 setter 装配），或者接收两个列表的公共构造器 —— 选构造器形式：`public CompressTemplateList(List<String> baseModels, List<CompressCustomModel> customModels)`，存储不可变副本（null → 空）。服务中使用构造器；去掉上面代码片段中的 setter。

新建 `CompressSupport.java`（同包下的包私有 final 类），承载两个 compress 服务共用的辅助方法（镜像 `FineTunesSupport`）：

```java
// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Envelope wiring shared by the compress services (FineTunesService.fillFromFlat parity). */
final class CompressSupport {
  private CompressSupport() {}

  static void fillFromFlat(ResponseBase result, ObjectNode flat, ResponseEnvelope envelope) {
    String requestId = textOrNull(flat.get("request_id"));
    if (requestId == null) {
      requestId = JsonSupport.requestId(null, envelope.getHeaders());
    }
    result.fillEnvelope(requestId, envelope.getStatusCode(),
        textOrNull(flat.get("code")), textOrNull(flat.get("message")), envelope.getHeaders());
  }

  static String textOrNull(JsonNode node) {
    return node != null && node.isTextual() ? node.asText() : null;
  }

  static int intOr(JsonNode node, int fallback) {
    return node != null && node.isNumber() ? node.asInt() : fallback;
  }
}
```

（`CompressSupport` 是第 16 个生产文件 —— 把它计入文件结构的数量。）

`CompressService`（jobs() 在任务 3 加入；现在只构造 templates，任务 3 再加 jobs 字段/访问器）：

```java
// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import com.alibaba.dashscope.transport.HttpTransport;

/** {@code fineTunes().compress()} — model compression (quantization) sub-resources. */
public final class CompressService {
  private final CompressTemplatesService templates;

  public CompressService(HttpTransport transport) {
    this.templates = new CompressTemplatesService(transport);
  }

  public CompressTemplatesService templates() {
    return templates;
  }
}
```

`FineTunesService`：新增 `private final CompressService compress;`，在构造器中初始化 `this.compress = new CompressService(transport);`，并添加：

```java
/** Model compression (quantization) jobs nested under fine-tunes (Milestone D). */
public CompressService compress() {
  return compress;
}
```

- [ ] **步骤 4：运行验证 GREEN** — touch 测试，`mvn test -Dtest=CompressTemplatesMockTest,CompressParamsTest,FineTunesMockTest -DfailIfNoTests=false`；XML 计数 3/8/不变。FineTunesMockTest 必须保持绿色（仅新增访问器的改动）。

- [ ] **步骤 5：格式化** — 对所有触及文件 gjf -i + --dry-run。保持未提交。

---

### 任务 3：CompressJobsService CRUD + CompressJobList + 分页

**文件：**
- 新建：`types/finetunes/CompressJobList.java`; `resources/finetunes/CompressJobsService.java`（仅 CRUD；wait 在任务 4 加入）
- 修改：`resources/finetunes/CompressService.java`（新增 jobs 字段 + 访问器）
- 测试：`src/test/java/com/alibaba/dashscope/CompressMockTest.java`

**接口：**
- 依赖：任务 1 的参数/类型、`CompressSupport`、`ResourceIds.encodePathId`、`CatalogPage.bindPagination/markTotalUnknown`、`JobStatus`、`JobLogs(jobId, content)`。
- 产出：`compress().jobs()` → `CompressJobsService`，提供 `create(CompressJobCreateParams[, RequestOptions])` → CompressJob; `get(String[, RequestOptions])` → CompressJob; `list([CompressJobListParams[, RequestOptions]])` → CompressJobList; `cancel(String[, RequestOptions])`/`delete(String[, RequestOptions])` → JobStatus; `logs(String[, int offset, int lines[, RequestOptions]])` → JobLogs. 包私有构造器 `CompressJobsService(HttpTransport, long initialPollMs, long maxPollMs)`、`boolean raiseOnError()`、`Duration defaultTimeout()`（任务 4/5 依赖这些）。

- [ ] **步骤 1：编写失败测试** — `CompressMockTest.java`（包 `com.alibaba.dashscope`，脚手架同 FineTunesMockTest；setUp 中客户端以 `.maxRetries(0)` 构建）。测试（每个都写成真实方法；JSON 体内联）：

```java
@Test
void createPostsRequiredAndOptionalFields() throws Exception {
  server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"PENDING\"},\"request_id\":\"r1\"}"));
  CompressJob job = client.fineTunes().compress().jobs().create(
      CompressJobCreateParams.builder().model("ft-1").templateId("tpl-1")
          .jobName("name").jobDescription("desc")
          .hyperParameters(Collections.singletonMap("bits", "8"))
          .customCalibrationFileIds("file-1").outputModelSuffix("abc123").build());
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
  client.fineTunes().compress().jobs().create(
      CompressJobCreateParams.builder().model("ft-1").templateId("tpl-1").build());
  JsonNode body = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
  assertFalse(body.has("job_name"));
  assertFalse(body.has("job_description"));
  assertFalse(body.has("hyper_parameters"));
  assertFalse(body.has("custom_calibration_file_ids"));
  assertFalse(body.has("output_model_suffix"));
}

@Test
void createDefaultsToZeroRetriesEvenWhenClientRetries() throws Exception {
  try (DashScopeClient retrying = DashScopeClient.builder().apiKey("test-key")
      .baseUrl(server.url("/").toString()).maxRetries(2).build()) {
    server.enqueue(new MockResponse().setResponseCode(500).setBody("{}"));
    assertThrows(DashScopeException.class, () -> retrying.fineTunes().compress().jobs()
        .create(CompressJobCreateParams.builder().model("m").templateId("t").build()));
    assertEquals(1, server.getRequestCount()); // no idempotency key: never auto-retry create
  }
}

@Test
void createExplicitMaxRetriesIsHonored() throws Exception {
  server.enqueue(new MockResponse().setResponseCode(500).setBody("{}"));
  server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\"}}"));
  CompressJob job = client.fineTunes().compress().jobs().create(
      CompressJobCreateParams.builder().model("m").templateId("t").build(),
      RequestOptions.builder().maxRetries(1).build());
  assertEquals("cj-1", job.getJobId());
  assertEquals(2, server.getRequestCount());
}

@Test
void getEncodesIdExactlyOnce() throws Exception {
  server.enqueue(okJson("{\"output\":{\"job_id\":\"ft/a b\",\"status\":\"RUNNING\"}}"));
  client.fineTunes().compress().jobs().get("ft/a b");
  assertEquals("/fine-tunes/compress/jobs/ft%2Fa%20b",
      server.takeRequest(5, TimeUnit.SECONDS).getPath());
}

@Test
void jobParsesAllFieldsIncludingUsageAndError() throws Exception {
  server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-2\",\"job_name\":\"n\","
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
  server.enqueue(okJson("{\"output\":{\"jobs\":[{\"job_id\":\"j1\",\"status\":\"SUCCEEDED\"},"
      + "{\"job_id\":\"j2\",\"status\":\"FAILED\",\"code\":\"InternalError\",\"message\":\"boom\"}],"
      + "\"page_no\":2,\"page_size\":2,\"total\":5},\"request_id\":\"r3\"}"));
  CompressJobList page = client.fineTunes().compress().jobs().list(
      CompressJobListParams.builder().pageNo(2).pageSize(2).status("FAILED").model("m")
          .templateId("t").quantSpec("int8").quantMethod("gptq").startTime("s").endTime("e")
          .jobName("n").jobId("j").searchKey("sk").selectKey("sel")
          .sortBy("create_time").sortOrder("desc").build());
  assertEquals(5, page.getTotalCount());
  assertEquals(2, page.getJobs().size());
  assertTrue(page.getJobs().get(1).isError()); // per-job envelope, parent parity
  String path = server.takeRequest(5, TimeUnit.SECONDS).getPath();
  for (String kv : new String[] {"page_no=2", "page_size=2", "status=FAILED", "model=m",
      "template_id=t", "quant_spec=int8", "quant_method=gptq", "start_time=s", "end_time=e",
      "job_name=n", "job_id=j", "search_key=sk", "select_key=sel",
      "sort_by=create_time", "sort_order=desc"}) {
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
  server.enqueue(okJson("{\"output\":{\"jobs\":[{\"job_id\":\"j1\"}],\"page_no\":1,\"page_size\":1,\"total\":2}}"));
  server.enqueue(okJson("{\"output\":{\"jobs\":[{\"job_id\":\"j2\"}],\"page_no\":2,\"page_size\":1,\"total\":2}}"));
  CompressJobList first = client.fineTunes().compress().jobs().list(
      CompressJobListParams.builder().pageNo(1).pageSize(1).status("SUCCEEDED").build());
  List<String> ids = new ArrayList<>();
  for (CompressJobList p : first.iterPages()) {
    for (CompressJob j : p.getJobs()) { ids.add(j.getJobId()); }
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
  assertEquals("/fine-tunes/compress/jobs/ft%2Fa/logs?offset=0&line=100",
      server.takeRequest(5, TimeUnit.SECONDS).getPath());
}

@Test
void logsEmptyStringFallback() throws Exception {
  server.enqueue(okJson("{\"output\":{}}"));
  assertEquals("", client.fineTunes().compress().jobs().logs("cj-1", 5, 20).getContent());
  assertEquals("/fine-tunes/compress/jobs/cj-1/logs?offset=5&line=20",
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
void businessErrorEnvelopeWhenRaiseOnErrorFalse() throws Exception {
  try (DashScopeClient compat = DashScopeClient.builder().apiKey("test-key")
      .baseUrl(server.url("/").toString()).maxRetries(0).raiseOnError(false).build()) {
    server.enqueue(okJson("{\"code\":\"InvalidParameter\",\"message\":\"bad\",\"request_id\":\"r5\"}"));
    CompressJob job = compat.fineTunes().compress().jobs().get("cj-1");
    assertTrue(job.isError());
    assertEquals("InvalidParameter", job.getCode());
    server.enqueue(okJson("{\"code\":\"NotFound\",\"message\":\"gone\"}"));
    JobStatus status = compat.fineTunes().compress().jobs().cancel("cj-1");
    assertTrue(status.isError());
  }
}
```

（导入：`CompressJob/CompressJobCreateParams/CompressJobList/CompressJobListParams/JobLogs/JobStatus`、`DashScopeException`、`RequestOptions`、MockWebServer 三件套、junit-pioneer 注解、`java.util.*`。）

- [ ] **步骤 2：运行验证 RED** — `mvn test -Dtest=CompressMockTest -DfailIfNoTests=false` → 编译失败。

- [ ] **步骤 3：实现。**

`CompressJobList`：

```java
// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.finetunes;

import com.alibaba.dashscope.types.models.CatalogPage;
import java.util.Collections;
import java.util.List;

/** One page of compression jobs; cross pages via {@code iterPages()} / {@code nextPage()}. */
public final class CompressJobList extends CatalogPage<CompressJob, CompressJobList> {
  private final List<CompressJob> jobs;

  public CompressJobList(int pageNo, int pageSize, int totalCount, List<CompressJob> jobs) {
    super(pageNo, pageSize, totalCount);
    this.jobs = jobs == null ? Collections.emptyList() : Collections.unmodifiableList(jobs);
  }

  public List<CompressJob> getJobs() {
    return jobs;
  }

  @Override
  public List<CompressJob> getItems() {
    return jobs;
  }
}
```

`CompressJobsService`（CRUD 部分；常量 `BASE_PATH = "/fine-tunes/compress"`、`MODULE = "finetune"` —— 或引用同包的 `CompressTemplatesService.BASE_PATH`）：

```java
public final class CompressJobsService {
  static final String BASE_PATH = "/fine-tunes/compress";
  static final String MODULE = "finetune";

  private final HttpTransport transport;
  private final long initialPollMs;
  private final long maxPollMs;

  public CompressJobsService(HttpTransport transport) {
    this(transport, 1000, 8000);
  }

  CompressJobsService(HttpTransport transport, long initialPollMs, long maxPollMs) {
    this.transport = transport;
    this.initialPollMs = initialPollMs;
    this.maxPollMs = maxPollMs;
  }

  boolean raiseOnError() { return transport.config().isRaiseOnError(); }

  Duration defaultTimeout() { return transport.config().getTimeout(); }

  public CompressJob create(CompressJobCreateParams params) { return create(params, RequestOptions.NONE); }

  public CompressJob create(CompressJobCreateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    // No idempotency key on the wire: a retried create could spawn a duplicate billed job,
    // so the default is zero retries; an explicit caller maxRetries owns that risk (spec §2.2).
    if (opts.getMaxRetries() == null) {
      opts = opts.toBuilder().maxRetries(0).build();
    }
    return toJob(transport.execute(BASE_PATH + "/jobs", buildBody(params), MODULE, opts));
  }

  public CompressJob get(String jobId) { return get(jobId, RequestOptions.NONE); }

  public CompressJob get(String jobId, RequestOptions options) {
    String id = ResourceIds.encodePathId(jobId, "job_id");
    return toJob(transport.executeGet(BASE_PATH + "/jobs/" + id,
        (Map<String, String>) null, MODULE, options));
  }

  public CompressJobList list() { return list(CompressJobListParams.builder().build(), RequestOptions.NONE); }

  public CompressJobList list(CompressJobListParams params) { return list(params, RequestOptions.NONE); }

  public CompressJobList list(CompressJobListParams params, RequestOptions options) {
    CompressJobListParams p = params == null ? CompressJobListParams.builder().build() : params;
    ResponseEnvelope envelope = transport.executeGet(BASE_PATH + "/jobs", listQuery(p), MODULE, options);
    ObjectNode flat = JsonSupport.flattenEnvelope(envelope.getBody());
    List<CompressJob> jobs = new ArrayList<>();
    JsonNode jobsNode = flat.get("jobs");
    if (jobsNode != null && jobsNode.isArray()) {
      for (JsonNode item : jobsNode) {
        CompressJob job = JsonSupport.mapper().convertValue(item, CompressJob.class);
        // Per-job failure code/message fill the item's own envelope (parent list parity).
        job.fillEnvelope(CompressSupport.textOrNull(item.get("request_id")),
            envelope.getStatusCode(), CompressSupport.textOrNull(item.get("code")),
            CompressSupport.textOrNull(item.get("message")), envelope.getHeaders());
        jobs.add(job);
      }
    }
    JsonNode total = flat.get("total");
    CompressJobList result = new CompressJobList(
        CompressSupport.intOr(flat.get("page_no"), 1),
        CompressSupport.intOr(flat.get("page_size"), 10),
        CompressSupport.intOr(total, jobs.size()), jobs);
    if (total == null || !total.isNumber()) {
      result.markTotalUnknown();
    }
    CompressSupport.fillFromFlat(result, flat, envelope);
    return result.bindPagination(
        (no, size) -> list(p.toBuilder().pageNo(no).pageSize(size).build(), options),
        p.getPageNo(), p.getPageSize());
  }

  public JobStatus cancel(String jobId) { return cancel(jobId, RequestOptions.NONE); }

  public JobStatus cancel(String jobId, RequestOptions options) {
    String id = ResourceIds.encodePathId(jobId, "job_id");
    return toStatus(transport.execute(BASE_PATH + "/jobs/" + id + "/cancel", null, MODULE, options));
  }

  public JobStatus delete(String jobId) { return delete(jobId, RequestOptions.NONE); }

  public JobStatus delete(String jobId, RequestOptions options) {
    String id = ResourceIds.encodePathId(jobId, "job_id");
    return toStatus(transport.executeDelete(BASE_PATH + "/jobs/" + id, MODULE, options));
  }

  public JobLogs logs(String jobId) { return logs(jobId, 0, 100, RequestOptions.NONE); }

  public JobLogs logs(String jobId, int offset, int lines) { return logs(jobId, offset, lines, RequestOptions.NONE); }

  public JobLogs logs(String jobId, int offset, int lines, RequestOptions options) {
    String id = ResourceIds.encodePathId(jobId, "job_id");
    Map<String, String> query = new LinkedHashMap<>();
    query.put("offset", String.valueOf(offset));
    // The wire parameter is singular "line" (Python parity).
    query.put("line", String.valueOf(lines));
    ResponseEnvelope envelope =
        transport.executeGet(BASE_PATH + "/jobs/" + id + "/logs", query, MODULE, options);
    ObjectNode flat = JsonSupport.flattenEnvelope(envelope.getBody());
    // Echo the RAW id, not the encoded path segment (Python 108229f parity).
    JobLogs result = new JobLogs(jobId, logsText(flat.get("logs")));
    CompressSupport.fillFromFlat(result, flat, envelope);
    return result;
  }

  private static Map<String, String> listQuery(CompressJobListParams p) {
    Map<String, String> query = new LinkedHashMap<>();
    query.put("page_no", String.valueOf(p.getPageNo()));
    query.put("page_size", String.valueOf(p.getPageSize()));
    putIfNotNull(query, "status", p.getStatus());
    putIfNotNull(query, "model", p.getModel());
    putIfNotNull(query, "template_id", p.getTemplateId());
    putIfNotNull(query, "quant_spec", p.getQuantSpec());
    putIfNotNull(query, "quant_method", p.getQuantMethod());
    putIfNotNull(query, "start_time", p.getStartTime());
    putIfNotNull(query, "end_time", p.getEndTime());
    putIfNotNull(query, "job_name", p.getJobName());
    putIfNotNull(query, "job_id", p.getJobId());
    putIfNotNull(query, "search_key", p.getSearchKey());
    putIfNotNull(query, "select_key", p.getSelectKey());
    putIfNotNull(query, "sort_by", p.getSortBy());
    putIfNotNull(query, "sort_order", p.getSortOrder());
    return query;
  }

  private static void putIfNotNull(Map<String, String> query, String key, String value) {
    if (value != null) { query.put(key, value); }
  }

  private static ObjectNode buildBody(CompressJobCreateParams params) {
    ObjectNode root = JsonSupport.mapper().createObjectNode();
    root.put("model", params.getModel());
    root.put("template_id", params.getTemplateId());
    if (params.getJobName() != null) { root.put("job_name", params.getJobName()); }
    if (params.getJobDescription() != null) { root.put("job_description", params.getJobDescription()); }
    if (params.getHyperParameters() != null) {
      root.set("hyper_parameters", JsonSupport.mapper().valueToTree(params.getHyperParameters()));
    }
    if (params.getCustomCalibrationFileIds() != null) {
      root.putPOJO("custom_calibration_file_ids", params.getCustomCalibrationFileIds());
    }
    if (params.getOutputModelSuffix() != null) { root.put("output_model_suffix", params.getOutputModelSuffix()); }
    return root;
  }

  private static CompressJob toJob(ResponseEnvelope envelope) {
    ObjectNode flat = JsonSupport.flattenEnvelope(envelope.getBody());
    CompressJob job = JsonSupport.mapper().convertValue(flat, CompressJob.class);
    CompressSupport.fillFromFlat(job, flat, envelope);
    return job;
  }

  private static JobStatus toStatus(ResponseEnvelope envelope) {
    ObjectNode flat = JsonSupport.flattenEnvelope(envelope.getBody());
    JobStatus status = JsonSupport.mapper().convertValue(flat, JobStatus.class);
    CompressSupport.fillFromFlat(status, flat, envelope);
    return status;
  }

  private static String logsText(JsonNode logs) {
    if (logs == null || logs.isNull()) { return ""; }
    if (logs.isArray()) {
      StringBuilder sb = new StringBuilder();
      for (JsonNode line : logs) {
        if (sb.length() > 0) { sb.append('\n'); }
        sb.append(line == null || line.isNull() ? "" : line.asText());
      }
      return sb.toString();
    }
    return logs.asText();
  }
}
```

`CompressService`：新增 `private final CompressJobsService jobs;` 初始化为 `new CompressJobsService(transport)`，以及 `public CompressJobsService jobs() { return jobs; }`。

- [ ] **步骤 4：运行验证 GREEN** — touch 测试，`mvn test -Dtest=CompressMockTest,CompressTemplatesMockTest -DfailIfNoTests=false`；XML 中 CompressMockTest `tests="15"`，templates 为 3。

- [ ] **步骤 5：格式化** — gjf -i + --dry-run。保持未提交。

---

### 任务 4：同步 wait 语义

**文件：**
- 修改：`resources/finetunes/CompressJobsService.java`（新增 wait 重载 + 轮询循环 + 终态检查）
- 测试：`src/test/java/com/alibaba/dashscope/resources/finetunes/CompressWaitMockTest.java`

**接口：**
- 依赖：`CompressJobsService.get`, `Errors.fromBusinessCode/timeout`, `SdkErrorCode.SDK_TIMEOUT/SDK_CONNECTION_INTERRUPTED`, `ApiTimeoutException`, `DashScopeException(message, code, statusCode, requestId, body, headers, cause)`.
- 产出：`wait(String jobId, RequestOptions)`, `wait(String jobId, Duration, RequestOptions)`, `wait(CompressJob job, Duration, RequestOptions)` → CompressJob；包私有静态 `CompressJob checkTerminal(CompressJob job, String jobId, boolean raiseOnError)` 与静态 `RuntimeException waitTimeout(String jobId, long elapsedNanos[, Throwable cause])`（任务 5 依赖两者）；`public static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofHours(24)`。

- [ ] **步骤 1：编写失败测试** — `CompressWaitMockTest.java`，包 `com.alibaba.dashscope.resources.finetunes`（同包访问快速轮询构造器）。脚手架复制自 `BatchesWaitMockTest`（transport(boolean raiseOnError) 辅助方法、环境注解、setUp 中 `new CompressJobsService(transport, 10, 40)`）：

```java
class CompressWaitMockTest {
  // server/transport/jobs fields + setUp/tearDown/transport(boolean) as in BatchesWaitMockTest,
  // with: jobs = new CompressJobsService(transport, 10, 40);

  private static MockResponse jobJson(String status, String extra) {
    return new MockResponse().setResponseCode(200).setBody(
        "{\"output\":{\"job_id\":\"cj-1\",\"status\":\"" + status + "\"" + extra + "}}");
  }

  @Test
  void waitConvergesPendingRunningSucceeded() throws Exception {
    server.enqueue(jobJson("PENDING", ""));
    server.enqueue(jobJson("RUNNING", ""));
    server.enqueue(jobJson("SUCCEEDED", ",\"usage\":99,\"quantized_output\":\"q-out\""));
    CompressJob job = jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE);
    assertTrue(job.isSucceeded());
    assertEquals("q-out", job.getQuantizedOutput());
    assertEquals(3, server.getRequestCount());
  }

  @Test
  void failedRaisesWithErrorObjectDetailAndCodeFallback() {
    // Envelope has no code/message: both fall back to the job's error object.
    server.enqueue(jobJson("FAILED", ",\"error\":{\"code\":\"InternalError\",\"message\":\"gpu oom\"}"));
    ApiStatusException e = assertThrows(ApiStatusException.class,
        () -> jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("gpu oom"));
    assertEquals("InternalError", e.getCode());
  }

  @Test
  void failedEnvelopeMessageWinsOverErrorObject() {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(
        "{\"output\":{\"job_id\":\"cj-1\",\"status\":\"FAILED\","
            + "\"error\":{\"code\":\"InternalError\",\"message\":\"inner\"}},"
            + "\"code\":\"Throttling\",\"message\":\"outer\"}"));
    ApiStatusException e = assertThrows(ApiStatusException.class,
        () -> jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("outer"));
    assertEquals("Throttling", e.getCode());
  }

  @Test
  void failedWithoutAnyDetailUsesFallbackMessage() {
    server.enqueue(jobJson("FAILED", ""));
    ApiStatusException e = assertThrows(ApiStatusException.class,
        () -> jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("compress job cj-1 failed"));
  }

  @Test
  void canceledRaisesDashScopeException() {
    server.enqueue(jobJson("CANCELED", ""));
    DashScopeException e = assertThrows(DashScopeException.class,
        () -> jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("compress job cj-1 was canceled while waiting"));
  }

  @Test
  void budgetExhaustionThrowsTimeoutWithJobId() {
    for (int i = 0; i < 50; i++) { server.enqueue(jobJson("RUNNING", "")); }
    ApiTimeoutException e = assertThrows(ApiTimeoutException.class,
        () -> jobs.wait("cj-1", Duration.ofMillis(150), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("cj-1"));
  }

  @Test
  void raiseOnErrorFalseReturnsTerminalJobAndErrorEnvelope() throws Exception {
    transport.close();
    transport = transport(false);
    jobs = new CompressJobsService(transport, 10, 40);
    server.enqueue(jobJson("FAILED", ",\"error\":{\"message\":\"boom\"}"));
    CompressJob failed = jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE);
    assertTrue(failed.isFinished()); // no throw in compat mode
    server.enqueue(new MockResponse().setResponseCode(200)
        .setBody("{\"code\":\"InternalError\",\"message\":\"transport blew up\"}"));
    CompressJob envelope = jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE);
    assertTrue(envelope.isError()); // error envelope returns instead of polling to timeout
  }

  @Test
  void waitPollsRawIdWithoutDoubleEncoding() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(
        "{\"output\":{\"job_id\":\"ft/a\",\"status\":\"RUNNING\"}}"));
    server.enqueue(new MockResponse().setResponseCode(200).setBody(
        "{\"output\":{\"job_id\":\"ft/a\",\"status\":\"SUCCEEDED\"}}"));
    jobs.wait("ft/a", Duration.ofSeconds(10), RequestOptions.NONE);
    assertEquals("/fine-tunes/compress/jobs/ft%2Fa", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    // Second poll must encode the RAW id again — not ft%252Fa.
    assertEquals("/fine-tunes/compress/jobs/ft%2Fa", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void waitFromSnapshotSkipsFirstFetch() throws Exception {
    server.enqueue(jobJson("SUCCEEDED", ""));
    CompressJob snapshot = JsonSupport.mapper().convertValue(
        JsonSupport.mapper().createObjectNode().put("job_id", "cj-1").put("status", "RUNNING"),
        CompressJob.class);
    CompressJob done = jobs.wait(snapshot, Duration.ofSeconds(10), RequestOptions.NONE);
    assertTrue(done.isSucceeded());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void waitRejectsEmptyId() {
    assertThrows(IllegalArgumentException.class,
        () -> jobs.wait(" ", Duration.ofSeconds(1), RequestOptions.NONE));
    assertThrows(IllegalArgumentException.class,
        () -> jobs.wait((CompressJob) null, Duration.ofSeconds(1), RequestOptions.NONE));
  }
}
```

- [ ] **步骤 2：运行验证 RED** — `mvn test -Dtest=CompressWaitMockTest -DfailIfNoTests=false` → 编译失败（wait 缺失）。

- [ ] **步骤 3：在 CompressJobsService 中实现 wait。** 移植 `FineTunesService.waitLoop/poll/boundedOptions/waitTimeout`（阅读该文件 155–258 行），差异如下：
- 全部类型换成 `CompressJob`；消息文案用 `compress job` 代替 `fine-tune job`；`INITIAL_POLL_MS/MAX_POLL_MS` 常量改为 `initialPollMs/maxPollMs` 字段。
- `requireJobId` → 这里不使用 `ResourceIds.encodePathId(jobId, "job_id")`；改用私有 `requireRawJobId(String)`，null/trim 后为空时抛 `IllegalArgumentException("compress job id required")`，否则返回原始 id（get 每次调用自行编码）。`wait(CompressJob job, ...)` 传 null → `IllegalArgumentException("compress job required")`。
- `waitTimeout` 改为包私有静态方法，签名 `static RuntimeException waitTimeout(String jobId, long elapsedNanos)` / `(String, long, Throwable)`，生成 `Errors.timeout(SdkErrorCode.SDK_TIMEOUT, "waiting for compress job " + jobId + " after " + Duration.ofNanos(elapsedNanos).toMillis() + "ms", cause)` —— 基于已耗时长的形式便于异步链复用（对齐 BatchesService.waitTimeout）。同步循环传入 `System.nanoTime() - start`。
- 终态处理替换 `checkTerminal`：

```java
static CompressJob checkTerminal(CompressJob job, String jobId, boolean raiseOnError) {
  if (!raiseOnError) {
    return job;
  }
  if (CompressJob.FAILED.equals(job.getStatus())) {
    CompressError err = job.getError();
    // Fallback chains (spec §3): envelope message → error.message → synthetic;
    // envelope code → error.code.
    String message = firstNonEmpty(job.getMessage(),
        err == null ? null : err.getMessage(), "compress job " + jobId + " failed");
    String code = job.getCode() != null && !job.getCode().isEmpty()
        ? job.getCode() : err == null ? null : err.getCode();
    throw Errors.fromBusinessCode(code, message, job.getRequestId(), null, job.getHeaders());
  }
  if (CompressJob.CANCELED.equals(job.getStatus())) {
    // Unlike the parent fine-tune plane, a canceled compress job raises (Python parity).
    throw new DashScopeException("compress job " + jobId + " was canceled while waiting",
        null, null, job.getRequestId(), null, job.getHeaders(), null);
  }
  return job;
}

private static String firstNonEmpty(String a, String b, String fallback) {
  if (a != null && !a.isEmpty()) { return a; }
  if (b != null && !b.isEmpty()) { return b; }
  return fallback;
}
```

循环中调用 `checkTerminal(current, jobId, transport.config().isRaiseOnError())`。保留循环内兼容模式的 `if (current.isError()) return current;` 守卫，以及与父级完全一致的预算受限轮询分类。

- [ ] **步骤 4：运行验证 GREEN** — touch 测试，`mvn test -Dtest=CompressWaitMockTest,CompressMockTest -DfailIfNoTests=false`；XML 中 CompressWaitMockTest `tests="10"`，15 不变。

- [ ] **步骤 5：格式化** — gjf -i + --dry-run。保持未提交。

---

### 任务 5：异步孪生 + 客户端接线

**文件：**
- 新建：`resources/finetunes/CompressTemplatesAsyncService.java`, `CompressJobsAsyncService.java`, `CompressAsyncService.java`
- 修改：`resources/finetunes/FineTunesAsyncService.java`, `DashScopeAsyncClient.java`
- 测试：`src/test/java/com/alibaba/dashscope/resources/finetunes/CompressAsyncMockTest.java`

**接口：**
- 依赖：`AsyncFutures.supplyAsync(Supplier, Executor)`, sync `CompressService/CompressJobsService`, `CompressJobsService.checkTerminal/waitTimeout/raiseOnError/defaultTimeout`, `ScheduledExecutorService`.
- 产出：`asyncClient.fineTunes().compress()` → `CompressAsyncService`，含 `templates()`/`jobs()`；所有同步方法镜像为 `CompletableFuture<…>`；`jobs().wait(String|CompressJob, Duration, RequestOptions)` 由调度器驱动；`CompressAsyncService.close()` 使挂起的 wait 失败；`FineTunesAsyncService.close()` 委托调用。

- [ ] **步骤 1：编写失败测试** — `CompressAsyncMockTest.java`，包 `com.alibaba.dashscope.resources.finetunes`。直接构建异步面（无需客户端）：MockWebServer + `HttpTransport`（同 CompressWaitMockTest）+ `ExecutorService executor = Executors.newFixedThreadPool(2)` + `ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor()`；`CompressJobsService sync = new CompressJobsService(transport, 10, 40); CompressJobsAsyncService jobs = new CompressJobsAsyncService(sync, executor, scheduler, 10, 40);` tearDown 关闭两个执行器 + transport.close + server.shutdown。

```java
@Test
void asyncCrudMirrorsSync() throws Exception {
  server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"PENDING\"}}"));
  CompressJob created = jobs.create(
      CompressJobCreateParams.builder().model("m").templateId("t").build(),
      RequestOptions.NONE).get(5, TimeUnit.SECONDS);
  assertEquals("cj-1", created.getJobId());
  server.enqueue(okJson("{\"output\":{\"jobs\":[{\"job_id\":\"cj-1\"}],\"total\":20}}"));
  CompressJobList page = jobs.list(CompressJobListParams.builder().build(), RequestOptions.NONE)
      .get(5, TimeUnit.SECONDS);
  assertEquals(20, page.getTotalCount());
  assertEquals(1, page.getJobs().size());
  // Async-fetched page refuses sync traversal, offers async.
  assertThrows(IllegalStateException.class, page::nextPage);
  server.enqueue(okJson("{\"output\":{\"status\":\"CANCELED\"}}"));
  assertEquals("CANCELED", jobs.cancel("cj-1", RequestOptions.NONE).get(5, TimeUnit.SECONDS).getStatus());
  server.enqueue(okJson("{\"output\":{\"logs\":\"x\"}}"));
  assertEquals("x", jobs.logs("cj-1", 0, 100, RequestOptions.NONE).get(5, TimeUnit.SECONDS).getContent());
}

@Test
void asyncListWalksPagesAsync() throws Exception {
  server.enqueue(okJson("{\"output\":{\"jobs\":[{\"job_id\":\"j1\"}],\"page_no\":1,\"page_size\":1,\"total\":2}}"));
  server.enqueue(okJson("{\"output\":{\"jobs\":[{\"job_id\":\"j2\"}],\"page_no\":2,\"page_size\":1,\"total\":2}}"));
  CompressJobList first = jobs.list(
      CompressJobListParams.builder().pageNo(1).pageSize(1).build(), RequestOptions.NONE)
      .get(5, TimeUnit.SECONDS);
  List<String> ids = new ArrayList<>();
  first.iterPagesAsync(p -> p.getJobs().forEach(j -> ids.add(j.getJobId())))
      .get(5, TimeUnit.SECONDS);
  assertEquals(Arrays.asList("j1", "j2"), ids);
}

@Test
void waitAsyncConvergesViaScheduler() throws Exception {
  server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"RUNNING\"}}"));
  server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"SUCCEEDED\"}}"));
  CompressJob done = jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE)
      .get(5, TimeUnit.SECONDS);
  assertTrue(done.isSucceeded());
  assertEquals(2, server.getRequestCount());
}

@Test
void waitAsyncFailedCompletesExceptionally() {
  server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"FAILED\","
      + "\"error\":{\"message\":\"boom\"}}}"));
  ExecutionException e = assertThrows(ExecutionException.class,
      () -> jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE).get(5, TimeUnit.SECONDS));
  assertTrue(e.getCause() instanceof ApiStatusException);
  assertTrue(e.getCause().getMessage().contains("boom"));
}

@Test
void closeStopsPolling() throws Exception {
  for (int i = 0; i < 100; i++) {
    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"RUNNING\"}}"));
  }
  CompletableFuture<CompressJob> pending =
      jobs.wait("cj-1", Duration.ofSeconds(30), RequestOptions.NONE);
  Thread.sleep(150); // let the first polls land
  jobs.close();
  assertThrows(ExecutionException.class, () -> pending.get(5, TimeUnit.SECONDS));
  int settled = server.getRequestCount();
  Thread.sleep(200);
  assertEquals(settled, server.getRequestCount()); // chain stopped, no further polls
}

@Test
void cancelStopsPolling() throws Exception {
  for (int i = 0; i < 100; i++) {
    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"RUNNING\"}}"));
  }
  CompletableFuture<CompressJob> pending =
      jobs.wait("cj-1", Duration.ofSeconds(30), RequestOptions.NONE);
  Thread.sleep(150);
  pending.cancel(true);
  int settled = server.getRequestCount();
  Thread.sleep(200);
  assertEquals(settled, server.getRequestCount());
}

@Test
void nullSchedulerFallsBackToBlockingWait() throws Exception {
  CompressJobsAsyncService blocking = new CompressJobsAsyncService(sync, executor, null);
  server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"SUCCEEDED\"}}"));
  assertTrue(blocking.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE)
      .get(5, TimeUnit.SECONDS).isSucceeded());
}
```

（`okJson` 辅助方法同其他 mock 测试；导入镜像 CompressWaitMockTest 再加 `java.util.concurrent.*`。）

- [ ] **步骤 2：运行验证 RED** — `mvn test -Dtest=CompressAsyncMockTest -DfailIfNoTests=false` → 编译失败。

- [ ] **步骤 3：实现。**

`CompressTemplatesAsyncService` —— 构造器 `(CompressTemplatesService sync, Executor executor)`；三个 `list` 重载通过 `AsyncFutures.supplyAsync(() -> sync.list(model, lang, options), executor)` 返回 `CompletableFuture<CompressTemplateList>`。

`CompressJobsAsyncService` —— 移植 `BatchesAsyncService`（通读该文件），替换为 `CompressJob`/`CompressJobsService`：
- 字段/构造器：`(CompressJobsService sync, Executor executor, ScheduledExecutorService scheduler)` 委托给包私有 `(sync, executor, scheduler, 1000, 8000)`；`pendingWaits` 为 ConcurrentHashMap.newKeySet()；`initialPollMs/maxPollMs`。
- CRUD 镜像：`create/get/cancel/delete/logs` 走 supplyAsync。`list(params, options)`：

```java
public CompletableFuture<CompressJobList> list(CompressJobListParams params, RequestOptions options) {
  CompressJobListParams p = params == null ? CompressJobListParams.builder().build() : params;
  return AsyncFutures.supplyAsync(() -> sync.list(p, options), executor)
      .thenApply(page -> page.bindAsyncPagination(
          (no, size) -> list(p.toBuilder().pageNo(no).pageSize(size).build(), options),
          p.getPageNo(), p.getPageSize()));
}
```

- `wait(String, RequestOptions)` → DEFAULT_WAIT_TIMEOUT；`wait(String, Duration, RequestOptions)`：try/catch 校验 id → 失败的 future（BatchesAsyncService 模式，消息来自 `IllegalArgumentException("compress job id required")`）；**若 `scheduler == null`** 返回 `AsyncFutures.supplyAsync(() -> sync.wait(id, waitTimeout, options), executor)`（2 参 FineTunesAsyncService 兼容路径）；否则注册进 pendingWaits 并 `schedulePoll(id, options, result, System.nanoTime(), budgetNanos, initialPollMs)`。
- `wait(CompressJob, Duration, RequestOptions)`：null → 失败 future `IllegalArgumentException("compress job required")`；否则 `wait(job.getJobId(), …)`。
- `schedulePoll`：逐字节沿用 BatchesAsyncService 结构 —— 入口 `result.isDone()` 守卫；预算检查 → `CompressJobsService.waitTimeout(jobId, System.nanoTime() - start)`；`boundedOptions`（使用 `sync.defaultTimeout()`）；`supplyAsync(() -> sync.get(jobId, bounded), executor).whenComplete(...)`：出错 → 解包 CompletionException，ApiTimeoutException + 预算耗尽 → waitTimeout(cause)；`job.isError() || job.isFinished()` → 在 try/catch(RuntimeException → completeExceptionally) 内 `result.complete(CompressJobsService.checkTerminal(job, jobId, sync.raiseOnError()))`；重新调度前的中途 `result.isDone()` 守卫；`scheduler.schedule(...)` 遇 RejectedExecutionException → completeExceptionally。
- `close()`：以 `IllegalStateException("client closed while waiting for compress job")` 使所有 pendingWaits 失败，然后清空。

`CompressAsyncService`：

```java
// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;

/** Async variant of {@link CompressService}. */
public final class CompressAsyncService {
  private final CompressTemplatesAsyncService templates;
  private final CompressJobsAsyncService jobs;

  public CompressAsyncService(
      CompressService sync, Executor executor, ScheduledExecutorService scheduler) {
    this.templates = new CompressTemplatesAsyncService(sync.templates(), executor);
    this.jobs = new CompressJobsAsyncService(sync.jobs(), executor, scheduler);
  }

  public CompressTemplatesAsyncService templates() { return templates; }

  public CompressJobsAsyncService jobs() { return jobs; }

  /** Fails in-flight wait futures; invoked by the client's close(). */
  public void close() { jobs.close(); }
}
```

`FineTunesAsyncService`：新增字段 `private final CompressAsyncService compress;`；保留 2 参构造器委托 `this(sync, executor, null)`；新 3 参构造器初始化 `this.compress = new CompressAsyncService(sync.compress(), executor, scheduler);`；新增 `public CompressAsyncService compress()` 和 `public void close() { compress.close(); }`。既有方法不动。

`DashScopeAsyncClient`：约 123 行改为 `new FineTunesAsyncService(new FineTunesService(transport), executor, batchWaitScheduler)`；`close()` 中在 `batches.close();` 之后紧接添加 `fineTunes.close();`。`fineTunes()` 访问器的 javadoc 追加 `compress()` 说明。

- [ ] **步骤 4：运行验证 GREEN** — touch 测试，`mvn test -Dtest=CompressAsyncMockTest,CompressWaitMockTest,FineTunesMockTest -DfailIfNoTests=false`；XML 中 CompressAsyncMockTest `tests="7"`。另运行 `mvn test -Dtest=AsyncExecutorTest,BatchesAsyncMockTest -DfailIfNoTests=false` 证明共享调度器/close 接线未使 batches 回归。

- [ ] **步骤 5：格式化** — 对所有触及文件 gjf -i + --dry-run。保持未提交。

---

### 任务 6：示例 + 文档 + 全量回归

**文件：**
- 新建：`examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/finetunes/CompressJobLifecycle.java`
- 修改：`docs/zh/guides/files-finetunes.md`, `docs/en/guides/files-finetunes.md`, `docs/zh/release-notes.md`, `docs/en/release-notes.md`

**接口：**
- 依赖：任务 1–5 的全部公共接口。
- 产出：可运行的只读示例 + 压缩接口的文档。无新增生产代码。

- [ ] **步骤 1：编写示例** — `CompressJobLifecycle.java`，遵循 `FineTunesCreate` 惯例（`ExampleSupport.client()`，只读部分可直接运行，生命周期部分注释掉）：

```java
// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.finetunes;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.finetunes.CompressCustomModel;
import com.alibaba.dashscope.types.finetunes.CompressTemplate;
import com.alibaba.dashscope.types.finetunes.CompressTemplateList;

/**
 * Model compression (quantization): browse the template catalog, then the commented
 * create -> wait -> quantized_output -> deploy lifecycle. Quantization is Beijing-region
 * only and the base model must be a full-parameter fine-tune (LoRA / already-quantized
 * models are rejected by the server).
 *
 * <p>The catalog section runs as-is. Uncomment the job section with a full-parameter
 * fine-tuned model of your own (see {@code FineTunesCreate}).
 */
public final class CompressJobLifecycle {

  public static void main(String[] args) throws Exception {
    try (DashScopeClient client = ExampleSupport.client()) {
      System.out.println("----- compress templates -----");
      CompressTemplateList catalog = client.fineTunes().compress().templates().list();
      for (CompressCustomModel model : catalog.getCustomModels()) {
        for (CompressTemplate template : model.getTemplates()) {
          System.out.println(
              "model=" + model.getModel()
                  + ", template_id=" + template.getTemplateId()
                  + ", name=" + template.getTemplateName());
        }
      }

      // Create a compression job, wait for it, then deploy the quantized output:
      //
      // CompressJob job = client.fineTunes().compress().jobs().create(
      //     CompressJobCreateParams.builder()
      //         .model("your-full-parameter-finetuned-model")
      //         .templateId("template-id-from-above")
      //         .outputModelSuffix("int8")   // [a-z0-9]{1,8}
      //         .build());
      // CompressJob done = client.fineTunes().compress().jobs()
      //     .wait(job, Duration.ofHours(24), RequestOptions.NONE);
      // System.out.println("quantized model: " + done.getQuantizedOutput());
      // // Deploy it with client.deployments().create(... model(done.getQuantizedOutput()) ...).
      // // Logs while running: client.fineTunes().compress().jobs().logs(job.getJobId()).
    }
  }

  private CompressJobLifecycle() {}
}
```

验证可编译：`mvn -q compile -pl examples` 不可用（examples 有自己的 pom）—— 改为运行 `mvn -q -f examples/pom.xml compile` 并确认 BUILD SUCCESS（若 examples 模块需要网络依赖则跳过；如实报告）。

- [ ] **步骤 2：文档指南。** 在 `docs/zh/guides/files-finetunes.md` 的 `## 微调` 与 `## 部署` 之间插入新的 `## 模型压缩` 小节；en 文件在 `## Fine-tunes` 与 `## Deployments` 之间插入 `## Model compression`。内容（zh 如下；en 为忠实翻译）：

````markdown
## 模型压缩

`client.fineTunes().compress()` 提供模型压缩（量化）任务面：`templates()` 查询量化模板目录，
`jobs()` 管理压缩任务（create/get/list/cancel/delete/logs/wait），异步客户端提供相同接口。
业务约束（服务端裁决，SDK 不做本地预判）：当前仅支持量化、仅北京地域；base model 必须是
全参微调产物（LoRA / 已量化模型不支持）。

```java
// 1. 查模板目录（不分页；model/lang 可选过滤）
CompressTemplateList catalog = client.fineTunes().compress().templates().list();
for (CompressTemplate t : catalog.getTemplates()) {
  System.out.println(t.getTemplateId() + " " + t.getDescription());
}

// 2. 建压缩任务（create 默认不重试：线上无幂等键，避免重复计费任务）
CompressJob job = client.fineTunes().compress().jobs().create(
    CompressJobCreateParams.builder()
        .model("your-finetuned-model")
        .templateId("template-id")
        .outputModelSuffix("int8")          // 可选，[a-z0-9]{1,8}
        .build());

// 3. 轮询到终态（1s 起步 ×2 退避封顶 8s，默认预算 24h）
CompressJob done = client.fineTunes().compress().jobs()
    .wait(job, Duration.ofHours(24), RequestOptions.NONE);

// 4. 产出模型交给部署
System.out.println(done.getQuantizedOutput());
```

要点：

- `jobs().list(CompressJobListParams)` 为 offset 分页（`pageNo`/`pageSize` + status/model 等过滤），
  支持 `iterPages()` 跨页遍历；`logs(jobId)` 的线上参数为 `offset`/`line`，返回的 `jobId` 是原始 id。
- `wait` 终态语义：SUCCEEDED 返回任务；FAILED 按业务码抛错（message 依次取信封 message →
  `job.getError().getMessage()` → 兜底文案）；CANCELED 抛 `DashScopeException`。
  `raiseOnError(false)` 时以错误信封返回。异步 `wait` 走调度器延时重 poll，不占用线程池睡眠。
- 任务 id 在路径中恰好一次百分号编码；`wait` 接受任务对象或原始 id。
````

- [ ] **步骤 3：发布说明。** 在 `## 未发布`（zh）/ `## Unreleased`（en）顶部各新增一条：

zh: `- 模型压缩（\`client.fineTunes().compress()\`）：量化模板目录 \`templates()\` + 压缩任务 \`jobs()\`（create/get/list/cancel/delete/logs/wait），create 默认不重试（无幂等键），offset 分页跨页遍历，异步孪生（调度器轮询 wait）。`

en: `- Model compression (\`client.fineTunes().compress()\`): quantization template catalog \`templates()\` + compression \`jobs()\` (create/get/list/cancel/delete/logs/wait); create defaults to zero retries (no idempotency key), offset pagination with cross-page traversal, async twins (scheduler-driven wait).`

- [ ] **步骤 4：全量回归 + 格式化门禁。**
  - `touch` 所有新增/编辑的测试源文件；`mvn test`（全量套件）。预期：基线总数 + 8 + 3 + 15 + 10 + 7 = 基线 + 43 个测试，0 failures，0 errors，3 skipped。在 `target/surefire-reports/TEST-*.xml` 中核对每个新类的 `tests="N"`。
  - `bash .superpowers/sdd/2026-12-08-milestone-a-models-region/gjf.sh --dry-run <每个触及的 .java 文件>` → 退出码 0。
  - `git status --porcelain -uall` —— 确认恰好是计划内文件（16 生产 + 5 测试 + 1 示例 + 4 文档 + 本计划 = 27 项，另有仓库外的 `/tmp` 产物），无暂存，HEAD 仍为 `46e0862`。核对数量；不一致意味着文件静默丢失（按此前里程碑经验从 IDE 本地历史恢复）。

- [ ] **步骤 5：全部保持未提交**供用户审阅。报告：测试计数、文件清单、任何偏差。

---

## 自审说明（已应用）

- 规格覆盖：§1 访问器/端点（任务 2/3/5），§2.1 类型（任务 1–3），§2.2 create 校验 + 零重试（任务 1/3），§2.3 list 过滤器（任务 1/3），§2.4 logs line/原始 id（任务 3），§3 wait 含原始 id 轮询 + 兑底链 + 异步调度器（任务 4/5），§4 原生信封 + 恰好一次编码（任务 3/4），§5 测试矩阵第 1–6 项（CompressMockTest/CompressParamsTest/CompressWaitMockTest/CompressAsyncMockTest；模块标签在 CompressTemplatesMockTest 中断言），§6 交付物（任务 6），§7 遵守非目标（无地域/LoRA 校验、无 SSE、不改训练面）。
- 规格 §2.1 说 CompressJobList 沿用 “FineTuneList 翻页回调模式”，但已提交的 FineTuneList 没有回调；SDK 实际的回调分页在 CatalogPage（ModelList/QuotaList/PermissionList）。决策：继承 CatalogPage —— 与规格描述的语义一致（pageNo/pageSize/totalCount + jobs，total→totalCount 兑底经 markTotalUnknown，跨页遍历）。
- 规格说 “复用既有 JobStatus 常量”，但 JobStatus 没有状态常量；FineTune 有。决策：CompressJob 常量别名到 FineTune.SUCCEEDED/FAILED/CANCELED。
- 按用户长期规则，技能模板中的提交步骤被有意替换为“保持未提交”。