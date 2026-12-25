# DashScope Java SDK 3.0 示例

[English](README.md) | 中文

01 层是最小 API 示例；02–04 层展示调用之外的工作：轮询与失败处理、多步骤 Agent 流程、
端到端业务场景。除另有说明外，访问云端的示例从 `DASHSCOPE_API_KEY` 或
`-Ddashscope.api.key=` 读取密钥。

```
01_atomic_capabilities/    # 原子能力：一个文件演示一个接口
02_advanced_engineering/   # 工程化：重试熔断、缓存、本地 mock 调试、异步轮询
03_agent_recipes/          # Agent 配方：function calling、RAG、AgentStudio
04_real_world_scenarios/   # 场景 harness：客服、生产 RAG、会议纪要、工单分诊
legacy_2x/                 # 2.x 旧样例 66 个，整体封存（不编译），见 legacy_2x/README.md
```

活动四层示例使用 `com.alibaba.dashscope` 根包 3.0 API。`legacy_2x/` 保留历史旧 FQCN；
复用其中样例时，2.x imports 须调整为 `com.alibaba.dashscope.legacy_2x.*`，AgentStudio
imports 须调整为 `com.alibaba.dashscope.applications.agentstudio.*`，详见归档目录说明。
SDK 的 `legacy_2x` 全部公开顶层类型带类型级 `@Deprecated`，使用时 javac 会报告弃用；
包级仅保留 `@deprecated` Javadoc 标签以兼容 Java 8。AgentStudio 与 `shared` 不废弃。

## 准备

```bash
# 在仓库根目录执行；JAVA_HOME 指向 JDK 8 或更高版本。
mvn install -DskipTests -Dgpg.skip=true -Dmaven.javadoc.skip=true

export DASHSCOPE_API_KEY=sk-...
# 可选：DASHSCOPE_REGION / DASHSCOPE_WORKSPACE / DASHSCOPE_BASE_URL
```

在仓库根目录执行。用下表的类名后缀，程序参数通过 `-Dexec.args='...'` 传入：

```bash
run_example() {
  local class="$1"
  shift
  mvn -q -f examples/pom.xml compile exec:java "-Dexec.mainClass=com.alibaba.dashscope.examples.$class" "$@"
}
run_example atomic.chat.ChatCompletionsCreate
```

也可先 `mvn -o -f examples/pom.xml compile`，再用 `java -cp` 直接跑（classpath 含
`examples/target/classes` 与 SDK jar）。

约定：写文件类示例一律不覆盖已有文件；语音播放示例在无声卡环境自动降级（或加
`--no-play`）；真实调用可能计费，批任务类示例先打印 `task_id` 再等待，中断后可用
`--task-id` 恢复而不是重复付费提交。

## 干跑（本地与 CI）

```bash
mvn -f examples/pom.xml clean test
```

> `examples/` 是独立 Maven 工程（根 `pom.xml` 未声明 `<module>`）。`build-and-test.yml`
> 的 test job 在根 `mvn clean test` 后先执行 `mvn install -DskipTests -Dgpg.skip=true`，再执行上述命令，
> 确保示例 clean 编译与 MockWebServer 干跑依赖同一 checkout 的当前 SDK，而非已发布版本。
> 本地验证也应先执行「准备」中的 SDK 安装命令。SDK 与示例都默认以 JDK 8 的 source/target 8
> 编译，JDK 9+ 自动启用 `jdk9-plus` profile 的 release 8 API 校验。
>
> 格式门禁独立保留：`lint.sh` 与 `linter.yml` 的过滤器 `./*/src/.*java` 会命中
> `examples/src/test/java/` 下的 3 个文件（`ExamplesDryRunTest`、`DryRunDispatcher`、`MockWs`），
> 它们必须符合 google-java-format（100 列上限）；四层示例源码和 `legacy_2x/` 不在此门禁范围内，
> 后者不参与编译。

