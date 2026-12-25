# CMaaS（机密推理）

| API | 用途 |
| --- | --- |
| {{ javadoc("CmaasInterceptor", "applications/cmaas/CmaasInterceptor.html") }} | OkHttp 拦截器，支持 `openAiChatCompletion`、`anthropicMessages` 与 `auto` 协议。 |
| {{ javadoc("CmaasProtocolProxy", "applications/cmaas/CmaasProtocolProxy.html") }} | 原始协议 JSON 代理，支持 OpenAI / Anthropic 并映射各协议错误。 |
| {{ javadoc("CmaasEngine", "applications/cmaas/CmaasEngine.html") }} | 自带 HTTP 传输：封装请求、由调用方发送、解密响应，并对可恢复的 `422` 会话错误重新协商。 |
| {{ javadoc("Client", "applications/cmaas/Client.html") }} | 类型化独立入口；`create(Options)`、`chat(ChatCompletionRequest)`、`close()`。 |
| {{ javadoc("Options", "applications/cmaas/Options.html") }} | 客户端配置：端点、凭据、模型、证明回退、公钥缓存 TTL、PCCS、透明报告、附加请求头、会话池调优。 |
| {{ javadoc("ChatCompletion", "applications/cmaas/ChatCompletion.html") }} | 类型化结果：`getContent()`、`getRequestId()`、`getAttestation()` 以及 `stream()` 返回的 `Flowable`。 |
| {{ javadoc("AttestationResult", "applications/cmaas/AttestationResult.html") }} | 证明结果：`getVerifiedAt()`、`isFallbackUsed()`、`getFallbackReason()`、`getBundle()`、`teeDetailsJson()`。 |
| {{ javadoc("Model", "applications/cmaas/model/package-summary.html") }} | `ChatCompletionRequest`、`Message`、`ChatCompletionChunk`、`AttestationBundle`、`TransparencyLogConfig` 等类型。 |

## Options 与环境变量

| 配置项（`Options`） | 环境变量 | 默认值 | 含义 |
| --- | --- | --- | --- |
| `setEndpoint` | `CMAAS_ENDPOINT`（仅示例使用） | 由 `baseUrl` / `workspace` / `region` 解析 | 完整网关端点，按原样使用（需包含 `/api/v1/services`）；未设置时走标准 SDK 配置解析并自动追加 `/services`。 |
| `setApiKey` | `DASHSCOPE_API_KEY`（仅示例使用） | — | 必填。请通过 `Options.setApiKey(...)` 显式传入 API Key。 |
| `setModel` | `CMAAS_MODEL`（仅示例使用） | — | 会话使用的模型名。 |
| `setAllowAttestationFallback` | — | `false` | 为 `true` 时校验失败打印 `[SECURITY][WARN]` 并继续使用未校验服务端；为 `false`（默认）时中止协商。 |
| `setPubKeyCacheTtl` | — | `12h` | 公钥校验缓存 TTL。未设置或零值 → 12h；负值 → 关闭缓存；正值 → 指定 TTL。 |
| `setPccsUrl` | `PCCS_URL` | `https://sgx-dcap-server.cn-hangzhou.aliyuncs.com/sgx/certification/v4/` | 获取 TDX quote 配套数据的 PCCS 基址。不读取宿主机 QCNL 文件。 |
| `setTransparencyReportDir` | — | 系统应用数据目录（`Report.defaultReportDir()`） | 存放 `attestation-materials/` 与逐请求 JSONL 报告的目录。 |
| `setNoPromptInTransparencyReport` | — | `true` | 为 `true` 时只保存可复用的证明材料（不写逐请求 JSONL，prompt 不落盘）；为 `false` 时额外追加逐请求审计记录。 |
| `setDisableTransparencyReport` | — | `false` | 完全关闭本地持久化。 |
| `setTransparencyLogs(List<TransparencyLogConfig>)` | — | Rekor v1 Sigstore + OpenAnolis | 替换透明日志服务列表（`TransparencyLogConfig`）。 |
| `setGatewayExtraHeaders(Map<String, List<String>>)` / `addGatewayExtraHeader` | `CMAAS_GATEWAY_EXTRA_HEADERS`（`Name=Value,...`） | 无 | 每个网关请求附加的请求头；选项值合并并覆盖环境变量中的同名项。 |
| `setHttpClient` | — | SDK 默认客户端（共享连接池） | 为该 Client 的网关与 PCCS 流量指定 OkHttp 客户端（自定义代理、TLS socket 工厂或信任库）；SDK 在其上叠加自身超时与重试，不同 Client 互不影响。 |
| `setSessionsPerModel` | — | `8192` | 单模型会话池上限。 |
| `setSessionTtl` | — | `480s` | 会话滑动 TTL，过期后重新协商。 |
| `setShortSessionShards` | — | `64` | 无请求头短请求分布的分片数。 |
| `setAffinityLongRequestTokens` / `setAffinityHashWindowTokens` | — | `8192` | 基于内容哈希做会话亲和判断的 token 阈值。 |
| `setReuseSession` | — | `false` | 为与 Go SDK 对齐而保留；对 HTTP(S) 无影响。 |

| 其他环境变量 | 含义 |
| --- | --- |
| `PCCS_EXTRA_HEADERS` | PCCS 请求附加请求头，格式 `Name=Value,...`。 |
| `DASHSCOPE_PROXY_HOST` / `DASHSCOPE_PROXY_PORT` | CMaaS 出网使用的 HTTP 代理（端口默认 443；端口值无法解析时回退 443）。 |

快速上手、证明回退、公钥缓存 TTL 语义、透明报告布局与会话恢复规则见 [CMaaS 指南](../guides/cmaas.md)。
