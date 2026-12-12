# CMaaS

| API | Role |
| --- | --- |
| {{ javadoc("CmaasInterceptor", "cmaas/CmaasInterceptor.html") }} | OkHttp interceptor for `dashScope`, `openAiChatCompletion`, `anthropicMessages` and `auto` wire formats. |
| {{ javadoc("CmaasProtocolProxy", "cmaas/CmaasProtocolProxy.html") }} | Raw protocol JSON proxy for OpenAI / Anthropic / DashScope with protocol error mapping. |
| {{ javadoc("CmaasEngine", "cmaas/CmaasEngine.html") }} | Caller-owned HTTP transport: seal request, send, decrypt response, renegotiate recoverable `422` session errors. |
| {{ javadoc("Client", "cmaas/Client.html") }} | Typed standalone entry point; `create(Options)`, `chat(ChatCompletionRequest)`, `close()`. |
| {{ javadoc("Options", "cmaas/Options.html") }} | Client configuration: endpoint, credentials, model, attestation fallback, public-key cache TTL, PCCS, transparency reports, extra headers, session pool tuning. |
| {{ javadoc("ChatCompletion", "cmaas/ChatCompletion.html") }} | Typed result with `getContent()`, `getRequestId()`, `getAttestation()` and the `stream()` `Flowable`. |
| {{ javadoc("AttestationResult", "cmaas/AttestationResult.html") }} | Attestation outcome: `getVerifiedAt()`, `isFallbackUsed()`, `getFallbackReason()`, `getBundle()`, `teeDetailsJson()`. |
| {{ javadoc("Model", "cmaas/model/package-summary.html") }} | `ChatCompletionRequest`, `Message`, `ChatCompletionChunk`, `AttestationBundle`, `TransparencyLogConfig` and related types. |

## Options and environment

| Option (`Options`) | Environment variable | Default | Meaning |
| --- | --- | --- | --- |
| `setEndpoint` | `CMAAS_ENDPOINT` (examples only) | resolved from `baseUrl` / `workspace` / `region` | Full gateway endpoint; when unset the standard SDK config resolution is used with `/services` appended. |
| `setApiKey` | `DASHSCOPE_API_KEY` (examples only) | — | Required. Pass the API key explicitly via `Options.setApiKey(...)`. |
| `setModel` | `CMAAS_MODEL` (examples only) | — | Model name for the session. |
| `setAllowAttestationFallback` | — | `false` | When `true`, verification failures log `[SECURITY][WARN]` and continue with an unverified server; when `false` (default), negotiation aborts. |
| `setPubKeyCacheTtl` | — | `12h` | Public-key verification cache TTL. Unset or zero → 12h; negative → disabled; positive → exact TTL. |
| `setPccsUrl` | `PCCS_URL` | `https://sgx-dcap-server.cn-hangzhou.aliyuncs.com/sgx/certification/v4/` | PCCS base URL for TDX quote collateral. Host-local QCNL files are never read. |
| `setTransparencyReportDir` | — | OS application-data dir (`Report.defaultReportDir()`) | Directory for `attestation-materials/` and per-request JSONL reports. |
| `setNoPromptInTransparencyReport` | — | `true` | When `true`, persist only reusable attestation material (no per-request JSONL, no prompt on disk); `false` also appends per-request audit records. |
| `setDisableTransparencyReport` | — | `false` | Disable local persistence entirely. |
| `setTransparencyLogs` | — | Rekor v1 Sigstore + OpenAnolis | Replaces the transparency log service list (`TransparencyLogConfig`). |
| `setGatewayExtraHeaders` / `addGatewayExtraHeader` | `CMAAS_GATEWAY_EXTRA_HEADERS` (`Name=Value,...`) | none | Extra headers on every gateway request; option values merge over env, replacing same-name values. |
| `setHttpClient` | — | SDK default client (shared pool) | OkHttp client for this client's gateway and PCCS traffic (custom proxy, TLS socket factory or trust store); the SDK layers its own timeouts and retries on top, and clients never affect each other. |
| `setSessionsPerModel` | — | `8192` | Max pooled sessions per model. |
| `setSessionTtl` | — | `480s` | Sliding session TTL before re-negotiation. |
| `setShortSessionShards` | — | `64` | Shards that short header-less requests spread across. |
| `setAffinityLongRequestTokens` / `setAffinityHashWindowTokens` | — | `8192` | Token thresholds for content-hash session affinity. |
| `setReuseSession` | — | `false` | Accepted for Go SDK parity; no effect on HTTP(S). |

| Other environment variable | Meaning |
| --- | --- |
| `PCCS_EXTRA_HEADERS` | Extra headers for PCCS requests, `Name=Value,...`. |
| `DASHSCOPE_PROXY_HOST` / `DASHSCOPE_PROXY_PORT` | HTTP proxy for CMaaS traffic (port defaults to 443; unparsable ports fall back to 443). |

See the [CMaaS guide](../guides/cmaas.md) for the quickstart, attestation fallback, public-key
cache TTL semantics, transparency report layout and session recovery rules.