`ExamplesDryRunTest` 用 MockWebServer 扮演全部 HTTP/SSE/WebSocket 端点，把每个示例的
`main` 在子 JVM 里真实跑通（apiKey/baseUrl/wsBaseUrl 经 `-D` 指向 mock），断言退出码为 0。
Job 与语音流程使用本地 fixture（含 HTTPS 转写下载与测试专用 Java Sound 提供器），
`AsrJobsTranscribe` 与 `AsrMicrophoneRecognize` 无需真实网络或硬件。`SandboxWebUiOpen`
需要 Node 和真实 Sandbox，等待/清理行为单独测试。`TokenizationLocalCount` 离线运行，干跑用
合成词表经 `DASHSCOPE_QWEN_VOCAB` 注入，不触发 ModelScope 下载。
五个 CMaaS 示例不使用此干跑后端：该后端不实现密钥协商。根工程的 `CmaasExamplesTest`
验证强类型调用、ProtocolProxy、Interceptor 和本地网关（含 SSE）；`CmaasEngineTest`
验证 Engine 恢复重发。测试使用支持真实密钥协商的本地网关，五个示例均参与编译检查。
以下独立案例可以直接离线运行，不需要云端密钥：

```bash
run_example engineering.batches.AsyncBatchWait
run_example recipes.responses.ResponsesToolLoop
run_example scenarios.triage.BatchTicketTriageHarness
```

## 01 原子能力 · 文本 / 多模态 / 向量

| 能力 | 类（`atomic.` 后缀） | API 路径 | 程序参数 |
|---|---|---|---|
| 对话补全（同步+SSE） | `chat.ChatCompletionsCreate` | `client.chat().completions().create / createStreaming` | 无参数 |
| 对话补全（异步 Future/Flowable） | `chat.ChatCompletionsCreateAsync` | `asyncClient.chat().completions().create / createStreaming` | 无参数 |
| 对话补全（加密通道 J7） | `chat.ChatCompletionsCreateEncrypted` | `create(params, RequestOptions.enableEncryption(true))` | 无参数 |
| 结构化输出（`json_object` / `json_schema`） | `chat.ChatCompletionsResponseFormat` | `create(params)` 携带 `responseFormat` | 无参数 |
| 联网搜索（`prepend_search_result` 首包返回搜索来源） | `chat.ChatCompletionsSearchOptions` | `createStreaming(params)` 携带 `enableSearch` + `searchOptions` | 无参数 |
| 分词计数 | `chat.TokenizationCount` | `client.tokenization().count` | 无参数 |
| 本地分词（离线 BPE） | `chat.TokenizationLocalCount` | `TokenizerFactory.qwen()`（无需 apiKey） | 无参数 |
| 多模态对话（图文） | `multimodal.MultimodalChatCreate` | `client.multimodal().chat().create / createStreaming` | 无参数 |
| 文本向量 | `embeddings.EmbeddingsCreate` | `client.embeddings().create` | 无参数 |
| 重排序 | `rerank.RerankCreate` | `client.rerank().create` | 无参数 |
| 文生图（Job） | `images.ImagesGenerate` | `client.images().generate / jobs().create/wait/fetch/list` | 无参数 |
| 文生视频（Job） | `videos.VideosGenerate` | `client.videos().generate / jobs().*` | 无参数 |
| 文件管理 | `files.FilesManage` | `client.files().upload/list/get/delete` | 无参数 |
| 模型列表 | `models.ModelsList` | `client.models().list/get` | 无参数 |
| 微调任务 | `finetunes.FineTunesCreate` | `client.fineTunes().list/get` | 无参数 |
| 模型部署 | `deployments.DeploymentsManage` | `client.deployments().list/get` | 无参数 |
| 应用调用（App） | `apps.AppsCompletionsCreate` | `client.apps().completions().create / createStreaming` | 无参数（`DASHSCOPE_APP_ID`） |
| 决策模型 | `decision.DecisionCreate` | `client.decision().create` | 无参数 |

### 其他原子能力示例

下列类同样位于 `atomic.` 下。在线调用的配置见各示例源码。

