# 从模型流量到 Agent 流量：转化漏斗的行业机制调研

- 日期：2026-12-07
- 命题：百炼希望做「向右转化」——把无状态的模型调用流量，转化为有状态的 Agent 流量。内在逻辑是 MA 当前纯硬推、吃不到模型流量红利；本调研以行业对标为主，拆解各家把「裸模型调用」逐级转成「托管状态 / 托管执行 / 订阅」的具体机制，再回到百炼给方向性判断。
- 方法：5 路并行调研（OpenAI / Anthropic / Google / AWS+Azure / Mistral+国内），以 2026-12 可访问的官方文档、定价页、release notes 为主，二手来源单独标注；百炼锚点用本地 dashscope-sdk-java 代码核实。
- 证据分级：〔事实〕= 官方来源核实；〔二手〕= 媒体/社区转述，注明可信度；〔判断〕= 本文的机制分析，非事实引述。价格均为官方牌价快照，采购级引用前需复核当日价。

---

## 1. 先把「转化」定义清楚：漏斗的五层与每层的钩子

行业里没有一家是「模型 API → Agent 平台」一步跳转的。把 11 家的动作摊开后，可以归纳出一个共同的阶梯——每一级只让开发者多交出一件东西，每交出一件东西就多一层迁移成本：

| 层 | 开发者交出什么 | 厂商拿到什么 | 典型原语 | 钱在哪 |
|---|---|---|---|---|
| L0 裸模型调用 |  nothing（无状态） | 一次性 token 收入，随时可换厂商 | chat completions / messages / generateContent | token |
| L1 服务端资产 | 重复调用的「前缀/文件」 | 经济性锁定：离开=重付全价 | prompt cache、Files API、Batch | 缓存写入溢价、存储、token |
| L2 服务端会话状态 | 对话历史的所有权 | 数据锁定：会话史在厂商机房 | Responses store/previous_response_id、Conversations、Interactions、方舟 Responses | 状态本身多数免费；链式历史每轮全额 input token |
| L3 服务端工具与执行 | 「干活」的过程 | 执行锁定：索引/容器/沙箱在厂商侧 | web_search、code_interpreter、file_search、MCP connector、background mode | 工具计次费、容器/session 时长费 |
| L4 托管 Agent 运行时 | agent loop 本身 + 业务连续性 | 平台锁定：harness、记忆、cron、身份、治理资产搬不走 | OpenAI Agents API、Claude Managed Agents、AgentCore、Foundry Hosted Agents、Agent Studio | session-hour / vCPU-hour + 被放大的 token |
| L5 订阅/席位分发 | 终端用户关系 | 生态锁定：分发渠道归厂商 | ChatGPT Plugins、Gemini Enterprise、M365 Copilot、Vibe Enterprise | 席位费 / credit / 交易抽成 |

三个贯穿性的行业事实，决定了这个漏斗为什么成立：

1. **状态本身几乎都不收费，钱在被状态放大的消耗上。** OpenAI 官方明示链式历史每轮仍按全额 input token 计费；Anthropic Managed Agents 官方算例里 runtime 费只占会话成本约 14%；AWS 财报口径 token 仍是大头。〔判断〕托管平台是「token 放大器」不是利润中心：长任务、多 agent、cron、后台复盘把一次性问答变成随会话时长线性增长的经常性消耗。这就是「吃模型红利」的确切含义——不是从 Agent 平台本身赚钱，而是让每个 Agent 会话点燃更多 token。
2. **agent 化本身就是 token 倍增器。** AWS 侧第三方口径：agent 编排使单次用户交互的 token 消耗达直接调用的 2–5 倍；Anthropic S-1 口径：用 Claude Code 的前 5% 用户花费约为不用者的 20 倍。〔事实/二手〕转化一个裸调用用户为 agent 用户，收入弹性是数倍到数十倍，不需要新增客户。
3. **不做 L1–L4，状态层就被第三方截走。** Dify 插件安装量前两名是 DeepSeek（约 234 万）和通义（约 197 万）——这两家 2025 年服务端状态层最薄，140 万台机器上的会话/知识库/工作流状态沉淀在 Dify，模型厂商只收裸 token 钱；LangSmith Deployment 对 checkpoint/线程/恢复/cron 按 LSU 计费（50 万 runs/月账单可达 $10,195，token 费另付）；n8n 靠执行层拿到 SAP 战投（2026-05，估值 $52 亿）。〔事实，来源见 §7〕

---

## 2. OpenAI：接口内长出状态，平台层免费，harness 收编

### 2.1 时间线与现状（截至 2026-12）

| 事件 | 日期 | 状态 |
|---|---|---|
| Responses API 发布 | 2025-03-11 | 官方口径 "Responses is recommended for all new projects"；Chat Completions 仍受支持、无弃用时间表 |
| Agents SDK（开源，客户侧） | 2025-03-11 | 持续维护，Python/TS，兼容第三方 CC 端点 |
| AgentKit（Agent Builder 画布 + ChatKit + Connector Registry + Evals） | 2025-10-06 | **Agent Builder/Evals//v1/prompts 已于 2026-11-30 关停**（2026-06-03 宣布弃用）；ChatKit 保留 |
| Assistants API 硬关停 | 2026-08-26 | 官方替代 = Responses + Conversations；Threads→Conversations、Runs→Responses，不提供自动迁移 |
| **Agents API（托管 harness）** | 2026-09-10 公测 | 托管执行主线，Codex harness + OpenAI 沙箱基建做成 API |
| Apps SDK → Plugin Directory | 2025-10-06 → 2026-07-09 并入 chatgpt.com/plugins | L5 分发漏斗，含 ACP 结算 |

