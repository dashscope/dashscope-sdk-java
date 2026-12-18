# Sandbox 沙箱

百炼 Sandbox 提供托管沙箱实例与托管 Agent Harness（DeepSeek Harness / OpenClaw）。入口是
独立、线程安全的 `BailianSandboxClient` —— 它**不**通过 `client.agentStudio()` 挂载，拥有
自己的 HTTP 传输。关闭客户端只释放本地连接；远端实例会持续运行，直到显式释放。

```java
try (BailianSandboxClient client = BailianSandboxClient.builder()
    .baseUrl(System.getenv("DASHSCOPE_BASE_URL"))   // 工作空间域名、兼容模式地址或代理路径
    .apiKey(System.getenv("DASHSCOPE_API_KEY"))
    .requestTimeout(Duration.ofSeconds(30))         // 默认 30s
    .pollInterval(Duration.ofMillis(350))           // 默认 350ms，所有 await* 轮询共用
    .build()) {
  // ...
}
```

平台认证（`baseUrl` + `apiKey`）与对话模型相互独立：`ModelConfig` 绝不回退复用平台
Key 或 URL。

可以复用以 `/api/v1` 结尾的原生 SDK `DASHSCOPE_BASE_URL`。例如传入
`https://gateway.example/proxy/api/v1` 时，沙箱请求发往
`https://gateway.example/proxy/api/v1/agentstudio/sandbox` 下，不会丢失代理前缀。显式指定的 Sandbox 地址不依赖主 SDK 的 region 或 WebSocket 配置。

## 资源

| 访问器（`client.*`） | 管理内容 |
|---|---|
| `templates()` | 个人模板：create/list/get/update/delete、构建状态、`awaitReady` |
| `templateFiles()` | 模板文件存储：上传、`awaitAvailable`、签名直传、下载、删除 |
| `sandboxes()` | 沙箱实例：create/connect/list/get/pause/resume/release、`openWebUi` |
| `agents()` | 托管 Agent 实例：launch/connect/release、会话、回合、SSE 事件 |

## 端到端快速上手

创建模板 → 等待构建 → 创建实例 → 释放实例 → 删除模板。改编自
[SandboxCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/SandboxCreate.java)：

```java
TemplateInfo template = client.templates().create(
    TemplateCreateRequest.builder()
        .image(OfficialImage.CODE_INTERPRETER)
        .name("sandbox-example-" + UUID.randomUUID())
        .cpuCount(1)
        .memoryMB(2048)
        .build());
try {
  client.templates().awaitReady(template.id(), template.buildId(), Duration.ofMinutes(5));
  SandboxHandle sandbox = client.sandboxes().create(
      SandboxCreateRequest.builder()
          .templateId(template.id())
          .timeout(Duration.ofMinutes(10))
          .build());
  try {
    System.out.println("sandboxId=" + sandbox.id() + " state=" + sandbox.get().state());
  } finally {
    sandbox.release();
  }
} finally {
  client.templates().delete(template.id());
}
```

??? example "完整可运行示例：SandboxCreate.java（自动同步）"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/SandboxCreate.java"
    ```

## 模板与构建

`OfficialImage` 的名称是稳定的；具体镜像 URL 在**每次**创建时从当前平台官方目录解析：

| 枚举 | 镜像名 | 可通过 `agents()` 启动 |
|---|---|---|
| `CODE_INTERPRETER` | `code-interpreter-v1` | 否 |
| `BROWSER` | `browser` | 否 |
| `ALL_IN_ONE` | `all-in-one` | 否 |
| `DEEPSEEK_HARNESS` | `deepseek-harness` | 是 |
| `OPENCLAW` | `openclaw` | 是 |

`awaitReady(templateId, buildId, wait)` 在单一时间预算内轮询构建状态（每次 HTTP 请求与
轮询间隔共同消耗预算），不会重发构建请求：

- 构建失败抛 `TemplatesClient.BuildFailedException`，携带完整 `BuildStatus`（含服务端
  `reason`）。
- 预算耗尽抛 `SandboxWaitTimeoutException` —— 只是本地等待超时，构建仍可能完成。

## 托管 Agent 对话

启动 Harness 实例、提交回合，然后释放实例（个人模板保留供复用）。改编自
[SandboxAgentChat](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/SandboxAgentChat.java)：

```java
// 模型配置独立；省略时沿用镜像自带配置。
ModelConfig model = ModelConfig.builder()
    .baseUrl(System.getenv("DASHSCOPE_MODEL_BASE_URL"))
    .modelId(System.getenv("DASHSCOPE_MODEL"))
    .apiKey(System.getenv("DASHSCOPE_MODEL_API_KEY"))
    .build();
