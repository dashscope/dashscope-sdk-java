# AgentStudio

AgentStudio 是托管智能体平台：环境、智能体、会话、事件、文件、记忆库、凭据库、技能、Webhook
与定时部署。它由 **2.x 与 3.0 两代 SDK 共享**，不在废弃之列。

`client.agentStudio()` 惰性挂载一个共享的 `AgentStudioClient`。workspace 与 region 从客户端配置
转发；3.0 的 `baseUrl` **不**作用于它，用 `DASHSCOPE_AGENTSTUDIO_URL` 覆盖端点。全部资源共享一个
transport（连接池 + 鉴权/日志拦截器），不做自动重试，错误为 3.0 unchecked 异常族。
`ConnectionOptions` 仍设置代理与 connect/write/read 超时（默认 120s/60s/300s，可用环境变量调整）。

## 资源

| 访问器（`studio.*`） | 管理内容 |
|---|---|
| `environments()` | 沙箱执行环境 |
| `agents()` | 智能体定义（系统提示词、模型、工具） |
| `dynamicWorkflows()` | 已发布的 JavaScript Workflow 定义及固定版本 |
| `sessions()` | 会话；`sessions().events()` 发送/流式读取事件，`sessions().inbox()` 引导等待消息 |
| `deployments()` / `deploymentRuns()` | 定时智能体部署及其运行 |
| `memoryStores()` | 持久记忆：`memories()`、`memoryVersions()` |
| `files()` | 会话/智能体文件 |
| `vaults()` | 凭据库 |
| `skills()` | 可复用技能 |
| `webhookEndpoints()` | Webhook 订阅 |
| `security()` / `usage()` | 安全设置与用量报告 |

## 端到端快速上手

创建环境 → 创建智能体 → 创建会话 → 发送消息 → 流式读取事件 → 归档。改编自
[AgentStudioQuickStart](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioQuickStart.java)：

```java
import com.alibaba.dashscope.applications.agentstudio.AgentStudioClient;
import com.alibaba.dashscope.applications.agentstudio.message.ClientEvents;
import com.alibaba.dashscope.applications.agentstudio.model.Agent;
import com.alibaba.dashscope.applications.agentstudio.model.Environment;
import com.alibaba.dashscope.applications.agentstudio.model.Session;
import com.alibaba.dashscope.applications.agentstudio.param.AgentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.EnvironmentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionCreateParam;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioEventStream;

try (DashScopeClient client = DashScopeClient.builder()
    .workspace("trial")    // DASHSCOPE_WORKSPACE 选择 AgentStudio 工作空间
    .build()) {
  AgentStudioClient studio = client.agentStudio();

  Environment env = studio.environments().create(
      EnvironmentCreateParam.builder().name("quickstart-env").config(config).build());
  Agent agent = studio.agents().create(
      AgentCreateParam.builder()
          .name("quickstart-agent")
          .systemPrompt("You are a friendly demo agent. Reply briefly.")
          .model("qwen3.8-max")
          .tools(tools)
          .build());
  Session session = studio.sessions().create(
      SessionCreateParam.builder()
          .agent(agent.getId()).environmentId(env.getId()).title("quickstart").build());

  studio.sessions().events().send(session.getId(),
      Collections.singletonList(ClientEvents.userMessage("Tell me a fun fact about Hangzhou.")));

  try (AgentStudioEventStream stream = studio.sessions().events().stream(session.getId())) {
    for (String text : stream.textStream()) {
      System.out.print(text);
    }
  }
}
```

??? example "完整可运行示例：AgentStudioQuickStart.java（自动同步）"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioQuickStart.java"
    ```

## SSE 流语义

`AgentStudioEventStream` 是 `Iterable<Message>` + `Closeable`，带有刻意的约束：

- **单次消费**：队列只排入一个读取者；第二次 `iterator()` 抛 `IllegalStateException`。要重读
  事件请另开一个流。
- `textStream()` 产出终态全文；`textDeltas()` 只有在打开流时启用了 `event_deltas` 才产出增量
  —— `events().stream(sessionId, Arrays.asList("message"))`（也接受 `"reasoning"`）。
- 空闲间隔超过流超时抛 `ApiTimeoutException`（与真正的流结束区分）。

## 会话 Inbox（消息引导）

任务运行中提交的消息默认以 `next_turn` 排队。通过
`sessions().inbox().list(sessionId)` 读取等待项，再用
`sessions().inbox().steer(sessionId, eventId)` 把等待消息引导进当前运行中的
任务——引导不会创建新 Turn。`edit(...)` 替换等待消息正文，`cancel(...)` 撤回。

发送时也可直接引导：传
`com.alibaba.dashscope.applications.agentstudio.model.DeliveryMode` 即可。

```java
// 排队到下一 Turn（省略 delivery 时的默认行为）
studio.sessions().events().send(sessionId,
    Collections.singletonList(ClientEvents.userMessage("你好")),
    DeliveryMode.NEXT_TURN);

