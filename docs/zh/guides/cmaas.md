# CMaaS 机密推理

CMaaS（Confidential Model-as-a-Service）通过 TEE 网关提供对话推理。主要入口是独立的
`com.alibaba.dashscope.applications.cmaas.Client` —— 它**不**经过 `DashScopeClient`，也不共享其凭据、
端点或连接池。创建客户端即可准备会话密钥协商、Intel TDX 证明（attestation）校验与请求体
加密（请求和响应体均使用每次会话派生的密钥端到端加密）。如果应用已有自己的 HTTP 传输，或本身
就是 OpenAI / Anthropic 协议的服务端，也可以改用下文「集成方式」中的
`CmaasInterceptor`、`CmaasProtocolProxy` 或 `CmaasEngine` 入口。

## 选择 API

| 需求 | 入口 |
|---|---|
| 以 OkHttp 拦截器接入 OpenAI / Anthropic 协议 | `CmaasInterceptor` |
| 原始协议 JSON 请求/响应与协议级错误映射 | `CmaasProtocolProxy` |
| 自带 HTTP 传输：封装请求、由调用方发送、解密响应 | `CmaasEngine` |
| 带自动会话恢复的类型化同步 / 流式对话 | `Client.chat(ChatCompletionRequest)` → `ChatCompletion`（或 `stream()`） |

## 最小可用流程

前置条件：JDK 8+、可用的 CMaaS 模型 API Key，以及到网关、PCCS（获取 TDX quote 配套数据）和
默认透明日志的 HTTPS 出网能力。

```java
Options options = new Options()
    .setApiKey(System.getenv("DASHSCOPE_API_KEY"))
    .setModel(System.getenv("CMAAS_MODEL"));
String endpoint = System.getenv("CMAAS_ENDPOINT");
if (endpoint != null && !endpoint.isEmpty()) {
  options.setEndpoint(endpoint);
}
try (Client client = Client.create(options)) {
  ChatCompletion completion = client.chat(
      new ChatCompletionRequest()
          .setMessages(Collections.singletonList(
              Message.builder().role("user").content("用一句话解释什么是机密计算。").build()))
          .setMaxTokens(256));
  System.out.println(completion.getContent());
  System.out.println(completion.getAttestation().isFallbackUsed());
}
```

未设置 `endpoint` 时，`baseUrl` / `workspace` / `region` 走标准 SDK 配置解析（与环境变量及
`~/.dashscope/config.toml` 一致），并自动追加 `/services`。显式设置的 `endpoint`（如
`CMAAS_ENDPOINT`）会按原样使用，需包含完整路径（例如 `https://<host>/api/v1/services`），不会自动补 `/services`。

流式调用使用同一请求对象并设置 `setStream(true)`，`stream()` 返回 `Flowable`：

```java
client.chat(request.setStream(true)).stream()
    .blockingForEach(chunk -> {
      if (chunk.getContent() != null) {
        System.out.print(chunk.getContent());
      }
    });
```

??? example "完整可运行示例：CmaasClientUsage.java（自动同步）"
    ```java
    --8<-- "examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasClientUsage.java"
    ```

## 集成方式

上面的类型化客户端是默认路径。如果应用已有自己的 HTTP 传输或已经是某种协议的服务端，可改用
下面三种底层入口；它们复用相同的 `Options` 配置项、证明校验与会话恢复流程。

### OkHttp 拦截器：`CmaasInterceptor`

挂到 `OkHttpClient` 上后，照常发送 OpenAI / Anthropic 请求体即可，拦截器会透明地
完成协商、加密、发送与解密。按协议选择 `CmaasInterceptor.auto(client)`、
`openAiChatCompletion(client)` 或 `anthropicMessages(client)`；`auto`
根据请求路径自动识别，例如以 `/v1/chat/completions`（OpenAI Chat Completions）或
`/v1/messages`（Anthropic Messages）结尾的路径，其他无法识别的 JSON 对象请求路径会被拒绝。
模型名随每个请求体传入，因此一个 `Client` 可服务所有请求；示例中的占位 URL 会被改写到 CMaaS
端点。

```java
try (Client client = Client.create(options)) {
  OkHttpClient http = new OkHttpClient.Builder()
      .addInterceptor(CmaasInterceptor.auto(client))
      .build();
  // 按 OpenAI / Anthropic 格式正常 POST。
}
```

### 原始协议 JSON：`CmaasProtocolProxy`

`CmaasProtocolProxy` 接收各协议的完整请求 JSON，返回响应 JSON；`*Stream` 变体返回
`Flowable<String>`，其中 OpenAI 每项是解密后的分片 JSON，Anthropic 每项是完整 SSE 帧。
错误通过 `toOpenAiErrorJson(...)` / `toAnthropicErrorJson(...)` 转换为所选协议的
错误结构，因此可以直接在前面挂一个既有的 OpenAI 或 Anthropic 兼容服务端。