〔事实，来源：openai.com/index/new-tools-for-building-agents/、introducing-agentkit/、introducing-the-agents-api/；developers.openai.com migrate-to-responses、conversation-state、deprecations、pricing，2026-12-07 抓取〕

### 2.2 状态钩子的具体实现

- `store` **默认 true**，响应保留至少 30 天；**新账号的 Chat Completions 也默认存储**——状态默认化蔓延回了旧接口。〔事实〕
- 三档渐进：手动回传 items（无状态）→ `previous_response_id` 链（30 天）→ **Conversations API 持久对象（无 TTL，删除才消失）**。官方文档就是按这个梯度写的。〔事实〕
- **链上历史每轮全额 input token 计费**——托管状态不省钱，省的是客户端管理成本；钱按状态长度线性增长。〔事实〕
- 服务端压缩已产品化：`context_management` / `compact_threshold` + 独立 `/v1/responses/compact` 端点。〔事实〕
- background mode：`completion_window` 2h 档 token -30%、8h 档 -40%（限指定 GPT-6.x 模型）；`continuation_id` 跨请求复用可获更高队列优先级——**把多步 agent workflow 做进了计费/调度层**。ZDR 组织 background 也须临时存储。〔事实〕
- 挤压旧接口的硬钩子：**GPT-5.4 起 Chat Completions 不支持 reasoning_effort≠none 时的工具调用**——「推理+工具」这个 agent 核心组合被限定在 Responses 侧。〔事实〕

### 2.3 Agents API：从「托管状态」升级到「托管 loop」

- 四原语 Agent / Environment / **Session（服务端持久，可断点恢复）** / Events。harness 能力：自动上下文压缩（跨多个上下文窗口）、tool search、programmatic tool calling、子 agent 并行（`multi_agent.max_concurrent_subagents`）、运行中 steering。〔事实〕
- 执行环境三选一：`openai_hosted`（与 Codex/ChatGPT 同款沙箱）/ `self_hosted`（自有 VPC，9 家沙箱伙伴 E2B/Modal/Cloudflare 等）/ 无沙箱。**harness 永远在 OpenAI 侧，沙箱可搬走**。公测仅美国驻留、不支持 ZDR。〔事实〕
- **API 本体零附加费**，只付 token+工具+容器。〔事实〕

### 2.4 计费钩子（2026-12-07 官方 pricing 页）

| 项目 | 现价 |
|---|---|
| web_search | $10/1k 次 + 检索内容 token |
| file_search | $2.50/1k 次调用 + 存储 $0.10/GB/天（首 1GB 免费） |
| code_interpreter / Hosted Shell | 按容器规格每 20 分钟：1GB $0.03 / 4GB $0.12 / 16GB $0.48 / 64GB $1.92；最低 5 分钟 |
| 状态存储（responses/Conversations） | 不单独收费 |
| AgentKit/ChatKit/Agents SDK/Agents API 本体 | 免费 |

### 2.5 机制拆解与教训

〔判断〕OpenAI 的漏斗：开放入口（CC 兼容 + 开源 SDK 甚至支持第三方模型）→ store 默认化 + Conversations 永久状态 → 托管工具/背景执行 → Agents API 托管 loop。平台层全部免费是润滑剂，收入集中在被状态放大的 token、工具计次、容器时长。

**两条重要教训**：① 可视化画布（Agent Builder）13.5 个月即证伪关停，官方把人群分流到「代码型→Agents SDK/Agents API」「业务型→ChatGPT Workspace Agents（订阅）」两端——中间的低代码编排层没有独立生存空间；② 一年内 Assistants（8-26）和 Prompt 对象（11-30）相继关停，存量用户被搬两次家——**状态原语的接口稳定性本身是转化信任的一部分**，官方弃用节奏是推力也是伤害。

---

## 3. Anthropic：状态留给客户，语义和账单锁死

### 3.1 与 OpenAI 最尖锐的分歧点

Messages API **至今无状态**。服务端 compaction 的摘要作为 `compaction` block 返回，**客户端原样回传、无状态往返**（官方原文 "round-tripped statelessly"）；memory tool 的存储在客户磁盘（`/memories` 虚拟目录，后端自建）；context editing 在服务端进模型前实时变换，但**客户端保留完整未修改历史**。〔事实，platform.claude.com compaction/context-editing 文档，2026-12-07〕

〔判断〕Anthropic 卖的是「上下文治理算法 + 模型对这套语义的协同训练」，不卖状态托管——既保住 ZDR 合规卖点，又让开发者换厂商时须重写整个上下文管线。锁定是语义性的，不是数据性的。

### 3.2 服务端资产与工具（无状态 API 上的有状态引力）