// 注入当前运行中的 Turn
studio.sessions().events().send(sessionId,
    Collections.singletonList(ClientEvents.userMessage("停下并回复")),
    DeliveryMode.STEER);
```

inbox 列表返回 `items`（排队中、可编辑）与 `steered`（终态投影）；客户端
不读写任何轮次标识。

## 记忆库

智能体可读取的持久化、带版本的记忆。改编自
[AgentStudioMemoryStores](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioMemoryStores.java)：

```java
MemoryStore store = studio.memoryStores().create(
    MemoryStoreCreateParam.builder()
        .name("demo-preferences")
        .description("Per-user preferences and project context.")  // 供智能体阅读
        .build());

Memory memory = studio.memoryStores().memories().create(store.getId(),
    MemoryCreateParam.builder()
        .path("/formatting_standards.md")
        .content("All reports use GAAP formatting.")
        .build());

// view=full 返回内容（默认 basic 只有元数据）；遍历自动翻页。
CursorPage<Memory> page = studio.memoryStores().memories()
    .list(store.getId(), MemoryListParam.builder().view("full").build());

// 乐观锁更新：传入读到的 contentSha256。
Memory updated = studio.memoryStores().memories().update(store.getId(), memory.getId(),
    MemoryUpdateParam.builder()
        .content("All reports use GAAP formatting. ISO-8601 dates.")
        .contentSha256(memory.getContentSha256())
        .build());

// 每次变更都会产生版本快照；版本可被修订（redact）。
studio.memoryStores().memoryVersions().list(store.getId(), MemoryVersionListParam.builder().build());
studio.memoryStores().delete(store.getId());
```

??? example "完整可运行示例：AgentStudioMemoryStores.java（自动同步）"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioMemoryStores.java"
    ```

## Deployments（部署）

部署每次运行都会创建会话，并使用部署中配置的资源和沙箱设置。
更新只影响新会话。对应的 `Async` 方法返回 `CompletableFuture`。

使用已有智能体的 ID（`agentId`）调用 `studio.deployments()`。
下面的示例挂载 HTTPS 私有仓库的 `main` 分支和只读内置记忆库，
并将沙箱快照保留两天。

从 `com.alibaba.dashscope.applications.agentstudio.model` 导入 `Deployment` 和 `DeploymentSandbox`，
从 `com.alibaba.dashscope.applications.agentstudio.param` 导入参数类。

```java
Map<String, String> checkout = new HashMap<>();
checkout.put("type", "branch");
checkout.put("name", "main");
DeploymentResourceParam repo = DeploymentResourceParam.builder()
    .type(DeploymentResourceParam.TYPE_GIT_REPOSITORY)
    .url(System.getenv("DASHSCOPE_GIT_URL"))
    .authorizationToken(System.getenv("DASHSCOPE_GIT_TOKEN"))
    .checkout(checkout)
    .mountPath("/workspace/repo")
    .build();
DeploymentResourceParam memory = DeploymentResourceParam.builder()
    .type(DeploymentResourceParam.TYPE_MEMORY_STORE)
    .provider("default")
    .memoryStoreId(System.getenv("DASHSCOPE_MEMORY_STORE_ID"))
    .access("read_only")
    .build();

Deployment deployment = studio.deployments().create(DeploymentCreateParam.builder()
    .name("project-report")
    .agent(DeploymentAgentParam.builder().id(agentId).build())
    .initialEvents(Collections.singletonList(
        ClientEvents.userMessage("Prepare a project report.")))
    .resources(Arrays.asList(repo, memory))
    .sandbox(DeploymentSandbox.builder()
        .enableSnapshot(true)
        .snapshotPersistentSeconds(172800L)
        .build())
    .build());
Deployment saved = studio.deployments().retrieve(deployment.getId());
System.out.println(saved.getResources().get(0).getHasAuthorizationToken());
System.out.println(saved.getSandbox().getEnableSnapshot());
```

- **Git 仓库**。公开仓库可省略 `authorizationToken`。
  更新同一仓库地址时，省略令牌会保留原授权，传入新令牌会替换原授权。
  详情和列表中的 `getHasAuthorizationToken()` 只表示是否已设置令牌。
  可选的 `mountPath` 必须位于 `/workspace/` 下。
- **文件**。类型为 `file`，需提供 `fileId` 和位于 `/uploads/` 下的 `mountPath`。
- **记忆库**。同一部署中的记忆库须使用同一种提供方。
  两种记忆库都要传 `memoryStoreId`，都不传 `mountPath`。
  内置记忆库使用 `default`。百炼记忆库使用 `agentstudio_memory`，
  必填 `entityId`（4 至 64 个字符），可选 `projectIds`（最多 5 个不同的项目 ID）、
  `profileSchema` 和 `description`。两者都支持 `instructions`，
  可通过 `access` 设置只读（`read_only`）或读写（`read_write`）权限。
