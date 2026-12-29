# Management (RAM)

`ManagementClient` is the **read-only management plane**: workspaces, the model catalog, API keys,
billing and token-plan subscriptions. It talks to `modelstudio.{region}.aliyuncs.com` and signs
every request with **Alibaba Cloud AK/SK (ACS3-HMAC-SHA256)** — not the DashScope API key used by
the inference clients. All 14 operations are reads; nothing here creates, mutates or deletes.

It is built for **ToB self-service business-system backends**: your backend service constructs one
`ManagementClient` per tenant credential (AK/SK, STS, or a bridged `CredentialProvider`) and
surfaces workspace / API-key / billing / token-plan data inside your own product — no aliyun
console login required for your users.

Adapted from the runnable
[ManagementReadOnly](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/management/ManagementReadOnly.java).

??? example "Full runnable example: ManagementReadOnly.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/management/ManagementReadOnly.java"
    ```

## Credentials

The credential chain resolves in order:

1. A caller-supplied `credentialProvider` (bridge to the official `credentials-java` or any source).
2. Explicit `accessKeyId` / `accessKeySecret` (plus optional `securityToken` for STS) on the builder.
3. Environment: `ALIBABA_CLOUD_ACCESS_KEY_ID`, `ALIBABA_CLOUD_ACCESS_KEY_SECRET`, and optionally
   `ALIBABA_CLOUD_SECURITY_TOKEN` — re-read on every resolve, so rotated credentials are picked up.

```java
import com.alibaba.dashscope.management.ManagementClient;

// Environment chain (ALIBABA_CLOUD_*), region defaults to cn-beijing.
try (ManagementClient client = ManagementClient.builder().build()) {
  // ...
}

// Explicit AK/SK and a different region.
ManagementClient explicit = ManagementClient.builder()
    .accessKeyId(System.getenv("ALIBABA_CLOUD_ACCESS_KEY_ID"))
    .accessKeySecret(System.getenv("ALIBABA_CLOUD_ACCESS_KEY_SECRET"))
    .region("ap-southeast-1")
    .build();
```

The RAM identity needs ModelStudio read permissions; a missing permission surfaces as
`PermissionDeniedException`, a bad credential as `AuthenticationException`.

### Region and endpoint

The endpoint is derived as `modelstudio.{region}.aliyuncs.com` (default region `cn-beijing`).
Region labels are validated as DNS labels: invalid labels fail fast, unknown-but-safe labels log a
warning. An explicit `endpoint("host[:port]")` overrides the derived host and bypasses region
validation entirely — useful for gateways and local mocks.

## Workspaces and the model catalog

```java
import com.alibaba.dashscope.management.types.ListWorkspacesParams;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.management.types.Workspace;

// One page; nextToken pagination is bound automatically.
TokenPage<Workspace> page = client.workspaces().list(
    ListWorkspacesParams.builder().maxResults(20).build());
for (Workspace ws : page) {
  System.out.println(ws.getWorkspaceId() + " " + ws.getWorkspaceName());
}

// Walk every page.
for (TokenPage<Workspace> p : page.iterPages()) {
  p.forEach(ws -> System.out.println(ws.getWorkspaceId()));
}
```

Sub-resources share the same plane:

```java
client.workspaces().models().list();       // model catalog visible to the credential
client.workspaces().limits().list();       // per-workspace rate limits
client.workspaces().permissions().list(    // workspaceId is required here
    ListModelPermissionsParams.builder().workspaceId("ws-...").build());
```

## API keys and secret masking

API key values come back as `SecretValue`: `toString()` (and JSON serialization) mask them as
`***` + last 4 characters; only the explicit `getValue()` returns plaintext. Logs and exception
bodies are redacted the same way.

```java
import com.alibaba.dashscope.management.types.ApiKey;