```java
try (CmaasProtocolProxy proxy = new CmaasProtocolProxy(client)) {
  String openAi = proxy.openAiChatCompletion(openAiRequestJson);
  proxy.anthropicMessagesStream(anthropicRequestJson).blockingForEach(System.out::println);
}
```

代理内部的 `CmaasJsonClient` 有意设为包内私有；原始信封接入请使用代理。

### 自带 HTTP 传输：`CmaasEngine`

`CmaasEngine` 负责密钥协商、证明校验与请求体加解密，但把传输交给你。`encrypt(...)` 返回的
`SealedRequest` 中，`request()` 就是普通的 `HttpRequest`（`getUrl()`、`getHeaders()`、
`getBody()` 以及单请求超时），任何 HTTP 客户端都能发送。

```java
try (CmaasEngine engine = CmaasEngine.create(options)) {
  CmaasEngine.Protocol protocol = CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION;
  CmaasEngine.SealedRequest sealed = engine.encrypt(protocol, requestJson, null);
  try {
    // 用你自己的 HTTP 客户端发送 sealed.request()，再把 status/headers/body 交回给 Engine。
    if (status == 422) {
      sealed = engine.recover(sealed, protocol, status, headers, body);
      // 使用新的会话密钥重发 sealed.request()。
    }
    String plaintext = engine.decrypt(sealed, status, headers, body);
  } finally {
    sealed.session().close();
  }
}
```

`Protocol` 支持 `OPENAI_CHAT_COMPLETION` 和 `ANTHROPIC_MESSAGES`，请求 JSON 需与
所选格式一致。SSE 场景打开 `engine.decryptStream(sealed, status, headers)`，把每行原始数据交给
`onLine(line)`，结束调用 `finish()`，可恢复错误用 `recover(sealed, protocol, decryptor)` 处理。
完整循环（含首个 SSE 错误在恢复决策前的缓冲）见
[CmaasEngineUsage.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasEngineUsage.java)。

## 请求的保护过程

1. **密钥协商。** 客户端生成临时 ECDH 密钥对并调用网关的密钥协商接口。会话按模型池化
   （默认 8192 个会话、480s 滑动 TTL），连续调用会复用已校验的会话；每次协商都会派生新的
   会话密钥。
2. **证明校验。** 返回的证明材料会校验：
   - Intel TDX quote：配套数据来自 PCCS（PCK 证书、TCB info、QE identity、CRL），并结合
     TDX event log 重放校验；
   - 透明日志条目（Rekor v1 签名 checkpoint、包含性证明、SET）；
   - quote 中的 TEE measurement 与 manifest 交叉校验。
3. **加密。** 请求与响应体使用派生出的会话密钥加密，只有密文离开 TEE 边界。

## 证明回退

`Options.isAllowAttestationFallback()` 默认为 **`false`**：任何证明或透明日志校验失败都会
中止密钥协商，调用失败。

确实需要在证明基础设施尚未稳定时保持可用的早期接入环境，可以显式开启
`.setAllowAttestationFallback(true)`。开启后：

- 证明或透明日志校验失败时，客户端打印 `[SECURITY][WARN]` 日志，并**继续使用未校验证实的
  服务端**，而不是中止调用。
- 调用仍然成功并继续派生会话密钥 —— 临时公钥份额的签名校验**不会**被跳过；被降级的只有
  TEE / 透明日志校验结果。
- 回退状态可观测：`AttestationResult.isFallbackUsed()` 为 `true`，
  `getFallbackReason()` 带失败原因，`getVerifiedAt()` 为 `null`；写入的审计记录会置
  `attestation_fallback_used=true` 并附带原因。
- 发生回退时，SDK 不会缓存本次公钥校验结果。后续请求仍可复用该会话。下次协商密钥时，
  若该公钥没有有效的校验缓存，SDK 会重新校验证明和透明日志。

## 公钥校验缓存（TTL）

校验成功后，服务端公钥按 PEM 缓存在内存中（`PubKeyCache`）。`Options.setPubKeyCacheTtl(Duration)`
控制信任有效期：

| 取值 | 行为 |
|---|---|
| 未设置（`null`） | 默认 12 小时 |
| 零值（`Duration.ZERO`） | 默认 12 小时（与未设置相同） |
| 负值（如 `Duration.ofSeconds(-1)`） | 关闭公钥校验缓存，每次密钥协商都重新校验 |
| 正值 | 条目在该时长内受信 |

命中缓存会跳过同一服务端公钥的 TEE / 透明日志重复校验与配套数据拉取，但每次协商仍需从
临时公钥份额派生新的会话密钥。公钥校验缓存的有效期不影响已建立会话的复用。

## 透明报告

客户端把校验材料持久化到本地以便离线审计，**默认开启**；`AttestationResult.getBundle()`
也把同样的证据暴露给应用。

- `Options.setDisableTransparencyReport(true)` 关闭持久化。
- `Options.setTransparencyReportDir(path)` 指定目录（默认为当前用户的应用数据目录）。
- `Options.isNoPromptInTransparencyReport()` 默认为 `true`：只在 `attestation-materials/`
  下保存可复用的证明材料，**不**创建或追加逐请求 JSONL 记录，因此 prompt 不会落盘。设为
  `false` 才会追加逐请求审计记录（记录中包含 prompt）。
