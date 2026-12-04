# AgentStudio

AgentStudio is the managed-agent platform: environments, agents, sessions, events, files,
memory stores, vaults, skills, webhooks, and scheduled deployments. It is **shared by the 2.x
and 3.0 SDK generations** and is not deprecated.

`client.agentStudio()` lazily mounts a single shared `AgentStudioClient` — workspace and region
forward from the client config, but the 3.0 `baseUrl` does **not** apply; override its endpoint
with `DASHSCOPE_AGENTSTUDIO_URL`. The mounted client derives from the parent client's transport
(one connection pool and interceptor chain: auth, telemetry headers, redacted logging), never
auto-retries, and errors use the 3.0 unchecked exception family. A standalone `AgentStudioClient`
built from its own constructors owns one shared transport across all of its resources.

`ConnectionOptions` still configures the HTTP layer — proxy plus connect/write/read timeouts
(defaults 120s/60s/300s, env-tunable) — and is honored for both the standalone and mounted
clients.

## Resources

| Accessor (`studio.*`) | Manages |
|---|---|
| `environments()` | Sandboxed execution environments |
| `agents()` | Agent definitions (system prompt, model, tools) |
| `dynamicWorkflows()` | Published JavaScript Workflow definitions and fixed versions |
| `sessions()` | Conversation sessions; `sessions().events()` sends/streams events |
| `deployments()` / `deploymentRuns()` | Scheduled agent deployments and their runs |
| `memoryStores()` | Persistent memory: `memories()`, `memoryVersions()` |
| `files()` | Session/agent files |
| `vaults()` | Credential vaults |
| `skills()` | Reusable skills |
| `webhookEndpoints()` | Webhook subscriptions |
| `security()` / `usage()` | Security settings and usage reports |

## End-to-end quickstart

Create environment → create agent → create session → send message → stream events → archive.
Adapted from
[AgentStudioQuickStart](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioQuickStart.java):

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
    .workspace("trial")    // DASHSCOPE_WORKSPACE selects the AgentStudio workspace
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

??? example "Full runnable example: AgentStudioQuickStart.java (auto-synced)"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioQuickStart.java"
    ```

## SSE stream semantics

`AgentStudioEventStream` is `Iterable<Message>` + `Closeable` with deliberate constraints:

- **Single-pass**: the queue drains into one reader; a second `iterator()` throws
  `IllegalStateException`. Open another stream to read events again.
- `textStream()` yields terminal full text; `textDeltas()` yields incremental deltas **only
  when the stream was opened with `event_deltas`** —
  `events().stream(sessionId, Arrays.asList("message"))` (also accepts `"reasoning"`).
- An idle gap longer than the stream timeout throws `ApiTimeoutException` (distinct from real
  end-of-stream).

## Memory stores

Persistent, versioned memory the agent can read. Adapted from
[AgentStudioMemoryStores](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioMemoryStores.java):

```java
MemoryStore store = studio.memoryStores().create(
    MemoryStoreCreateParam.builder()
        .name("demo-preferences")
        .description("Per-user preferences and project context.")  // read by the agent
        .build());

Memory memory = studio.memoryStores().memories().create(store.getId(),
    MemoryCreateParam.builder()
        .path("/formatting_standards.md")
        .content("All reports use GAAP formatting.")
        .build());

// view=full returns content (default basic is metadata only); iteration auto-paginates.
CursorPage<Memory> page = studio.memoryStores().memories()
    .list(store.getId(), MemoryListParam.builder().view("full").build());

// Optimistic-lock update: pass the contentSha256 you read.
Memory updated = studio.memoryStores().memories().update(store.getId(), memory.getId(),
    MemoryUpdateParam.builder()
        .content("All reports use GAAP formatting. ISO-8601 dates.")
        .contentSha256(memory.getContentSha256())
        .build());

// Every mutation produces a version snapshot; versions can be redacted.
studio.memoryStores().memoryVersions().list(store.getId(), MemoryVersionListParam.builder().build());
studio.memoryStores().delete(store.getId());
```

??? example "Full runnable example: AgentStudioMemoryStores.java (auto-synced)"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioMemoryStores.java"
    ```

## Dynamic Workflows

`studio.dynamicWorkflows()` exposes `create`, `retrieve`, `update`, `list`,
`archive`, `listVersions` and `retrieveVersion`. Each operation has an
`Async` counterpart returning `CompletableFuture`. Creation publishes version 1;
updates publish a new immutable version. An empty update leaves the version unchanged.

Updates preserve omitted fields. Set `clearDescription(true)` to send
`description: null`, or `clearInputSchema(true)` to send `input_schema: null`.
An empty `JsonObject` also clears input constraints. Do not combine a clear flag
with a value for the same field.

`list` accepts `limit`, `page` and `includeArchived`; `listVersions` accepts
`limit` and `page`. Both return `CursorPage<DynamicWorkflow>`: iteration fetches
subsequent pages and `getNext()` returns a future. List items include the script
and input schema. Archiving preserves the published status and version; details
and fixed versions remain readable, while updates are rejected.

On Agent creation or update, `multiagent.workflows` controls inline creation
(`inline_agents` and `predefined_agents`), while `multiagent.reuse_workflows`
controls reuse of the bound Workflow IDs and fixed versions. The two permission
switches are independent. Agent Workflow tools initiate execution; the management
resource does not run Workflows. Send the complete nested configuration you intend
to retain on Agent update, and use the returned Agent version for new Sessions.

The example requires `DASHSCOPE_API_KEY` and a configured workspace, for example
`DASHSCOPE_WORKSPACE`. It demonstrates all seven operations, explicit nulls and
Agent bindings, then archives its dedicated Agent and Workflow in `finally`.

??? example "Full runnable example: AgentStudioDynamicWorkflows.java (auto-synced)"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioDynamicWorkflows.java"
    ```

## More examples

- [AgentStudioDeploymentsManage](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioDeploymentsManage.java)
  — scheduled deployments.
- Javadoc:
  [AgentStudio API](../reference/agentstudio.md).

## Migration notes (3.0 re-platform)

The agentstudio implementation now rides the 3.0 transport stack end to end. All resource
constructors, method signatures, models and error behavior are unchanged; notes for code that
reached into internals:

- `param.getHttpBody()` now returns a Jackson `ObjectNode` (was a Gson `JsonObject`) — it is the
  param's serialized request body and not part of the stable surface.
- Public signatures that expose Gson types (`ClientEvents` factories, `SessionEvents.send`'s
  event list, `Message` raw-JSON accessors) are unchanged.
- The wire stays compatible: telemetry headers, request/response JSON and timeout behavior are
  byte-identical; requests never auto-retry; the `User-Agent` string now uses the 3.0 format.
- Stream requests now carry the standard SSE anti-buffering headers
  (`Cache-Control: no-cache`, `X-Accel-Buffering: no`).
