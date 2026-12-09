# 沙箱（Sandbox）

| API | 用途 |
| --- | --- |
| {{ javadoc("BailianSandboxClient", "applications/agentstudio/sandbox/BailianSandboxClient.html") }} | 独立的 Sandbox 入口；builder 接受 `baseUrl`、`apiKey`、`requestTimeout`、`pollInterval`。 |
| {{ javadoc("沙箱", "applications/agentstudio/sandbox/package-summary.html") }} | 沙箱实例、创建/连接请求、Web UI 与异常类型。 |
| {{ javadoc("Agent", "applications/agentstudio/sandbox/agent/package-summary.html") }} | 托管 Agent 实例、会话、回合、操作、SSE 订阅与分页。 |
| {{ javadoc("模板", "applications/agentstudio/sandbox/template/package-summary.html") }} | 个人模板、官方镜像、构建状态与模板文件存储。 |

快速上手、构建等待、签名直传与原生 Web UI 见 [Sandbox 指南](../guides/sandbox.md)。