AgentsClient.LaunchOperation launch = client.agents().launchAsync(
    LaunchRequest.image(OfficialImage.DEEPSEEK_HARNESS).modelConfig(model).build());
try {
  AgentHandle agent = launch.await(Duration.ofMinutes(8));
  TurnResult reply = agent.defaultSession()
      .submit("只计算7乘8并返回结果。").awaitResult(Duration.ofMinutes(3));
  System.out.println(reply.text());
} finally {
  client.agents().release(launch.instanceId()).await(Duration.ofMinutes(3));
}
```

SSE 事件支持游标续传：`client.agents().turn(turnId).subscribe(afterSequence, handler)`
只回放给定序号之后的事件；`EventSubscription` 可关闭，并暴露 `lastSequence()` 与
`completion()`。`listInstances` / `listSessions` / `listTurns` 返回单页 `AgentPage`
（最新在前）；把 `nextCursor()` 传回同一方法即可继续翻页。

??? example "完整可运行示例：SandboxAgentChat.java（自动同步）"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/SandboxAgentChat.java"
    ```

### 复用已有的 Harness 沙箱

在控制台复制运行中的 DeepSeek Harness 或 OpenClaw 沙箱 ID（`sbx-...`），将其设为环境变量
`DASHSCOPE_SANDBOX_ID`。指定 `sandboxId` 后，平台根据沙箱模板识别 Harness，SDK 不再发送
`image(...)` 指定的类型和镜像名。

**释放 Agent 会同时释放原沙箱。** 如需保留实例，请勿调用 `agent.release()` 或
`client.agents().release(agent.id())`。

```java
AgentHandle agent = client.agents().launch(
    LaunchRequest.image(OfficialImage.OPENCLAW)
        .sandboxId(System.getenv("DASHSCOPE_SANDBOX_ID"))
        .build(),
    Duration.ofMinutes(8));
TurnResult reply = agent.defaultSession()
    .submit("只计算7乘8并返回结果。").awaitResult(Duration.ofMinutes(3));
System.out.println(reply.text());
```

## 模板文件

`templateFiles().upload(path)` 以 multipart 表单上传；`checking` 是正常的初始状态 ——
用 `awaitAvailable(fileId, wait)` 轮询直到 `available`（`rejected` / `failed` 状态立即
抛异常）。大文件可改用签名流程：`prepareUpload` → `uploadContent`（签名 PUT，不携带
平台 Key）→ `complete`。`download(fileId, target)` 只有在完整二进制响应成功后才原子
替换目标文件；下载失败不会破坏已有目标文件。

## 原生 Web UI

`client.sandboxes().openWebUi(image, options)` 基于沙箱实例启动本机预览。
`SandboxWebUi.Options` 决定复用方式：已有 `sandboxId`、用于新建实例的
`readyTemplateId`，或两者皆空时新建模板和实例。关闭时**只**清理本次创建的资源；
借用的实例和模板会被保留。`previewUrl()` 是浏览器一次性入口 —— 不要写入日志或持久化。

示例读取 `DASHSCOPE_SANDBOX_ID` / `DASHSCOPE_SANDBOX_TEMPLATE_ID` 实现复用，需要
Node 和真实沙箱；模型凭据留空仍可启动。

??? example "完整可运行示例：SandboxWebUiOpen.java（自动同步）"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/SandboxWebUiOpen.java"
    ```

## 错误

- `SandboxApiException` —— 平台或传输失败，携带 `httpStatus()`、`code()` 与
  `requestId()`；传输错误码包括 `REQUEST_TIMEOUT`、`TRANSPORT_ERROR`、
  `WRITE_OUTCOME_UNKNOWN`（写操作可能已生效）和 `CLIENT_CLOSED`。
- `SandboxWaitTimeoutException` —— 本地等待预算耗尽；可查看 `resourceId()`、
  `buildId()` 与 `lastStatus()`。远端资源可能仍在运行。

## 更多示例

- Javadoc：[Sandbox API](../reference/sandbox.md)。
- 托管平台资源（环境、智能体、会话）：[AgentStudio 指南](agentstudio.md)。