- **沙箱快照**。挂载 Git 仓库会强制开启快照。快照开启后默认保留 3 天。
  `snapshotPersistentSeconds` 的单位是秒，可设置为 1 至 30 个整天。
  关闭快照时省略保留时长。

更新时省略 `resources` 会保留全部挂载，传入列表会整体替换，
传入 `resources(Collections.emptyList())` 会清空全部挂载。
下面的更新将上例的两项挂载替换为一个百炼记忆库，同时关闭快照。

```java
DeploymentResourceParam bailian = DeploymentResourceParam.builder()
    .type(DeploymentResourceParam.TYPE_MEMORY_STORE)
    .provider("agentstudio_memory")
    .memoryStoreId(System.getenv("DASHSCOPE_BAILIAN_MEMORY_STORE_ID"))
    .entityId("user-123")
    .build();
studio.deployments().update(deployment.getId(), DeploymentUpdateParam.builder()
    .resources(Collections.singletonList(bailian))
    .sandbox(DeploymentSandbox.builder().enableSnapshot(false).build())
    .build());
```

## Dynamic Workflow

`studio.dynamicWorkflows()` 提供 `create`、`retrieve`、`update`、`list`、
`archive`、`listVersions` 和 `retrieveVersion`。每个操作都有返回
`CompletableFuture` 的 `Async` 方法。创建即发布版本 1，更新产生新的不可变版本；
空更新不增加版本。

更新时省略字段表示保留原值。`clearDescription(true)` 发送 `description: null`，
`clearInputSchema(true)` 发送 `input_schema: null`；空 `JsonObject` 也可清空输入约束。
同一字段不能同时设置清空标志和具体值。

`list` 支持 `limit`、`page`、`includeArchived`，`listVersions` 支持 `limit`、`page`。
两者返回 `CursorPage<DynamicWorkflow>`，遍历会自动翻页，`getNext()` 返回下一页的
future。列表项包含完整脚本和输入约束。归档不改变发布状态和版本；归档后仍可读取详情
和固定版本，更新会被拒绝。

创建或更新 Agent 时，`multiagent.workflows` 控制内联创建权限（`inline_agents` 和
`predefined_agents`），`multiagent.reuse_workflows` 控制已绑定 Workflow ID 及固定版本的
复用权限，两个开关相互独立。实际执行由 Agent 的 Workflow 工具发起。更新 Agent 时需
完整发送要保留的嵌套配置，并在新 Session 中使用返回的 Agent 版本。

示例需要 `DASHSCOPE_API_KEY` 和已配置的工作空间，例如 `DASHSCOPE_WORKSPACE`。
示例覆盖七个管理操作、显式空值和 Agent 绑定，并在 `finally` 中归档专用 Agent 与 Workflow。

??? example "完整可运行示例：AgentStudioDynamicWorkflows.java（自动同步）"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioDynamicWorkflows.java"
    ```

## 更多示例

- 沙箱实例与托管 Agent Harness：[Sandbox 指南](sandbox.md)。
- [AgentStudioDeploymentsManage](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioDeploymentsManage.java)
  —— 定时部署。
- Javadoc：
  [AgentStudio API](../reference/agentstudio.md)。

## 迁移注记（3.0 底座重平台化）

- `getHttpBody()` 仍返回 Gson `JsonObject`，已使用 3.0.0 编译的调用方无需重新编译。
- 内部 protocol/utils 类已移除；`User-Agent` 改用 3.0 格式。
- CRUD 调用带整调用超时（等于 read 超时，旧版没有）；上传不受限。
- 文件和 `InputStream` 以 multipart 流式上传，不会将整个文件读入堆内存。异步请求使用 OkHttp Dispatcher 的全局及每主机并发限制。
- 以 Gson 树暴露的响应字段（`ContentBlock.DataContent.data`、`Message` 原始 payload、`SessionEvents.send` 返回值）中的浮点数会经 `double` 转换：超过约 17 位有效数字的小数会丢失精度（旧版保留原始数字文本）；请求侧序列化不丢精度。
- 独立构造 `Files` 或 `SessionEvents` 且未传 `baseUrl` 时，上传、下载和 SSE 优先使用 `DASHSCOPE_AGENTSTUDIO_URL`（其次为 `AGENTSTUDIO_URL`），不会改用普通 CRUD 的地址覆盖配置。
- `SessionEvents.stream()` 的打开失败现在在调用时同步抛出（旧版在迭代时才抛）；请把 `stream(...)` 调用本身包在 try/catch 中。
- AgentStudio 不支持请求体应用层加密。写请求显式设置 `enableEncrypt(true)` 时，SDK 在发送前报错，不会降级为未加密的请求。
