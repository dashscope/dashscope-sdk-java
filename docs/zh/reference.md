# API 总览

API 参考在每次文档构建时**从源码 Javadoc 自动生成**（`maven-javadoc-plugin` + Lombok delombok，
因此 builder 与 getter 成员也包含在内）。覆盖 jar 中发布的全部公共包 —— 3.0 资源、类型、传输层、
错误族、配置、分词器、AgentStudio，以及冻结的 `legacy_2x` facade。

{{ javadoc("打开完整 Javadoc") }}

!!! note "本地预览"
    运行 `bash docs/serve.sh` 生成 Javadoc 包并在本地启动站点；预览服务器的 `/api/` 路径同样
    可以访问 API 参考。

## 按能力查 API

下面按和学习指南相同的能力分类索引 Java 生成的 Javadoc。需要可运行代码时，先到[示例中心](examples.md)。

| 分类 | 从哪里查 |
| --- | --- |
| [客户端与配置](reference/client.md) | 客户端、配置选项与配置解析 |
| [对话](reference/chat.md) | 对话补全与流式 |
| [语音](reference/audio.md) | 语音服务与会话 API |
| [协议与传输](reference/protocols.md) | 原生对话、HTTP/SSE 与 WebSocket |
| [客户端资源](reference/resources.md) | 检索、生成、文件等服务 |
| [AgentStudio](reference/agentstudio.md) | 托管智能体、Workflow 和事件 |
| [类型](reference/types.md) | 消息、结果及共享类型 |
| [错误](reference/errors.md)与[开发工具](reference/devkit.md) | 类型化异常、Mock 调试和工程工具 |
| [旧版 API](legacy.md) | 冻结的 2.x API 和迁移路径 |

## 入口类

从 {{ javadoc("DashScopeClient", "DashScopeClient.html") }} 或 {{ javadoc("DashScopeAsyncClient", "DashScopeAsyncClient.html") }} 进入。选项见[客户端与配置](reference/client.md)。

## 请求与响应

请求 builder、响应模型和共享流见[类型](reference/types.md)。

## 错误

非受检异常层级见[错误](reference/errors.md)。

## 资源与基础设施

服务入口见[客户端资源](reference/resources.md)，较底层的接口见生成的 {{ javadoc("传输包", "transport/package-summary.html") }} 和 {{ javadoc("本地分词器", "tokenization/package-summary.html") }}。