| 原语 | 机制 | 计费（2026-12-07 官方定价页） |
|---|---|---|
| prompt caching | 5m 写入 1.25×、1h 写入 2×、命中 0.1×（新旗舰 0.05×/0.025×）；2026-02 起自动缓存 | 缓存写入溢价 = 「离开就重付全价」的经济引力 |
| Files API | 2026-08-19 GA，100GB/组织，持久到删除 | 存储免费，内容进上下文按 token |
| web_search | 服务端执行 | $10/1k 次 + 结果 token |
| web_fetch | 服务端抓取 | 调用免费，内容按 token |
| code_execution | Anthropic 托管容器；2026-01 加 REPL 状态保持 | 免费额度 50 小时/天/组织（claude.com/pricing 2026-11-09 官方页镜像口径；子调研早期口径为 1,550 小时/月，两者数值接近、计量窗口不同，以官方页为准），超出 $0.05/容器小时；与新版 search/fetch 同用时容器免费（捆绑定价） |
| MCP connector | Anthropic 服务端直连远程 MCP；2026-06 加 MCP tunnels 接私网 | 连接器免费，token 照收；不支持 ZDR |
| memory / bash / text_editor | **客户端执行**，只定义 schema | 无独立 SKU |

〔事实，release notes + pricing 页〕注意结构：**搜索/容器是收费的服务端资产，memory/bash 故意留在客户端**。

### 3.3 两条分叉的终点

- **客户侧：Claude Agent SDK / Claude Code**。harness 开源到客户机器，订阅（Pro $20 / Max $100/$200）或 API 计费。Claude Code run-rate 2026-02 已超 $2.5B；S-1 口径用量计费占约 80%、用 Claude Code 的前 5% 用户花费约 20 倍。2026-05-13 曾试图把程序化调用移出订阅池，开发者强烈反弹后 6-15 暂停——**订阅补贴是获客命脉，动不得**。〔事实/二手，S-1 转述〕
- **托管侧：Claude Managed Agents（2026-04-08 public beta）**。「Anthropic 不做托管平台」的旧认知已过时。Agent/Environment/Session/Events 四原语，服务端持久会话+沙箱状态+产物；**$0.08/session-hour**（仅 running 计费，替代容器费）；**不适用 ZDR/HIPAA**——用合规属性明码标价区分两条路线。后续加码：memory store（跨会话记忆，/mnt/memory）、multi-agent + Outcomes rubric 迭代、Dreams 后台记忆整理、cron 部署（上限 1000/组织）、session budgets、permission policies、2026-11-12 整体自托管 private beta（harness+沙箱+会话史进客户机房，模型可指向 Bedrock/Google/自建网关）。〔事实〕

### 3.4 开放格式 + 专有执行

MCP、AGENTS.md、Agent Skills 全部捐给 Linux Foundation/AAIF（Skills 2026-10-22 捐出时口径：70+ 平台集成、约 100 万个 skill、2.8 亿次安装）。但同一份 SKILL.md 在 Anthropic 侧有托管容器 + Skills API 版本管理 + Files 产物下载 + Skills over MCP（2026-11-24）分发的完整闭环，别家只是「能解析的文件夹」。〔事实 + 判断〕格式做公共品扩大安装基数，执行和分发收租。

〔判断〕一句话对比：**OpenAI 锁接口和状态（搬不走），Anthropic 锁语义和账单（搬走了也不划算、跑起来也不一样）**。

---

## 4. Google：一个端点统一「模型」与「agent」，四层漏斗最完整

### 4.1 关键更新：Gemini API 已有服务端状态

**Interactions API**（2025-12-12 preview，2026 年中 GA）：单端点 `/v1beta/interactions`，`store=true` 默认、`previous_interaction_id` 续聊、付费层保留 55 天、`background=true` 异步长任务；官方推荐所有新项目使用，`generateContent` 标为 legacy。**同一端点上 `agent='deep-research-preview-04-2026'` 替换 `model=` 即升级为托管 agent**——把裸模型调用和托管 agent 调用放进同一个资源模型，是接口级的转化楔子。〔事实，google-genai SDK README 直读 + 官方文档快照；ai.google.dev 本次被网络策略拦截，细节经镜像交叉〕

### 4.2 状态原语计费（2026-06-09 官方 pricing 镜像口径）

- explicit cache：读取按折扣 token 价，**存储按 token·小时收租**（$1–4.5/1M token·h）——Google 独有地把上下文占用直接货币化。
- Grounding with Google Search：Gemini 3/4 系每月 5,000 次免费后 **$14/1k query**；grounding token 不计输入费。
- code execution：无附加费，只收 token。Files API：48h 即焚、存储免费。File Search（托管 RAG，2025-11）：索引 embedding $0.15/1M，存储与查询 embedding 免费。
- Deep Research 托管 agent：约 $1–3/任务（标准版）/ $3–7（Max），沙盒预览期免费。

### 4.3 托管执行与席位

