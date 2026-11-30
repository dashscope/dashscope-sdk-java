# AgentStudio

AgentStudio 是托管智能体平台：环境、智能体、会话、事件、文件、记忆库、凭据库、技能、Webhook
与定时部署。它由 **2.x 与 3.0 两代 SDK 共享**，不在废弃之列。

`client.agentStudio()` 惰性挂载一个共享的 `AgentStudioClient` —— workspace 与 region 从客户端
配置转发，但 3.0 的 `baseUrl` **不**作用于它；用 `DASHSCOPE_AGENTSTUDIO_URL` 覆盖其端点。该子区
自行分配 HTTP client；错误使用 3.0 unchecked 异常族。

## 资源

| 访问器（`studio.*`） | 管理内容 |
|---|---|
| `environments()` | 沙箱执行环境 |
| `agents()` | 智能体定义（系统提示词、模型、工具） |
| `sessions()` | 会话；`sessions().events()` 发送/流式读取事件 |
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

## 更多示例

- [AgentStudioDeploymentsManage](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioDeploymentsManage.java)
  —— 定时部署。
- Javadoc：
  [applications.agentstudio](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/applications/agentstudio/package-summary.html)。