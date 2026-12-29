# HappyOyster World Model

HappyOyster is the world-model Open API: generate an interactive world from a prompt and a first
frame, enter it as a live "travel", steer the travel while it runs, and collect the composed video
artifacts afterwards. Three experience modes share one surface:

| Mode | Accessor | Creation | Travel controls |
|---|---|---|---|
| Adventure | `client.happyoyster().adventure()` | perspective + prompt + firstFrameImage | none (status/end only) |
| Directing | `client.happyoyster().directing()` | simple (prompt) or scriptlist (typed ScriptList) | pause / resume / rewind / instruct / update-script |
| Acting | `client.happyoyster().acting()` | prompt + firstFrameImage (480p / 9:16 defaults) | pause / resume / instruct |

Both clients expose the namespace: `client.happyoyster()` (sync) and `asyncClient.happyoyster()`
(full `CompletableFuture` twins, including a non-blocking `waitForWorldReady`). Types live in
`types.happyoyster`. Adapted from the runnable examples
[HappyOysterAdventureWorld](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterAdventureWorld.java),
[HappyOysterDirectingScript](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterDirectingScript.java) and
[HappyOysterActingSession](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterActingSession.java).

The Open API covers the server side only: world lifecycle, credentials, history and artifacts.
RTC connection setup, media rendering and real-time Adventure control commands belong to the
Android/iOS/Web client SDKs and are out of scope for this SDK.

??? example "Full runnable example: HappyOysterAdventureWorld.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterAdventureWorld.java"
    ```

??? example "Full runnable example: HappyOysterDirectingScript.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterDirectingScript.java"
    ```

??? example "Full runnable example: HappyOysterActingSession.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/happyoyster/HappyOysterActingSession.java"
    ```

## Endpoint and credentials

HappyOyster only runs on workspace-scoped maas endpoints. Configure `DASHSCOPE_WORKSPACE` (or
`builder().workspace(...)`) and the SDK derives
`https://{workspace}.{region}.maas.aliyuncs.com/api/v2/apps/happyoyster-1.0-<mode>/openapi/v1`.
An explicit `baseUrl` is used as the service root as-is; the legacy shared gateway
(`dashscope.aliyuncs.com/api/v1`) is rejected with an `IllegalArgumentException`. World creation,
detail, list, delete, credentials and artifacts require the primary API key; travel lifecycle and
control calls also accept temporary keys. The SDK never pre-judges key prefixes.

## Quick start: create → wait → enter → end

```java
WorldCreateResult world = client.happyoyster().adventure().createWorld(
    AdventureWorldCreateParams.builder()
        .perspective("first_person")                       // or third_person
        .prompt("a quiet valley at dawn")
        .firstFrameImage(ImageRef.builder().url("https://example.com/f.png").build())
        .build());                                         // async generation, server default
WorldBuildStatus ready = client.happyoyster().adventure()
    .waitForWorldReady(world.getEncryptedWorldId());       // blocks: 3s interval, 600s budget
TravelTicket ticket = client.happyoyster().adventure().getTicket(world.getEncryptedWorldId());
EnterTravelResult travel = client.happyoyster().adventure().enterTravel(
    EnterTravelParams.builder().ticket(ticket.getTicket()).maxExperienceTimeSec(60).build());
// ... render travel.getRtcConfig() / getPlayUrl() in your player, poll getTravelStatus ...
client.happyoyster().adventure().endTravel(travel.getEncryptedTravelId());
```

`ImageRef` takes exactly one of `url` or `base64` (validated before any I/O). `waitForWorldReady`
overloads accept `(id[, options])` and `(id, interval, timeout[, options])`; a failed build raises
`DashScopeException` (or surfaces the status when `raiseOnError=false`), and budget exhaustion
raises `ApiTimeoutException`. The async twin polls through the client's shared scheduler without
blocking a pool thread; `asyncClient.close()` fails in-flight waits with `IllegalStateException`.
`maxExperienceTimeSec` (60/90/120) exists only on Adventure; Directing/Acting `enterTravel` takes
the ticket alone.

## Directing: scriptlist creation and travel controls

```java
ScriptList script = ScriptList.builder()
    .synopsis("a short heist")                             // required, <= 2000 chars
    .videoTitle("My Film")
    .subjects(Arrays.asList(ScriptList.Subject.builder()
        .label("[character_1]").name("Ada").type("character").build()))
    .acts(Arrays.asList(ScriptList.Act.builder()
        .turn(1).content("opening shot").cameraType("Static").shotSize("Wide").cut("long-take")
        .build()))                                         // 1-45 acts at creation
    .build();
client.happyoyster().directing().createWorld(DirectingWorldCreateParams.builder()
    .resolution("480p").creationModel("scriptlist")
    .firstFrameImage(ImageRef.builder().url("https://example.com/f.png").build())
    .scriptList(script).build());
```

Simple mode (`creationModel` omitted or `simple`) requires `resolution` + `prompt` and accepts
`eventStyle` (`normal`/`dramatic`), `layout`, `narrative`, optional `firstFrameImage` and up to six
`inputImages`. While a travel runs:

```java
client.happyoyster().directing().pauseTravel(travelId);                 // -> status paused
client.happyoyster().directing().rewindTravel(RewindParams.builder()
    .encryptedTravelId(travelId).rewindToSec(84.0).build());            // paused first; snaps to 4s
client.happyoyster().directing().resumeTravel(travelId);                // -> status running
client.happyoyster().directing().sendInstruct(travelId, "turn left");   // simple travels only
client.happyoyster().directing().updateScript(UpdateScriptParams.builder()
    .encryptedTravelId(travelId)
    .scriptList(ScriptList.builder().acts(exactly45Acts).build())       // turns 1-45, scriptlist only
    .build());
```

`sendInstruct` also takes `InstructParams` with an optional `clientRequestId` idempotency key;
`rewindTravel`/`updateScript` params carry an optional `userAgent`. Acting exposes the same
`pauseTravel`/`resumeTravel`/`sendInstruct` (instruct accepts running or paused travels) but no
rewind or update-script.

## Errors, pagination and artifacts

Business responses arrive as HTTP 200 with a numeric `{code, message, data}` envelope. `code=0`
maps `data` into the typed result; non-zero codes raise `ApiStatusException` carrying the numeric
code string (or fill the result's `code`/`message` when `raiseOnError=false`). Gateway auth
failures stay raw 4xx/5xx on the standard transport error path. Travel failure reasons
(`TRAVEL_NO_STREAM_AUTO_END`, ...) are data fields on `TravelStatus`/`EndTravelResult`, not
exceptions — branch on `errorCode`, never on message text.

`listWorlds`/`listTravels` return `WorldPage`/`TravelPage` with `items` + `pagination`; always
page with the response's `pagination.pageSize`/`hasMore` (request values may be clamped).
`getTravelArtifacts(travelId)` (completed travels) exposes four video variants — `original`,
`withWatermark`, `withInstruction`, `withInstructionAndWatermark` — each with
`url`/`status`/`resolution`/`durationSec`, plus an overall `composeStatus`
(`ready`/`partial`/`processing`).