- **Agent Engine → Agent Runtime**（2026-04-22 Next '26，Vertex AI 整体升级为 Gemini Enterprise Agent Platform）：Sessions（默认 TTL 365 天）、Memory Bank（LLM 异步抽取长期记忆）、Example Store、Agent Sandbox；支持 ADK/LangGraph/LlamaIndex 等七类框架部署。**$0.085/vCPU·h + $0.009/GiB·h**（轮间空闲不计费），Sessions/Memory Bank $0.30/GiB·月（2026-09-01 起计费）。2026 新增 Agent Identity（SPIFFE）、Registry、Gateway（统一策略+Model Armor）、多日长运行 agent。〔事实，cloud.google.com 直读 + 多源交叉〕
- **ADK 导流**：开源免费，官方口径月处理 >6 万亿 token；本地 session 在内存、`AdkApp` 包装一行部署上 Agent Runtime，Sessions/Memory Bank 自动接管——「本地能跑→上云托管」被做成一个函数调用的距离。〔事实〕
- **Gemini Enterprise 席位**（原 Agentspace，2025-10-09 并入）：Business $21/席/月、Standard/Plus $30 起（实际成交 Plus 约 $50–60）。版本梯度即导流梯度：Business 只能用共享 no-code agent；**full-code agent import（Agent Platform 上 ADK 写的 agent）和 Marketplace 锁在 Standard/Plus**——开发者产出成为企业买高档席位的理由。〔事实/二手〕

〔判断〕Google 是四层漏斗每一层都有官方工具把升级摩擦压到一个开关（同一 SDK、AdkApp、agents-cli、editions 功能梯度）的样本；且 2026-10 coworker agent 公开宣称「模型可换（含 Claude），context/skills/data 不动」——**Google 自己把护城河从模型挪到了状态与治理层**。

---

## 5. AWS 与 Microsoft：编排免费，靠六张周边账单收钱

### 5.1 AWS：Strands（免费获客）→ AgentCore（按量收租）→ 治理与交易抽成

- 中间层：Converse API 统一格式（2024-05）；prompt caching 读 -90%（2025-04 GA）；Knowledge Bases 免编排费、赚向量库钱（OpenSearch Serverless 最低约 $701/月）；Agents Classic 免编排费、赚 2–5 倍 token。**2025-12 起 Bedrock 直接兼容 OpenAI Responses API（有状态会话、改 base_url 即用）**——云厂商在裸 API 层就收编 OpenAI 的状态原语。〔事实〕
- **AgentCore**（2025-07 preview → 2025-10-13 GA）：Runtime/Memory/Gateway/Identity/Browser/Code Interpreter/Observability，2025-12 加 Policy+Evaluations，2026 加 Registry、managed harness（2026-04-22，只给模型+prompt+工具即可跑托管 loop）、Payments（2026-08 GA，x402 稳定币结算走 AWS 账单）、Runtime Instances（2026-08-06，会话最长 14 天）。
- 计费（官方 pricing 页）：Runtime microVM $0.0895/vCPU·h + $0.00945/GB·h（I/O 等待 CPU 计零）；Memory 短期事件 $0.25/千、长期记录 $0.75/千·月、检索 $0.50/千次；Gateway $0.005/千次调用；**Identity 经 Runtime/Gateway 使用免费**——锁进运行时后再送身份。〔事实〕
- Strands SDK 开源免费，累计下载 2500 万（2026-06），starter toolkit 一行部署进收费运行时。采用数据（财报口径）：AgentCore 数万客户，**2026Q3 单季部署 agent 数 = 前三季度总和的 2 倍**；Bedrock token 量同比增近 17 倍。〔事实/二手转述财报〕
- 〔二手待核验〕Agents Classic 2026-07-30 起停止新客户、新模型只进 AgentCore——行政推力。
- 收敛点：re:Invent 2026 推出 **Claude Managed Agents for Bedrock**（服务免费只付模型），加上 2026-04 的 OpenAI 模型驱动 Managed Agents——**模型厂商出大脑（harness），云厂商出运行时和账单**。〔事实/二手〕

### 5.2 Microsoft：三张账单并行 + 用关停制造迁移