| 能力 | 类名后缀 |
|---|---|
| 批量推理 | `batches.BatchWorkflow`、`batches.BatchChatExample` |
| Responses 与 Conversations | `responses.ResponsesStreaming`、`responses.ResponsesMultiTurn`、`responses.ResponsesFunctionCall`、`conversations.ConversationContext` |
| Anthropic Messages | `messages.MessagesStreaming` |
| 模型目录与跨地域发现 | `models.ModelsCatalog`、`models.ModelsRegionDiscovery` |
| 管理面（RAM AK/SK） | `management.ManagementReadOnly` |
| 模型压缩 | `finetunes.CompressJobLifecycle` |
| OpenAI 兼容接口 | `openai.OpenAiChatCompletion`、`openai.OpenAiEmbedding`、`openai.OpenAiImageGenerate` |
| 图像编辑与翻译 | `images.WanxImageEdit`、`images.QwenMtImageTranslate` |
| 视频生成与动作迁移 | `videos.HappyHorseTextToVideo`、`videos.WanAnimateMoveVideo` |
| HappyOyster（需要工作空间） | `happyoyster.HappyOysterAdventureWorld`、`happyoyster.HappyOysterDirectingScript`、`happyoyster.HappyOysterActingSession` |
| OSS 上传 | `oss.OssUpload` |

## 01 原子能力 · 语音（`atomic.audio.` 前缀从略）

| 能力 | 类 | API 路径 | 运行参数 |
|---|---|---|---|
| WebSocket 双工识别 | `AsrWebsocketRecognize` | `client.audio().asr().createSession` | `<input.wav> [output.txt]`（16 kHz 单声道 16-bit） |
| HTTP 短音频识别 | `AsrHttpRecognize` | `client.audio().asr().recognize` | `<input.wav> [output.txt]` |
| HTTP 流式识别（SSE） | `AsrHttpStreamRecognize` | `client.audio().asr().recognizeStream` | `<input.wav> [output.txt]` |
| HTTP 录音文件识别（Job） | `AsrJobsTranscribe` | `client.audio().asr().transcribe`（jobs create + wait） | `<https-audio-url> [output.txt]` |
| 麦克风实时识别 | `AsrMicrophoneRecognize` | `client.audio().asr().createSession` | `[--seconds 5] [--output mic.txt] [--recording take.wav]` |
| HTTP 一次性合成 | `TtsHttpSynthesize` | `client.audio().tts().synthesize` | `<text> <out.wav> [--no-play]` |
| HTTP 流式合成 | `TtsHttpStreamSynthesize` | `client.audio().tts().stream` | `<text> <out.wav> [--no-play]` |
| WebSocket 流式合成 | `TtsWebsocketConnect` | `client.audio().tts().createSession` | `<text> <output.wav> [--no-play]` |
| 声音复刻管理 | `VoiceCloneManage` | `client.audio().voices().create/get` | `<https-reference-audio-url> [voice.json]` |
| 听悟离线任务 | `TingWuJobsCreate` | `client.tingwu().jobs().create/wait` | `<https-url> <app-id> [result.json]` |
| 顺序 TTS 会话池化复用 | `AudioConnectionReuse` | `client.audio().tts().createSession`（5 个顺序会话） | `<text> <新目录>` |
| 顺序 ASR 会话池化复用 | `AsrConnectionReuse` | `client.audio().asr().createSession`（3 个顺序会话） | `<input.wav> <新目录>` |
| 顺序 TTS 会话池化复用 | `TtsConnectionReuse` | `client.audio().tts().createSession`（3 个顺序会话） | `<text> <新目录>` |
| Qwen Live 委托对话 | `QwenLiveDialog` | `client.audio().live().connect`（双工 VAD + Responses 委托） | `input.wav output.wav [--no-play]`；需配置 workspace 或显式 WebSocket 地址 |
| Omni 单轮语音对话 | `RealtimeOmniDialog` | `client.audio().realtime().connect`（commit + createResponse） | `input.wav output.wav [--no-play]` |
| Qwen-Audio 语音对话 | `RealtimeQwenAudioDialog` | 同上（flat 音频格式参数） | 同上 |
| 实时语音翻译 | `RealtimeTranslation` | 同上（server VAD + endSession） | `input.wav output.wav [--no-play]` |

## 02 工程化（`engineering.` 前缀从略）

