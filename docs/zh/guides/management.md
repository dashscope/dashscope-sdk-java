# 管理面（RAM）

`ManagementClient` 是**只读管理面**：业务空间、模型目录、API Key、账单与 Token 套餐订阅。它访问
`modelstudio.{region}.aliyuncs.com`，每个请求都用**阿里云 AK/SK（ACS3-HMAC-SHA256）**签名——而不是
推理客户端使用的 DashScope API Key。全部 14 个操作均为读取，不提供任何创建、修改或删除能力。

它面向 **ToB 自助业务系统的后端服务**：你的服务端为每个租户凭证（AK/SK、STS 或桥接的
`CredentialProvider`）构建一个 `ManagementClient`，即可在自己的产品内自助查询并展示业务空间、
API Key、账单与 Token 套餐，无需引导用户登录阿里云控制台。

改编自可运行示例
[ManagementReadOnly](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/management/ManagementReadOnly.java)。

??? example "完整可运行示例：ManagementReadOnly.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/management/ManagementReadOnly.java"
    ```

## 凭证

凭证链按以下顺序解析：

1. 调用方提供的 `credentialProvider`（可桥接官方 `credentials-java` 或任意凭证来源）。
2. 构建器上显式传入的 `accessKeyId` / `accessKeySecret`（STS 场景可再加 `securityToken`）。
3. 环境变量：`ALIBABA_CLOUD_ACCESS_KEY_ID`、`ALIBABA_CLOUD_ACCESS_KEY_SECRET`，可选
   `ALIBABA_CLOUD_SECURITY_TOKEN`——每次解析都会重新读取，凭证轮换后自动生效。

```java
import com.alibaba.dashscope.management.ManagementClient;

// 环境变量链（ALIBABA_CLOUD_*），region 默认 cn-beijing。
try (ManagementClient client = ManagementClient.builder().build()) {
  // ...
}

// 显式 AK/SK 并指定其他地域。
ManagementClient explicit = ManagementClient.builder()
    .accessKeyId(System.getenv("ALIBABA_CLOUD_ACCESS_KEY_ID"))
    .accessKeySecret(System.getenv("ALIBABA_CLOUD_ACCESS_KEY_SECRET"))
    .region("ap-southeast-1")
    .build();
```

RAM 身份需要具备 ModelStudio 只读权限：缺少权限会抛出 `PermissionDeniedException`，凭证错误则抛出
`AuthenticationException`。

### 地域与 Endpoint

Endpoint 按 `modelstudio.{region}.aliyuncs.com` 推导（默认地域 `cn-beijing`）。地域标签按 DNS
label 校验：非法标签直接报错，未知但合法的标签仅记录警告。显式 `endpoint("host[:port]")` 会覆盖
推导出的主机名并完全跳过地域校验——适用于自定义网关与本地 Mock。

## 业务空间与模型目录

```java
import com.alibaba.dashscope.management.types.ListWorkspacesParams;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.management.types.Workspace;

// 单页结果；nextToken 翻页已自动绑定。
TokenPage<Workspace> page = client.workspaces().list(
    ListWorkspacesParams.builder().maxResults(20).build());
for (Workspace ws : page) {
  System.out.println(ws.getWorkspaceId() + " " + ws.getWorkspaceName());
}

// 遍历所有页。
for (TokenPage<Workspace> p : page.iterPages()) {
  p.forEach(ws -> System.out.println(ws.getWorkspaceId()));
}
```

子资源同属一个管理面：

```java
client.workspaces().models().list();       // 当前凭证可见的模型目录
client.workspaces().limits().list();       // 业务空间维度的模型限流
client.workspaces().permissions().list(    // 此处 workspaceId 必填
    ListModelPermissionsParams.builder().workspaceId("ws-...").build());
```

## API Key 与密钥脱敏

API Key 的值以 `SecretValue` 返回：`toString()`（及 JSON 序列化）自动脱敏为 `***` + 末 4 位；只有显式
调用 `getValue()` 才返回明文。日志与异常正文同样经过脱敏。

```java
import com.alibaba.dashscope.management.types.ApiKey;

