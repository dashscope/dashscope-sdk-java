# Sandbox

Bailian Sandbox provides managed sandbox instances and managed Agent harnesses (DeepSeek
Harness / OpenClaw). The entry point is the standalone, thread-safe `BailianSandboxClient` —
it is **not** mounted through `client.agentStudio()` and has its own HTTP transport. Closing
the client releases local connections only; remote instances keep running until you release
them explicitly.

```java
try (BailianSandboxClient client = BailianSandboxClient.builder()
    .baseUrl(System.getenv("DASHSCOPE_BASE_URL"))   // workspace domain, compatible-mode or proxy path
    .apiKey(System.getenv("DASHSCOPE_API_KEY"))
    .requestTimeout(Duration.ofSeconds(30))         // default 30s
    .pollInterval(Duration.ofMillis(350))           // default 350ms, used by all await* polls
    .build()) {
  // ...
}
```

Platform authentication (`baseUrl` + `apiKey`) is independent from the chat model:
`ModelConfig` never falls back to the platform key or URL.

You can reuse a native SDK `DASHSCOPE_BASE_URL` ending in `/api/v1`. For example,
`https://gateway.example/proxy/api/v1` sends sandbox requests under
`https://gateway.example/proxy/api/v1/agentstudio/sandbox`. The explicit Sandbox endpoint does not depend on the main SDK's region or WebSocket configuration.

## Resources

| Accessor (`client.*`) | Manages |
|---|---|
| `templates()` | Personal templates: create/list/get/update/delete, build status, `awaitReady` |
| `templateFiles()` | Template-file storage: upload, `awaitAvailable`, signed upload, download, delete |
| `sandboxes()` | Sandbox instances: create/connect/list/get/pause/resume/release, `openWebUi` |
| `agents()` | Managed Agent instances: launch/connect/release, sessions, turns, SSE events |

## End-to-end quickstart

Create template → wait for the build → create instance → release instance → delete template.
Adapted from
[SandboxCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/SandboxCreate.java):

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

??? example "Full runnable example: SandboxCreate.java (auto-synced)"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/SandboxCreate.java"
    ```

## Templates and builds

`OfficialImage` names are stable; the concrete image URL is resolved from the current
platform catalog on **every** creation:

| Enum | Image name | Launchable via `agents()` |
|---|---|---|
| `CODE_INTERPRETER` | `code-interpreter-v1` | no |
| `BROWSER` | `browser` | no |
| `ALL_IN_ONE` | `all-in-one` | no |
| `DEEPSEEK_HARNESS` | `deepseek-harness` | yes |
| `OPENCLAW` | `openclaw` | yes |

`awaitReady(templateId, buildId, wait)` polls build status within a single time budget (each
HTTP request and poll interval consumes it) and never resubmits the build:

- A failed build throws `TemplatesClient.BuildFailedException` carrying the full
  `BuildStatus` including the server `reason`.
- An exhausted budget throws `SandboxWaitTimeoutException` — only the local wait expired;
  the build may still finish.

## Managed Agent chat

Launch a harness instance, submit a turn, then release the instance (the personal template
is kept for reuse). Adapted from
[SandboxAgentChat](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/SandboxAgentChat.java):

```java
// Model settings are independent; omit them to keep the image's own configuration.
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

SSE events support cursor resume: `client.agents().turn(turnId).subscribe(afterSequence,
handler)` replays only events after the given sequence; `EventSubscription` is `Closeable`
and exposes `lastSequence()` and `completion()`. `listInstances` / `listSessions` /
`listTurns` return one `AgentPage` (newest first); pass `nextCursor()` back to continue.

??? example "Full runnable example: SandboxAgentChat.java (auto-synced)"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/SandboxAgentChat.java"
    ```

### Attach to an existing Harness sandbox

Copy the ID (`sbx-...`) of a running DeepSeek Harness or OpenClaw sandbox from the console
and set `DASHSCOPE_SANDBOX_ID` to that value. When you specify `sandboxId`, the platform
infers the Harness from the sandbox template. The SDK omits the type and image name
selected by `image(...)`.

**Releasing the Agent also releases the original sandbox.** To keep the sandbox running,
avoid calling `agent.release()` or `client.agents().release(agent.id())`.

```java
AgentHandle agent = client.agents().launch(
    LaunchRequest.image(OfficialImage.OPENCLAW)
        .sandboxId(System.getenv("DASHSCOPE_SANDBOX_ID"))
        .build(),
    Duration.ofMinutes(8));
TurnResult reply = agent.defaultSession()
    .submit("Calculate 7 times 8 and return only the result.").awaitResult(Duration.ofMinutes(3));
System.out.println(reply.text());
```

## Template files

`templateFiles().upload(path)` posts multipart form data; `checking` is a normal initial
state — poll with `awaitAvailable(fileId, wait)` until `available` (a `rejected` / `failed`
state throws immediately). Large files can use the signed flow instead:
`prepareUpload` → `uploadContent` (signed PUT, no platform key sent) → `complete`.
`download(fileId, target)` replaces the target atomically **only** after the full binary
response succeeds; a failed download leaves an existing target untouched.

## Native Web UI

`client.sandboxes().openWebUi(image, options)` boots a local preview backed by a sandbox
instance. `SandboxWebUi.Options` selects reuse: an existing `sandboxId`, a
`readyTemplateId` to create an instance from, or neither to create template and instance.
Closing cleans up **only** resources created by that call; borrowed instances and templates
are preserved. `previewUrl()` is a one-time browser entry — do not log or persist it.

The example reads `DASHSCOPE_SANDBOX_ID` / `DASHSCOPE_SANDBOX_TEMPLATE_ID` for reuse and
requires Node plus a real sandbox; model credentials stay optional for booting.

??? example "Full runnable example: SandboxWebUiOpen.java (auto-synced)"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/agentstudio/SandboxWebUiOpen.java"
    ```

## Errors

- `SandboxApiException` — platform or transport failure with `httpStatus()`, `code()` and
  `requestId()`; transport codes include `REQUEST_TIMEOUT`, `TRANSPORT_ERROR`,
  `WRITE_OUTCOME_UNKNOWN` (a write may still have landed) and `CLIENT_CLOSED`.
- `SandboxWaitTimeoutException` — local wait budget exhausted; inspect `resourceId()`,
  `buildId()` and `lastStatus()`. The remote resource may still be active.

## More examples

- Javadoc: [Sandbox API](../reference/sandbox.md).
- Managed platform resources (environments, agents, sessions): [AgentStudio guide](agentstudio.md).