| 能力 | 类 | 说明 |
|---|---|---|
| 退避重试 + 熔断跨地域容灾 | `resilience.CircuitBreakerRetry` | 自带双本地 HttpServer，无需密钥即可运行 |
| 客户端语义缓存 | `cache.ClientSideCache` | embedding 余弦相似度命中后跳过 chat 调用 |
| 本地 mock 调试 | `testing.LocalMockDebugging` | 自带 HttpServer，演示错误分支与 `raiseOnError(false)` |
| 并发轮询批任务 | `batches.AsyncBatchWait` | 默认本地 mock，一个工作线程观察两个任务直至终态；`--live <id-a> <id-b>` 只轮询已有任务，不创建或取消任务。 |
| CMaaS 强类型接入 | `cmaas.CmaasClientUsage` | 同步与流式调用，Client 内部处理会话恢复 |
| CMaaS 自有 HTTP 接入 | `cmaas.CmaasEngineUsage` | encrypt → HTTP/SSE 发送 → 422 recover 并重发 → decrypt |
| CMaaS OkHttp 拦截器 | `cmaas.CmaasInterceptorUsage` | 自动识别或显式指定 OpenAI / Anthropic / 原生 DashScope 协议 |
| CMaaS JSON 协议代理 | `cmaas.CmaasProtocolProxyUsage` | 直接调用 ProtocolProxy，演示三协议同步与流式接口 |
| CMaaS 本地网关服务 | `cmaas.CmaasGatewayServer` | 仅监听本机，三协议 HTTP/SSE 转发及 `/healthz` |

### CMaaS 配置

运行前设置 `DASHSCOPE_API_KEY` 和 `CMAAS_MODEL`（已开通的机密推理模型）。可选的
`CMAAS_ENDPOINT` 对应 `Options.setEndpoint()`，其优先级最高，沿用 `/api/v1/services`
地址格式。未指定时，CMaaS 复用 SDK 的 `baseUrl`、`workspace`、`region` 配置解析，包括
JVM 属性、`DASHSCOPE_BASE_URL` / `DASHSCOPE_WORKSPACE` / `DASHSCOPE_REGION` 环境变量和
配置文件；`baseUrl` 止于 `/api/v1`，CMaaS 自动补齐 `/services` 后按模型路由。
显式配置可使用 `Options.setBaseUrl()`、`setWorkspace()`、`setRegion()`。

五个 CMaaS samples 均位于 `02_advanced_engineering` 活动源目录，包名统一为
`com.alibaba.dashscope.examples.engineering.cmaas`。从仓库根目录运行：

```bash
# EXAMPLE 可替换为上表中的任一 CMaaS 类名。
EXAMPLE=CmaasClientUsage
mvn -q -f examples/pom.xml compile exec:java \
  -Dexec.mainClass=com.alibaba.dashscope.examples.engineering.cmaas.$EXAMPLE
```

`CmaasInterceptorUsage` 默认用 `auto` 演示三协议（调用三次）；追加
`-Dexec.args=openai`、`anthropic` 或 `dashscope`，改为指定协议的拦截器（调用一次）。
`CmaasProtocolProxyUsage` 直接调用代理 API，默认三协议各演示同步、流式接口（调用六次），
同样的参数可限制为一个协议（调用两次）。两个示例都只创建一个不绑定 model 的 `Client`，
模型写在每次请求体中，因此同一个客户端可以调用不同模型。真实调用可能计费。

`CmaasGatewayServer` 是本地服务，不是一次性调用程序。仅监听 `127.0.0.1`，默认端口
8080，可通过 `PORT` 修改，按回车停止。需要配置 API key；请求体必须携带已开通的 CMaaS
`model`，无需配置 `CMAAS_MODEL`。支持 POST `/v1/chat/completions`、`/v1/messages`、
`/api/v1/services/aigc/text-generation/generation`，GET `/healthz` 检查就绪状态。
请求体限制为 1 MiB，未知路径拒绝转发；调用方凭据与逐跳头不传给上游，SSE 内容及时刷新。
此示例无调用方鉴权，仅用于本机调试，不可作为公网网关。

`mvn -f examples/pom.xml compile` 检查全部五个示例；根 `mvn test` 也将其编译为测试源，
使用本地 mock 网关验证调用路径及 Engine 的 HTTP/SSE 恢复重发，不调用真实服务。

## 03 Agent 配方（`recipes.` 前缀从略）