- **Foundry Agent Service**（2025-05 GA，4 个月 1 万+组织）：原生 prompt/workflow agent **免平台费**，只付 token+工具；2025-11 起默认切到 Responses API；Classic Agents 2027-03-31 退役（官方给自动迁移工具）。BYO storage 把 threads 写进你自己的 Cosmos DB——**「自带存储」表面让利，实际把状态成本转成 Azure 基础服务订阅**。〔事实〕
- **Hosted Agents**（2026-04-22 重构 preview）：每 session hypervisor 级 VM 隔离、每 agent 自动创建 Entra Agent ID、scale-to-zero（状态保留 30 天）、$0.0994/vCPU·h + $0.0118/GiB·h（公告价，现公开页可查性存疑）；支持 Agent Framework/LangGraph/OpenAI Agents SDK/**Claude Agent SDK** 自带容器；prompt agent 可选 **Microsoft Copilot harness**。〔事实/二手〕
- **Microsoft Agent Framework**（SK+AutoGen 合并，2025-10 preview → 2026-04 GA）：发布文案第一句就是「本地实验，然后部署到 Foundry」；`FoundryChatClient`/hosting 桥接让本地代码几乎不改即变 hosted agent——与 Strands→AgentCore 完全同构。〔事实〕
- **强制迁移的案例**：2025-08-11 下线独立 Bing Search API，grounding 只能进 Foundry（约 $35/1k 次）；官方还提供 **Agent Skill + 扫描器 + 批量 PR 工作流，让 coding agent 自动把存量 Chat Completions 代码迁到 Responses**——用 agent 给自家 API 升级导流。〔事实〕
- 席位终点：Copilot Studio $0.01/credit（$200/25,000 credits 容量包，230k+ 组织）；M365 Copilot $30/席/月，声明式 agent 含在席位内。同一 agent 生态按买家（开发者 token / 业务部门 credit / 全员席位）三轨收费。〔事实〕

〔判断〕云厂商与纯模型厂商的结构性差异：云有现成计费关系、身份体系（IAM/Entra）、数据引力（S3/Cosmos）和周边账单可以把状态成本外溢，所以敢把编排层免费。OpenAI 没有云底盘，画布层 14 个月证伪；反过来把 harness 卖给云。**「谁拥有 session，谁拥有客户」正在成为云厂商的生意——这对同为云厂商的阿里云是结构性利好。**

---

## 6. Mistral 与国内：三条路线分化，纯裸 API 路线已消失

### 6.1 Mistral：API 内长出状态层的完整样本

Agents API（2025-05-27）：服务端持久 conversation（支持分支/续接）、内置 connectors（代码沙箱/web search/图像生成/托管 RAG）、MCP、多 agent handoffs；与 Chat Completions **并存而非替代**。发布价：web search $30/千次、代码执行 $30/千次（2026 现价未核到官方页）。2025-10-24 La Plateforme 升级 **Mistral AI Studio**：Agent Runtime（基于 Temporal 的持久化长任务）、Observability、AI Registry，支持混合云/自托管；2026-04 Workflows（可暂停恢复的多步流程+人工审批）。企业侧 Le Chat → **Vibe**（2026-05-28）：Team $24.99/席/月，订阅含 API allowance、超额走 credits——席位+用量双轨绑定，EU 数据主权做差异化。〔事实/二手交叉；mistral.ai 本环境被拦截〕

### 6.2 字节火山：从「导流到扣子」转向「收回方舟主端」——最值得百炼细读的对标

- **方舟 Responses API（2025-07-30 发布）**：`POST /api/v3/responses`，store 默认 true、`previous_response_id` 继承上下文；**内置工具仅 Responses 可用**：web_search、image_process、knowledge_search（私域知识库）、云部署 MCP——Chat API 明确不支持。〔事实，官方文档 2026-11-30〕
- 缓存：隐式缓存自动开启不可关（doubao-seed-2.0+），命中按缓存价、存储免费；显式 Session 缓存 0.017 元/M/小时。〔事实，官方文档〕
- **Agent Plan（2026-05-11）**：「Model+Harness 双驱动」订阅，统一计量单位 **AFP（Agent 燃料值）**，整合豆包全模态+GLM/Kimi 第三方模型+联网搜索等 harness 工具，四档订阅——国内最直接的「把裸 token 流量打包成 agent 订阅」。另有 ArkClaw（2026-03，云上托管 OpenClaw，绑 Coding Plan 销售）。〔事实，百科转述官方发布〕
- **扣子企业版下线**（2026-10-29 公告，2026-11-30 停新购、存量最晚 2027-12-31 下线）；2026-08 TRAE+扣子团队并入豆包体系；个人产品更名 TRAE 轻量版。背景：IDC 口径 2025 中国智能体开发平台**公有云全年仅约 2.5 亿元**，扣子份额 19.3% 第一（折算收入上限约 4800 万）；私有化市场 17.5 亿（7 倍于公有云）。〔事实/二手〕
- 〔判断〕字节的路线收敛：**独立可视化中间平台被判定为非主干裁撤，状态层收进方舟 Responses API（开发者）+ 豆包/TRAE（终端）+ HiAgent（政企私有化）**。这与 OpenAI 关停 Agent Builder 是同构信号。

### 6.3 智谱 / DeepSeek / Kimi / MiniMax / 阶跃

- **智谱**：状态层押在端/云设备（AutoGLM 2.0 每用户云端专属手机/电脑、24h 托管执行并封装 API）+ GLM Coding Plan（¥49/149/469 月，**内置 4 个官方 MCP Server 按档位给次数额度**，Anthropic 兼容端点，禁止程序化调用）。未发现 bigmodel 开放平台有对标 Responses 的托管状态 API（检索受限，「未发现」≠不存在）。〔事实/待核实〕
- **DeepSeek**：「纯裸 API 对照组」已失效。2026-08-13 开源 **DeepSeek Harness**（MIT，本地/桌面），官方披露 MAU 548 万、**日均 token 消耗约 92 万亿**（2026-11-05）；2026-11-13 「全家桶应用 API」：Messages/Responses/CC 三接口下服务端自动工具调用与上下文拼接（搜索/文件/读链接），工具费另收。**开源 harness 拉动官方 API token 消耗**的路线被它跑到极致，但仍不做多租户托管平台/订阅。〔事实/二手〕
- **Kimi**：OK Computer（2026-09，云端虚拟电脑，底层用**阿里云 ACS Agent Sandbox**）、Kimi Work（$19/月起，单任务 4000+ 工具调用/13 小时长任务）——C 端订阅+云沙箱，不对开发者开放平台化 API（未发现）。**MiniMax**：Mavis 桌面工作台 + Token Plan（¥49/119/469，订阅额度桌面/API/CLI 通用）。**阶跃**：Step Code 开源（MIT，只接自家模型）——与 DeepSeek Harness 同款打法。〔事实/二手〕

### 6.4 中间层截流者（模型厂商不做状态层时的账单归属）

| 平台 | 定价 | 规模证据 |
|---|---|---|
| LangSmith Deployment（原 LangGraph Platform，2025-10 更名） | Plus $39/席/月 + LSU 计量（0.0675 LSU/vCPU·h）；50 万 runs/月约 $10,195（token 另付） | checkpoint/线程/恢复/审批/cron 全部计费在中间层 |
| Dify | Professional $59/月、Team $159/月、企业版约 $15 万/年（二手估算） | 16.2 万 star、140 万台部署；**插件安装量 DeepSeek ~234 万、通义 ~197 万居前二** |
| n8n | Cloud $20/月起按整条 workflow execution 计费 | 170 万月活构建者；2026-05 SAP 战投、估值 $52 亿、嵌入 Joule Studio |

〔判断〕对通义/百炼最刺眼的一条事实：**通义是 Dify 第二大插件生态，海量部署的会话与工作流状态归 Dify，我们只收裸 token 钱**。这就是「吃不到红利」的具体形态。

---

## 7. 分类对比总表（2026-12 现状）

| 厂商 | L1 资产 | L2 会话状态 | L3 工具/执行 | L4 托管运行时 | L5 订阅/分发 | 开源导流层 | 平台层收费策略 |
|---|---|---|---|---|---|---|---|
| OpenAI | cache/Files | **Responses store 默认 + Conversations 永久** | search $10/1k、CI 容器、background 折扣 | **Agents API**（harness 托管，沙箱可自托管） | ChatGPT Plugins/ACP、Workspace Agents | Agents SDK（客户侧） | 平台全免费，赚放大的 token+工具+容器 |
| Anthropic | cache 写入溢价/Files 免费 | **无**（compaction 无状态往返） | search $10/1k、容器 $0.05/h、MCP connector | **Managed Agents** $0.08/session-h（放弃 ZDR） | Claude 订阅/Max credits 导流 API | Agent SDK/Claude Code、Skills/MCP 捐基金会 | 锁语义+账单；runtime 仅占成本 ~14% |
| Google | cache 按 token·h 收租、File Search | **Interactions store 默认，55 天** | grounding $14/1k、CI 免费 | Agent Runtime $0.085/vCPU·h + Memory Bank | Gemini Enterprise $21–60/席 | ADK（月 6T token）+A2A | 每层一个开关；治理资产（Identity/Registry）做锁定 |
| AWS | cache 读-90%、KB | **兼容 OpenAI Responses** | Browser/CI/Gateway 计次计时 | **AgentCore**（microVM/Instances 14 天）+ managed harness | Marketplace/Payments 抽成 | Strands（2500 万下载） | 编排免费，六张周边账单；Identity 进运行时即免费 |
| Microsoft | cache/BYO Cosmos | Responses（2025-11 默认） | Bing grounding $35/1k、CI 按 session | Hosted Agents $0.0994/vCPU·h + Entra Agent ID | Copilot Studio credit + M365 $30/席 | Agent Framework（SK+AutoGen） | 三张账单按买家分轨；关停旧 API 制造迁移 |
| Mistral | prompt_cache_key | **Agents API conversations（分支/续接）** | search/code $30/1k（发布价） | Studio Agent Runtime（Temporal）+ Workflows | Vibe Team $24.99/席 + API allowance | — | EU 主权差异化；席位+用量双轨 |
| 火山方舟 | 隐式缓存免费、Session 缓存 | **Responses store 默认（2025-07）** | 内置工具仅 Responses 可用 | ArkClaw 托管 OpenClaw | **Agent Plan/AFP 订阅**、豆包/TRAE、HiAgent 私有化 | Coze Studio/Loop/Eino 开源 | 扣子企业版裁撤，状态层收回主端 |
| 智谱 | cache | 清言智能体 API（存续待核） | Coding Plan 内置 4 MCP 按次 | AutoGLM 云设备（面向 C 端/硬件） | Coding Plan ¥49–469 | Open-AutoGLM（MIT） | 状态押端侧+订阅，开放平台状态层薄 |
| DeepSeek | cache 命中 0.02 元/M | 应用 API 服务端拼接（2026-11） | 全家桶工具费另收 | **不做** | **不做** | Harness（MIT，日 92 万亿 token） | 放弃状态收费换调用量 |
| Kimi/MiniMax/阶跃 | cache | 不对外开放 | 云沙箱（Kimi 用阿里云 ACS） | 仅自有产品内 | Kimi Work $19、Token Plan ¥49–469 | Step Code（MIT） | 入口收拢型 |
| Dify/LangSmith/n8n | — | **状态在中间层** | 执行/审批/cron 计费 | 托管或自托管 | 席位+执行计量 | 社区版开源 | 截走模型厂商让出的状态层 |

路线分类（按状态层归属）：
1. **接口状态型**（OpenAI/Google/Mistral/方舟）：在模型 API 内长出 store/会话原语，内置工具做 exclusive 钩子。
2. **语义账单型**（Anthropic）：状态留客户，靠 cache 经济学 + 模型-语义协同训练 + 可选托管运行时。
3. **云周边账单型**（AWS/Azure）：编排免费，状态成本外溢到既有云账单，身份/治理/交易做深锁。
4. **开源 harness 导流型**（DeepSeek/阶跃/智谱部分）：放弃状态层收费，用免费 harness 换 token 调用量。
5. **入口收拢型**（字节终端/Kimi/MiniMax）：状态收进自有 App/桌面端，订阅变现，独立中间平台裁撤。

---

## 8. 百炼现状锚点（本地代码核实）

用本仓 dashscope-sdk-java 核实（2026-12-07）：

- **L2 已有**：百炼 Responses API 存在，legacy Assistants/Threads/Runs 已整体标记弃用并指向 Responses 迁移（`src/main/java/com/alibaba/dashscope/legacy_2x/threads/Threads.java:22`、`legacy_2x/assistants/Assistants.java:28`，指向 help.aliyun.com 同步调用 API 文档）——与 OpenAI Assistants→Responses 的收敛同构。
- **L4 原语已相当完整**：`applications/agentstudio/` 暴露 Agents / **Sessions（events/threads/resources）** / Environments / **Deployments（cron 型）+ DeploymentRuns** / **MemoryStores** / **Skills** / **Vaults（凭证）** / Files / WebhookEndpoints / Security / Usage / DynamicWorkflows（`AgentStudioClient.java:25-38`）——对标 Claude Managed Agents / OpenAI Agents API 的资源模型基本齐了，且多了 Vaults/Security 这类企业件。
- **缺的是漏斗，不是顶层**：〔判断，基于本仓可见面〕L0→L2→L4 之间的「坡度」没有做出来——compatible-mode 裸流量（百炼最大的流量池）与 Responses/Agent Studio 之间没有 store 默认化、内置工具 exclusive、一行升级这类低摩擦通道；MA 靠销售/控制台硬推，等于让用户从 L0 直接跳 L4。这正是「吃不到模型流量红利」的结构性原因。
- 未核实项（本仓看不到，需线上/网关侧确认）：Responses 的 store 默认值与保留期、内置工具清单与计费、compatible-mode 是否透传状态原语、Agent Studio 的实际计费口径。

---

## 9. 启示：方向性判断（非 to-do）

以下每条都是「行业证据 → 方向判断」，不是执行清单。

**J1｜转化主战场在 L0→L2 的接口坡度，不在 L4 的产品推广。**
证据：OpenAI store 默认化蔓延到 CC 新账号、方舟 Responses 内置工具 exclusive、Google 单端点 `model=`→`agent=` 一个参数升级；反例：Agent Builder 与扣子企业版两个可视化中间层先后裁撤。
判断：百炼的模型流量在 compatible-mode/DASH 网关上，转化楔子应长在**这条流量已经流经的接口**上（store 默认、previous_response_id、服务端压缩、内置工具只在 Responses 侧可用），让开发者「少写一个历史数组」就完成第一次状态让渡；MA/Agent Studio 是漏斗的承接层而非获客层。硬推 L4 等于要求用户一次交出全部，行业里没有人这样做成。

**J2｜状态免费、消耗收钱，是已被三家验证的定价结构。**
证据：OpenAI/Anthropic/AWS 平台层全部免费或近免费，收入在被状态放大的 token（链式历史全额计费、agent 化 2–5 倍、Claude Code 前 5% 用户 20 倍）。
判断：不要试图靠「Agent 平台费」本身盈利，也不要用平台费筑进入门槛；托管状态/编排做免费润滑剂，商业目标是把每会话 token 消耗做长做深。Agent Plan/AFP（方舟）和 Coding Plan（智谱/MiniMax）说明订阅制是token 消耗的「批发包装」，可作为 L2.5 的中间商品，而非替代按量。

**J3｜云厂商的结构性优势是周边账单和身份，应该用足。**
证据：AWS Identity 进运行时即免费、Azure BYO storage 拉动 Cosmos 账单、Entra Agent ID 统一治理面；OpenAI 画布 14 个月证伪后把 harness 卖给云。
判断：百炼/阿里云与 AWS/Azure 同构——状态可以外溢到 OSS/SLS/表格存储/函数计算的既有账单，安全中心/护栏/凭证边界（Vaults 已在 SDK 面上）是纯模型厂商给不了的治理件。MA 的差异化不应是「又一个画布」，而是「模型流量进来后，身份、护栏、审计、账单天然都在阿里云」。

**J4｜开源 harness 导流是被 DeepSeek 验证的下限打法，也是不做的代价。**
证据：DeepSeek Harness 日 92 万亿 token 走官方 API；通义是 Dify 第二大插件（197 万安装）但状态归 Dify。
判断：即便托管平台推进慢，也应确保「开源 harness/框架跑通义模型」的路径摩擦最低（官方 skill/cookbook/兼容端点/缓存亲和），先把 token 红利吃住；否则免费状态层由 Dify/LangSmith 提供，我们连 token 定价权都会被比价侵蚀。这与 J1 不冲突：harness 导流保下限，接口坡度做上限。

**J5｜接口稳定性与合规分级是转化信任的定价维度。**
证据：OpenAI 一年搬两次家（Assistants、Prompts 相继关停）伤害信任；Anthropic 用 ZDR/HIPAA 明码标价区分无状态与托管两条路线，并给整体自托管逃生门；Google/Mistral 均提供混合部署。
判断：百炼的状态原语要有明确的长期承诺（保留期、迁移工具、弃用节奏），并用「安全等级分级」而非二分来标注托管态（呼应现有对外材料口径：高/低安全等级）；企业客户给 BYO 存储/自托管选项——行业证明「逃生门」不是丢客户，而是让客户敢上船。

**J6｜警惕两个已被证伪的投入方向。**
证据：可视化画布（Agent Builder 13.5 个月关停；扣子公有云盘子 2.5 亿、份额第一仍裁撤）；独立低代码中间平台在中国公有云市场不赚钱（私有化 17.5 亿是 7 倍盘子）。
判断：资源不应投向「再做一个更好的画布」；企业侧的钱在私有化治理（HiAgent/Dify 企业版路线），公有云侧的钱在接口状态层+订阅包装。

---

## 10. 开放问题（下一轮需要内部数据/决策）

- Q1 百炼 compatible-mode 流量中，多轮对话（客户端自带 history）占比多少？这是 L0→L2 可转化池的规模估计，决定 J1 的优先级。
- Q2 Responses 现状：store 默认值、保留期、内置工具清单、与网关计费/护栏链路的兼容性（需网关侧核实，本仓看不到）。
- Q3 Agent Studio 的计费与 GA 状态、和 MA 的产品关系——L4 承接层是否已就绪到可以接漏斗流量。
- Q4 是否做「Agent 订阅包」（对标 Agent Plan/AFP、Coding Plan）：需要 token 成本模型与套利风险评估（Anthropic 2026-06 订阅风波是前车之鉴）。
- Q5 开源导流层的现状盘点：Qwen 官方 cookbook/skill 对主流 harness（Claude Code/Codex/OpenClaw/Dify）的覆盖与摩擦测量。

---

## 附：主要来源索引

- OpenAI：developers.openai.com（migrate-to-responses / conversation-state / background / agents / pricing / deprecations，2026-12-07 抓取）；openai.com/index/new-tools-for-building-agents/（2025-03-11）、introducing-agentkit/（2025-10-06，含 2026-06-03 弃用横幅）、introducing-the-agents-api/（2026-09-10）、introducing-apps-in-chatgpt/（2025-10-06）；help.openai.com Plugin Directory 条目。
- Anthropic：platform.claude.com（pricing / context-editing / compaction / managed-agents/overview，2026-12-07）；anthropic.com/news/context-management（2025-09-29）、engineering/building-agents-with-the-claude-agent-sdk（2025-09-29）、equipping-agents-for-the-real-world-with-agent-skills（2025-10-16）、donating-agent-skills-to-the-agentic-ai-foundation（2026-10-22）；API release notes 镜像；S-1 转述（fool.com 2026-11-30 等，二手）。
- Google：cloud.google.com/vertex-ai/generative-ai/docs/agent-engine/overview（直读）；gemini pricing 官方镜像（2026-06-09 快照）；googleapis/python-genai README（直读）；Next '26 官方博客转载（2026-04-27）；agentpedia 平台横评（2026-11-11）；Gemini Enterprise 定价多源（Sentra 2026-09-01 / GoSearch 2026-11-04）。
- AWS：aws.amazon.com/bedrock/agentcore/pricing/；hidekazu-konishi.com Bedrock 全时间线（更新至 2026-10-03）；AWS News Blog re:Invent 2025/2026 综述（Pulumi 2025-12-10 / ryzlabs 2026-12-01）；Amazon Q3 2026 财报转述（InfotechLead 2026-10-30）。
- Microsoft：learn.microsoft.com（foundry/agents/overview 2026-12-05、foundry-classic/agents/whats-new、faq、azure-openai-to-responses）；azure.microsoft.com blog（Build 2025-05-20、Agent Framework 2025-10-01）；Big Hat Group Hosted Agents 简报（2026-04-24，二手）。
- Mistral：mistral.ai/news/agents-api（2025-05-27，本环境拦截，经 Techzine/DataCamp 交叉）；scriptbyai 时间线（2026-10-06）；vdf.ai 定价核对（2026-12-04）。
- 国内：ark.volcengine.com Responses 迁移/上下文缓存文档（2026-11-30/12-01）；volcengine.com 扣子计费 FAQ（2026-10-15）；火山引擎/扣子下线公告转述（36氪 2026-12-02 等）；DeepSeek 应用 API/Harness 报道（今日头条 2026-11-18、新浪财经 2026-11-23）；智谱 Coding Plan/AutoGLM 横评（CSDN 2026-07/12）；Dify/LangSmith/n8n 定价与规模（vdf.ai 2026-11-06、今日头条 2026-12-01、peppereffect 2026-10-19）。
- 百炼锚点：本仓 `src/main/java/com/alibaba/dashscope/legacy_2x/threads/Threads.java:22`、`legacy_2x/assistants/Assistants.java:28`、`applications/agentstudio/AgentStudioClient.java:25-38`（2026-12-07 本地核实）。

> 口径提醒：各家 2026 年价格为快照，且部分域名（ai.google.dev / mistral.ai）本环境被拦截、依赖镜像与二手交叉；标注〔二手待核验〕的条目（Agents Classic 停新客、Azure CI 单价、HiAgent 报价、智谱清言 API 存续）在对外引用前需再核。