TokenPage<ApiKey> keys = client.apiKeys().list();
for (ApiKey key : keys) {
  System.out.println(key.getApiKeyId() + " " + key.getApiKeyValue()); // masked
}
ApiKey one = client.apiKeys().get(keys.getItems().get(0).getApiKeyId());
```

## Billing

```java
import com.alibaba.dashscope.management.types.BillingOverview;
import com.alibaba.dashscope.management.types.GetBillingOverviewParams;

BillingOverview overview = client.billing().overview();
System.out.println(overview.getTotalAmount() + " " + overview.getCurrency());

// Grouped overview for a specific month.
client.billing().overview(GetBillingOverviewParams.builder()
    .billMonth("2026-12")
    .groupBy(java.util.Arrays.asList("workspace"))
    .build());

client.billing().trend();  // time-series trend, same parameter family
```

## Token plan

The token-plan gateway answers PascalCase envelopes and **offset pagination** (`PageNum`/`PageNo` +
`PageSize`, default page size 20), unlike the modelstudio token lists:

```java
import com.alibaba.dashscope.management.types.OrgMemberPage;
import com.alibaba.dashscope.management.types.SeatPage;

client.tokenPlan().account().get();          // account detail + org memberships
OrgMemberPage members = client.tokenPlan().members().list();
SeatPage seats = client.tokenPlan().seats().list();
client.tokenPlan().subscription().stats();   // seat totals / remaining credits
client.tokenPlan().sharedPackages().list();  // shared token packages

// Offset pages advance with nextPage(), tracking the requested cursor even when
// the gateway omits PageNo on later pages.
OrgMemberPage next = members.nextPage();     // null when exhausted
```

## Async client

`ManagementAsyncClient` mirrors every resource with `CompletableFuture` return types and puts the
same requests on the wire:

```java
import com.alibaba.dashscope.management.ManagementAsyncClient;

try (ManagementAsyncClient async = ManagementAsyncClient.builder().build()) {
  TokenPage<Workspace> first = async.workspaces().list().get();
  first.iterPagesAsync(p -> p.forEach(ws -> System.out.println(ws.getWorkspaceId())))
      .get();
}
```

Pages fetched through the async client are **async-only**: calling `nextPage()` / `iterPages()` on
them throws `IllegalStateException` (use `nextPageAsync()` / `iterPagesAsync()`), so a caller thread
is never blocked by accident.

## Errors, retries and raw access

- By default failures raise the shared SDK exceptions (`AuthenticationException`,
  `PermissionDeniedException`, `NotFoundException`, `RateLimitException`,
  `ServiceUnavailableException`, `BadRequestException`, `InternalServerException`), mapped from the
  gateway error code first and the HTTP status second. Every exception carries the redacted body,
  message and `requestId`.
- `raiseOnError(false)` returns failed envelopes instead: check `isError()`, `getCode()`,
  `getRequestId()`, `getStatusCode()` on any model or page.
- GET reads retry automatically on `{408, 409, 429, 500, 502, 503, 504}` with exponential backoff
  (default budget 2, `maxRetries(0)` disables); `Retry-After` and `X-Should-Retry` are honored.
- Every operation has a `*Raw` variant returning the unparsed `ResponseEnvelope`.
- `withOptions(ManagementOptions.builder()...build())` derives a client sharing the connection
  pool; closing the derived client never shuts down the parent. Credential overrides rebind as a
  whole unit (a `credentialProvider`, or an id+secret pair with optional token); partial
  credential overrides are rejected.

```java
import com.alibaba.dashscope.management.ManagementOptions;

ManagementClient lenient = client.withOptions(
    ManagementOptions.builder().raiseOnError(false).maxRetries(0).build());
TokenPage<Workspace> page = lenient.workspaces().list();
if (page.isError()) {
  System.out.println(page.getCode() + " requestId=" + page.getRequestId());
}
```

See [Errors and Diagnosis](errors.md) for the exception hierarchy and
[Configuration](configuration.md) for the SDK-wide logging/env switches (the management transport
honors `DASHSCOPE_NETWORK_LOGGING_LEVEL` and `DASHSCOPE_DISABLE_SDK_HEADERS` too).