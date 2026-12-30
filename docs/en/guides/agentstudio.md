# AgentStudio

AgentStudio is the managed-agent platform: environments, agents, sessions, events, files,
memory stores, vaults, skills, webhooks, and scheduled deployments. It is **shared by the 2.x
and 3.0 SDK generations** and is not deprecated.

`client.agentStudio()` lazily mounts a single shared `AgentStudioClient`. Workspace and region
forward from the client config; the 3.0 `baseUrl` does **not** apply — override the endpoint with
`DASHSCOPE_AGENTSTUDIO_URL`. All resources share one transport (connection pool + auth/logging
interceptors), never auto-retry, and throw the 3.0 unchecked exception family. `ConnectionOptions`
still sets proxy and connect/write/read timeouts (120s/60s/300s defaults, env-tunable).

## Resources

| Accessor (`studio.*`) | Manages |
|---|---|
| `environments()` | Sandboxed execution environments |
| `agents()` | Agent definitions (system prompt, model, tools) |
| `dynamicWorkflows()` | Published JavaScript Workflow definitions and fixed versions |
| `sessions()` | Conversation sessions; `sessions().events()` sends/streams events, `sessions().inbox()` steers waiting messages |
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

## Session inbox (steering)

Messages sent while a turn is running wait as `next_turn` by default. Read the
queue with `sessions().inbox().list(sessionId)` and steer a waiting message into
the running turn with `sessions().inbox().steer(sessionId, eventId)` — steering
never creates a new turn. `edit(...)` replaces a pending message's content and
`cancel(...)` withdraws it.

You can also steer at send time by passing a
`com.alibaba.dashscope.applications.agentstudio.model.DeliveryMode`:

```java
// queue for the next turn (the default when delivery is omitted)
studio.sessions().events().send(sessionId,
    Collections.singletonList(ClientEvents.userMessage("hello")),
    DeliveryMode.NEXT_TURN);

// inject into the currently running turn
studio.sessions().events().send(sessionId,
    Collections.singletonList(ClientEvents.userMessage("stop and reply")),
    DeliveryMode.STEER);
```

The inbox list carries `items` (pending, editable) plus `steered` (terminal
projection); no turn identifier is read or written by the client.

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

## Deployments

Each deployment run creates a session with the configured resources and sandbox
settings. Updates apply to future sessions. The `Async` methods return `CompletableFuture`.

Use `studio.deployments()` with an existing agent ID (`agentId`). This example
mounts the `main` branch of a private HTTPS repository and a read-only built-in
memory store. It keeps sandbox snapshots for two days.

Import `Deployment` and `DeploymentSandbox` from `com.alibaba.dashscope.applications.agentstudio.model`
and the parameter classes from `com.alibaba.dashscope.applications.agentstudio.param`.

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

- **Git** — Omit `authorizationToken` for a public repository. For the same
  repository URL, omit the token on update to keep it or supply a new one to
  replace it. On retrieved and listed resources, `getHasAuthorizationToken()`
  reports whether a token is set. The token itself is never returned.
  An optional `mountPath` must be under `/workspace/`.
- **Files** — Use type `file` with `fileId` and a `mountPath` under `/uploads/`.
- **Memory** — Use one provider per deployment. Both providers require
  `memoryStoreId` and omit `mountPath`. The built-in provider is `default`.
  Bailian (`agentstudio_memory`) requires `entityId` (4–64 characters).
  It also accepts `projectIds` (up to five distinct IDs), `profileSchema`
  and `description`. Both support `instructions` and `access` (`read_only`
  or `read_write`).
- **Snapshots** — A Git mount always enables snapshots. When enabled, retention
  defaults to three days. Set `snapshotPersistentSeconds` in seconds for 1–30 whole
  days. Omit the retention when disabling snapshots.

Omit `resources` on update to keep all mounts. Supplying a list replaces all
mounts, and `resources(Collections.emptyList())` removes them. The following update replaces
both mounts with a Bailian memory store and disables snapshots.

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

- Sandbox instances and managed Agent harnesses: [Sandbox guide](sandbox.md).
- [AgentStudioDeploymentsManage](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/AgentStudioDeploymentsManage.java)
  — scheduled deployments.
- Javadoc:
  [AgentStudio API](../reference/agentstudio.md).

## Migration notes (3.0 re-platform)

- `getHttpBody()` still returns a Gson `JsonObject`; callers compiled against 3.0.0 do not need to recompile to use it.
- Internal protocol/utils classes removed; `User-Agent` uses the 3.0 format.
- CRUD calls carry a whole-call timeout equal to the read timeout (the fork had none); uploads are exempt.
- Files and input streams are streamed as multipart bodies, not buffered in heap. Async requests use the global and per-host limits of the OkHttp dispatcher.
- Response fields exposed as Gson trees (`ContentBlock.DataContent.data`, `Message` raw payloads,
  `SessionEvents.send` results) round floating-point numbers through `double`: decimals beyond
  ~17 significant digits lose precision (the fork kept the raw number text). Request-side
  serialization keeps full precision.
- When standalone `Files` or `SessionEvents` is constructed without a `baseUrl`, transfers and SSE honor `DASHSCOPE_AGENTSTUDIO_URL` (then `AGENTSTUDIO_URL`) ahead of their defaults. Ordinary CRUD endpoint resolution is unchanged.
- `SessionEvents.stream()` now raises open failures synchronously at call time (the fork raised
  them during iteration); wrap the `stream(...)` call itself in try/catch.
- AgentStudio does not support application-layer request encryption. Writes with `enableEncrypt(true)` fail before sending; the SDK does not silently send an unencrypted body.