TokenPage<ApiKey> keys = client.apiKeys().list();
for (ApiKey key : keys) {
  System.out.println(key.getApiKeyId() + " " + key.getApiKeyValue()); // 已脱敏
}
ApiKey one = client.apiKeys().get(keys.getItems().get(0).getApiKeyId());
```

## 账单

```java
import com.alibaba.dashscope.management.types.BillingOverview;
import com.alibaba.dashscope.management.types.GetBillingOverviewParams;

BillingOverview overview = client.billing().overview();
System.out.println(overview.getTotalAmount() + " " + overview.getCurrency());

// 指定月份并按维度分组。
client.billing().overview(GetBillingOverviewParams.builder()
    .billMonth("2026-12")
    .groupBy(java.util.Arrays.asList("workspace"))
    .build());

client.billing().trend();  // 时间序列趋势，参数族相同
```

## Token 套餐

Token 套餐网关返回 PascalCase 信封，并使用**偏移分页**（`PageNum`/`PageNo` + `PageSize`，默认每页
20 条），与 modelstudio 的 token 翻页不同：

```java
import com.alibaba.dashscope.management.types.OrgMemberPage;
import com.alibaba.dashscope.management.types.SeatPage;

client.tokenPlan().account().get();          // 账号详情与组织成员关系
OrgMemberPage members = client.tokenPlan().members().list();
SeatPage seats = client.tokenPlan().seats().list();
client.tokenPlan().subscription().stats();   // 席位总量 / 剩余额度
client.tokenPlan().sharedPackages().list();  // 共享 Token 包

// 偏移分页用 nextPage() 前进；即使网关在后续页省略 PageNo，
// 也会按请求时的游标继续翻页。
OrgMemberPage next = members.nextPage();     // 翻完后返回 null
```

## 异步客户端

`ManagementAsyncClient` 以 `CompletableFuture` 镜像全部资源，线上请求与同步客户端完全一致：

```java
import com.alibaba.dashscope.management.ManagementAsyncClient;

try (ManagementAsyncClient async = ManagementAsyncClient.builder().build()) {
  TokenPage<Workspace> first = async.workspaces().list().get();
  first.iterPagesAsync(p -> p.forEach(ws -> System.out.println(ws.getWorkspaceId())))
      .get();
}
```

异步客户端取回的分页是**仅限异步遍历**的：对其调用 `nextPage()` / `iterPages()` 会抛出
`IllegalStateException`（请改用 `nextPageAsync()` / `iterPagesAsync()`），避免调用线程被意外阻塞。

## 错误、重试与原始响应

- 默认失败即抛出 SDK 统一异常（`AuthenticationException`、`PermissionDeniedException`、
  `NotFoundException`、`RateLimitException`、`ServiceUnavailableException`、`BadRequestException`、
  `InternalServerException`）：先按网关错误码映射，再按 HTTP 状态兜底。每个异常都携带脱敏后的
  正文、消息与 `requestId`。
- `raiseOnError(false)` 改为返回失败信封：在任意模型或分页上检查 `isError()`、`getCode()`、
  `getRequestId()`、`getStatusCode()`。
- GET 读取在 `{408, 409, 429, 500, 502, 503, 504}` 上自动指数退避重试（默认预算 2 次，
  `maxRetries(0)` 关闭）；遵循 `Retry-After` 与 `X-Should-Retry`。
- 每个操作都有 `*Raw` 变体，返回未解析的 `ResponseEnvelope`。
- `withOptions(ManagementOptions.builder()...build())` 派生共享连接池的客户端；关闭派生客户端
  不会影响父客户端。凭证覆盖按整体生效（`credentialProvider`，或 id+secret 及可选 token）；
  只传部分凭证字段的覆盖会被拒绝。

```java
import com.alibaba.dashscope.management.ManagementOptions;

ManagementClient lenient = client.withOptions(
    ManagementOptions.builder().raiseOnError(false).maxRetries(0).build());
TokenPage<Workspace> page = lenient.workspaces().list();
if (page.isError()) {
  System.out.println(page.getCode() + " requestId=" + page.getRequestId());
}
```

异常体系详见[错误与诊断](errors.md)；SDK 级日志/环境开关见[配置](configuration.md)（管理面传输层同样
支持 `DASHSCOPE_NETWORK_LOGGING_LEVEL` 与 `DASHSCOPE_DISABLE_SDK_HEADERS`）。