| 能力 | 类 | API 路径 |
|---|---|---|
| Function calling 多轮循环 | `chat.ToolCallLoop` | `client.chat().completions().create(tools)` |
| 有轮次上限的 Responses 工具循环 | `responses.ResponsesToolLoop` | 默认脚本回放；`--live` 使用 `client.responses().create()`。验证工具入参并按 `call_id` 配对结果。 |
| RAG 专家系统 | `rag.RagExpertSystem` | embeddings + rerank + chat 串联 |
| AgentStudio 快速开始 | `agentstudio.AgentStudioQuickStart` | `client.agentStudio()`：environments/agents/sessions/events.stream(SSE)/archive |
| AgentStudio 定时部署 | `agentstudio.AgentStudioDeploymentsManage` | `deployments().create/run/listRuns`（`DASHSCOPE_AGENT_ID`） |
| AgentStudio 记忆库 | `agentstudio.AgentStudioMemoryStores` | `memoryStores()`：store/memory 全流程、版本、redact |
| AgentStudio Dynamic Workflow | `agentstudio.AgentStudioDynamicWorkflows` | 定义管理、发布版本、显式空值、Agent 绑定和归档清理 |
| Sandbox 生命周期 | `agentstudio.SandboxCreate` | 枚举创建模板/构建/实例，退出释放并清理模板 |
| Sandbox Agent 对话 | `agentstudio.SandboxAgentChat` | 托管Harness对话、释放实例并保留模板，可传`OPENCLAW` |
| Sandbox 实例管理 | `agentstudio.SandboxManage` | `sandboxes().list/get/pause/resume/release` + 模板分页列表，退出清理 |
| Sandbox 模板文件 | `agentstudio.SandboxTemplateFiles` | multipart 上传 + 签名直传 `prepareUpload/uploadContent/complete`、下载校验、删除 |
| Sandbox Agent 浏览 | `agentstudio.SandboxAgentBrowse` | `templateConfigInfo`、实例/会话游标分页、回合历史；释放实例并保留模板 |
| 原生Sandbox Web UI | `agentstudio.SandboxWebUiOpen` | 打开本机页面，按回车关闭，可传`OPENCLAW` |

Sandbox示例填写`DASHSCOPE_BASE_URL`和`DASHSCOPE_API_KEY`。模型配置独立，非必填项为
`DASHSCOPE_MODEL_BASE_URL`、`DASHSCOPE_MODEL_API_KEY`、`DASHSCOPE_MODEL`；对话需有可用模型。
Web UI可选`DASHSCOPE_SANDBOX_ID`复用实例，或`DASHSCOPE_SANDBOX_TEMPLATE_ID`从已有模板新建实例；关闭保留复用资源。
原生UI需要Node和真实Sandbox，CI验证等待/清理分支；其余五个示例通过MockWebServer实际干跑。

其余AgentStudio示例使用两代共用业务包，位于 `com.alibaba.dashscope.applications.agentstudio`；
`applications` 仅作包分组，入口仍为 `client.agentStudio()`。3.0 的 `baseUrl` 不作用于它，
地域/工作空间随 client 配置，也可用 `DASHSCOPE_AGENTSTUDIO_URL` 直连自定义地址。

## 04 场景 harness（`scenarios.` 前缀从略）

| 场景 | 类 | 说明 |
|---|---|---|
| 客服语音链路 | `customerservice.CustomerServiceAssistant` | 多轮 function calling 对话 |
| 生产级 RAG | `rag.ProductionRagHarness` | 默认离线（自带双地域 HttpServer）；`RAG_HARNESS_LIVE=1` 走真实服务 |
| 实时音频会议 | `meeting.RealtimeMeetingHarness` | 默认离线脚本化回放（含断连重连/业务失败降级）；`MEETING_HARNESS_LIVE=1` 走听悟实时 |
| 工单分诊 | `triage.TicketTriageHarness` | 默认离线 in-process 决策后端；`TRIAGE_HARNESS_LIVE=1` 走决策模型 |
| 批量工单分诊 | `triage.BatchTicketTriageHarness` | 按 `custom_id` 合并输出与错误 JSONL，缺失、失败或非法分类转人工复核。 |

批量工单分诊默认回放样例产物。在测试工作空间可用 `-Dexec.args=--submit` 上传并提交合成工单；
本地等待超时后用 `-Dexec.args='--resume <batch-id>'` 继续处理同一批次和输入清单。为支持续跑，
示例不自动删除云端文件与任务；在线提交可能产生费用。

## 生产化路径

从 01 的单能力示例开始；02 看超时和失败处理，03 看 Agent 编排，04 看端到端流程。
错误码心智见内部文档 `../md/dashscope-3.0-migration.md`（未随本仓库分发），2.x 旧样例见 `legacy_2x/README.md`。
