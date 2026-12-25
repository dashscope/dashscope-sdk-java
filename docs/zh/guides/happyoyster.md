# HappyOyster 世界模型

HappyOyster 是世界模型 Open API：用提示词与首帧图生成可交互世界，以「Travel」形式进入实时体验，
运行中下达控制指令，结束后领取合成视频产物。三种体验模式共享一套表面：

| 模式 | 访问器 | 创建 | Travel 控制 |
|---|---|---|---|
| Adventure | `client.happyoyster().adventure()` | perspective + prompt + firstFrameImage | 无（仅 status/end） |
| Directing | `client.happyoyster().directing()` | simple（prompt）或 scriptlist（类型化 ScriptList） | pause / resume / rewind / instruct / update-script |
| Acting | `client.happyoyster().acting()` | prompt + firstFrameImage（默认 480p / 9:16） | pause / resume / instruct |

双客户端均暴露该命名空间：`client.happyoyster()`（同步）与 `asyncClient.happyoyster()`
（全量 `CompletableFuture` 孪生，含非阻塞 `waitForWorldReady`）。类型位于 `types.happyoyster`。
改编自可运行示例
[HappyOysterAdventureWorld](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterAdventureWorld.java)、
[HappyOysterDirectingScript](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterDirectingScript.java) 与
[HappyOysterActingSession](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterActingSession.java)。

Open API 仅覆盖服务端职责：世界生命周期、凭证、历史与产物。RTC 建连、媒体渲染与 Adventure
实时操控指令属于 Android/iOS/Web 客户端 SDK，不在本 SDK 范围。

??? example "完整可运行示例：HappyOysterAdventureWorld.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterAdventureWorld.java"
    ```

??? example "完整可运行示例：HappyOysterDirectingScript.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterDirectingScript.java"
    ```

??? example "完整可运行示例：HappyOysterActingSession.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterActingSession.java"
    ```

## 端点与凭证

HappyOyster 仅在工作空间级 maas 端点可用。配置 `DASHSCOPE_WORKSPACE`（或 `builder().workspace(...)`），
SDK 推导 `https://{workspace}.{region}.maas.aliyuncs.com/api/v2/apps/happyoyster-1.0-<mode>/openapi/v1`。
显式 `baseUrl` 原样作为服务根；legacy 共享网关（`dashscope.aliyuncs.com/api/v1`）会被
`IllegalArgumentException` 拒绝。创建/详情/列表/删除/凭证/产物仅主 API Key；Travel 生命周期与控制
调用也接受临时 Key。SDK 不做 Key 前缀预判。

## 快速开始：创建 → 等待 → 进入 → 结束

```java
WorldCreateResult world = client.happyoyster().adventure().createWorld(
    AdventureWorldCreateParams.builder()
        .perspective("first_person")                       // 或 third_person
        .prompt("a quiet valley at dawn")
        .firstFrameImage(ImageRef.builder().url("https://example.com/f.png").build())
        .build());                                         // 异步生成，服务端默认
WorldBuildStatus ready = client.happyoyster().adventure()
    .waitForWorldReady(world.getEncryptedWorldId());       // 阻塞：3s 间隔，600s 预算
TravelTicket ticket = client.happyoyster().adventure().getTicket(world.getEncryptedWorldId());
EnterTravelResult travel = client.happyoyster().adventure().enterTravel(
    EnterTravelParams.builder().ticket(ticket.getTicket()).maxExperienceTimeSec(60).build());
// ... 用 travel.getRtcConfig() / getPlayUrl() 驱动播放器，轮询 getTravelStatus ...
client.happyoyster().adventure().endTravel(travel.getEncryptedTravelId());
```

`ImageRef` 的 `url` 与 `base64` 互斥且必居其一（先于任何 I/O 校验）。`waitForWorldReady` 重载为
`(id[, options])` 与 `(id, interval, timeout[, options])`；构建失败抛 `DashScopeException`
（`raiseOnError=false` 时返回状态对象），预算耗尽抛 `ApiTimeoutException`。异步孪生经客户端共享
调度器轮询，不占用池线程睡眠；`asyncClient.close()` 会以 `IllegalStateException` 终止在途等待。
`maxExperienceTimeSec`（60/90/120）仅 Adventure 提供；Directing/Acting 的 `enterTravel` 只收 ticket。

## Directing：scriptlist 创建与 Travel 控制

```java
ScriptList script = ScriptList.builder()
    .synopsis("a short heist")                             // 必填，<= 2000 字符
    .videoTitle("My Film")
    .subjects(Arrays.asList(ScriptList.Subject.builder()
        .label("[character_1]").name("Ada").type("character").build()))
    .acts(Arrays.asList(ScriptList.Act.builder()
        .turn(1).content("opening shot").cameraType("Static").shotSize("Wide").cut("long-take")
        .build()))                                         // 创建时 1-45 拍
    .build();
client.happyoyster().directing().createWorld(DirectingWorldCreateParams.builder()
    .resolution("480p").creationModel("scriptlist")
    .firstFrameImage(ImageRef.builder().url("https://example.com/f.png").build())
    .scriptList(script).build());
```

simple 模式（`creationModel` 省略或 `simple`）必填 `resolution` + `prompt`，可选 `eventStyle`
（`normal`/`dramatic`）、`layout`、`narrative`、`firstFrameImage` 与至多 6 张 `inputImages`。
Travel 运行中：

```java
client.happyoyster().directing().pauseTravel(travelId);                 // -> status paused
client.happyoyster().directing().rewindTravel(RewindParams.builder()
    .encryptedTravelId(travelId).rewindToSec(84.0).build());            // 须先 paused；对齐 4s 边界
client.happyoyster().directing().resumeTravel(travelId);                // -> status running
client.happyoyster().directing().sendInstruct(travelId, "turn left");   // 仅 simple Travel
client.happyoyster().directing().updateScript(UpdateScriptParams.builder()
    .encryptedTravelId(travelId)
    .scriptList(ScriptList.builder().acts(exactly45Acts).build())       // turn 1-45，仅 scriptlist
    .build());
```

`sendInstruct` 也接受 `InstructParams`（可选 `clientRequestId` 幂等键）；`rewindTravel`/`updateScript`
参数携带可选 `userAgent`。Acting 提供同形 `pauseTravel`/`resumeTravel`/`sendInstruct`（instruct 在
running 或 paused 均可），但无 rewind 与 update-script。

## 错误、分页与产物

业务响应一律 HTTP 200 + 数字信封 `{code, message, data}`。`code=0` 将 `data` 映射为类型化结果；
非零码抛 `ApiStatusException`（携带数字码字符串；`raiseOnError=false` 时填充结果的 `code`/`message`）。
网关鉴权失败保持裸 4xx/5xx，走标准传输层错误路径。Travel 失败原因（`TRAVEL_NO_STREAM_AUTO_END` 等）
是 `TravelStatus`/`EndTravelResult` 的数据字段而非异常——按 `errorCode` 分支，切勿匹配文案。

`listWorlds`/`listTravels` 返回 `WorldPage`/`TravelPage`（`items` + `pagination`）；翻页必须用响应的
`pagination.pageSize`/`hasMore`（请求值可能被钳制）。`getTravelArtifacts(travelId)`（须 completed）
暴露四种视频变体——`original`、`withWatermark`、`withInstruction`、`withInstructionAndWatermark`——
各含 `url`/`status`/`resolution`/`durationSec`，另有总 `composeStatus`（`ready`/`partial`/`processing`）。