- `Options.setTransparencyLogs(...)` 替换默认透明日志集合（Rekor v1 Sigstore：
  `https://rekor.sigstore.dev`；OpenAnolis：`https://rekor.openanolis.cn`）。

默认目录（`Report.defaultReportDir()`）：

| 操作系统 | 目录 |
|---|---|
| macOS | `~/Library/Application Support/dashscope-confidential-maas/transparency-reports` |
| Windows | `%APPDATA%\dashscope-confidential-maas\transparency-reports` |
| Linux 等 | `$XDG_DATA_HOME/dashscope-confidential-maas/transparency-reports`，未设置时回退到 `~/.local/share/...` |

文件布局：

| 文件 | 写入时机 | 内容 |
|---|---|---|
| `attestation-materials/<sha256>.json` | 证明校验成功（按材料哈希去重） | TEE 证据与透明日志材料，可用于离线复验 |
| `reports-YYYY-MM-DD-<pid>.jsonl` | 每次推理调用，且 `noPromptInTransparencyReport=false` | 每行一条 `TransparencyAuditRecord`：`request_id`、时间戳、`verified_at`、模型、prompt、状态、错误、`attestation_fallback_used` / `reason`、`attestation_material_id`、服务端公钥、临时公钥份额、签名 |

## PCCS 与附加请求头

TDX quote 的配套数据在证明校验期间从 PCCS 拉取。解析优先级：

1. `Options.setPccsUrl(url)`
2. 环境变量 `PCCS_URL`
3. 默认 `https://sgx-dcap-server.cn-hangzhou.aliyuncs.com/sgx/certification/v4/`

**不会**读取宿主机本地的 Intel QCNL 配置文件（如 `/etc/sgx_default_qcnl.conf`）。配套数据在
内存中缓存 3 天，失败后 5 分钟重试退避，HTTP 超时 30 秒。

| 配置 | 方式 | 格式 |
|---|---|---|
| PCCS 附加请求头 | 环境变量 `PCCS_EXTRA_HEADERS` | `Name=Value,Name2=Value2`（值需 URL 编码） |
| 网关附加请求头 | `Options.setGatewayExtraHeaders(map)` / `addGatewayExtraHeader(name, value)` | 按请求头名组织；合并并覆盖 `CMAAS_GATEWAY_EXTRA_HEADERS` 中的同名项（空列表表示删除该头） |
| 网关附加请求头（环境变量） | 环境变量 `CMAAS_GATEWAY_EXTRA_HEADERS` | `Name=Value,Name2=Value2`（值需 URL 编码） |
| HTTP 代理 | 环境变量 `DASHSCOPE_PROXY_HOST` + `DASHSCOPE_PROXY_PORT` | HTTP 代理主机 / 端口（端口默认 443；端口值无法解析时回退 443） |
| 自定义 HTTP 客户端 | `Options.setHttpClient(client)` | 为该 Client 的网关与 PCCS 流量指定代理、TLS socket 工厂或证书信任库；SDK 仍在其上叠加自身超时与重试。未指定时复用 SDK 默认客户端与连接池，不同 Client 之间互不影响。走 `CmaasInterceptor` 时协商流量同样走这里，请把同一份代理/TLS 配置也传给本选项 |

## 会话恢复与错误

网关接受 HTTP 请求后，会话密钥可能变得不可用，此时网关会在响应内给出可恢复错误：

- 可恢复错误码：`SessionKeyUnavailable` 与 `UnprocessableEntity`。
- 仅当**尚未向调用方交付第一个内容分片**时才会恢复：客户端重新协商并重试请求；协商与重试
  预算在打开阶段与读取阶段共享（默认首次请求 + 2 次重试）。
- 识别范围包括 HTTP >= 400 响应（即使 SSE 帧没有 `event:` 标记）、带标记的 `event: error`
  帧，以及 HTTP >= 400 响应上的 EOF（报网关错误，而不是把截断响应当成功）。
- 一旦已交付内容分片，或遇到不可恢复错误，直接抛出失败，绝不重试，避免调用方看到重复输出。

失败以非受检异常抛出（通常为携带 status、code、request id 的 `ApiStatusException`）；消息
会区分传输错误、网关拒绝与校验失败。

## 更多示例

- Javadoc 与配置参考：[CMaaS API](../reference/cmaas.md)。
- OkHttp 拦截器：[CmaasInterceptorUsage.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasInterceptorUsage.java)。
- 本地协议代理 / 网关：[CmaasProtocolProxyUsage.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasProtocolProxyUsage.java)、[CmaasGatewayServer.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasGatewayServer.java)。
- 自带 HTTP 传输：[CmaasEngineUsage.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasEngineUsage.java)。
- 类型化客户端：[CmaasClientUsage.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasClientUsage.java)（已嵌入上方）。
