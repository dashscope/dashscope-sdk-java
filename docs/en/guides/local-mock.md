# Local Mock Debugging

Develop and debug against a canned gateway with **zero network calls beyond loopback and zero
token cost**. A JDK `HttpServer` serves canned chat envelopes in-process; pointing the client at
it via `builder.baseUrl(...)` exercises success and error paths deterministically — before
spending a single real token. Drop the override and the exact same calling code runs against
the real gateway.

Full runnable example:
[LocalMockDebugging](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/testing/LocalMockDebugging.java).

??? example "Full runnable example: LocalMockDebugging.java (auto-synced)"
    ```java
    --8<-- "examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/testing/LocalMockDebugging.java"
    ```

## The mock gateway

Route by request body so one server serves many scenarios — a message containing
`trigger-error` gets a 400, anything else a normal completion envelope:

```java
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;

HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
server.createContext("/", exchange -> {
  String body = new String(readAll(exchange.getRequestBody()), StandardCharsets.UTF_8);
  byte[] payload;
  int status;
  if (body.contains("trigger-error")) {
    status = 400;
    payload = "{\"code\":\"InvalidParameter\",\"message\":\"mocked bad request\"}"
        .getBytes(StandardCharsets.UTF_8);
  } else {
    status = 200;
    payload = ("{\"output\":{\"choices\":[{\"finish_reason\":\"stop\",\"message\":"
        + "{\"role\":\"assistant\",\"content\":\"Hello from the local mock.\"}}]},"
        + "\"usage\":{\"input_tokens\":8,\"output_tokens\":4,\"total_tokens\":12},"
        + "\"request_id\":\"mock-req-1\"}").getBytes(StandardCharsets.UTF_8);
  }
  exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
  exchange.sendResponseHeaders(status, payload.length);
  try (OutputStream out = exchange.getResponseBody()) {
    out.write(payload);
  }
  exchange.close();
});
server.start();
```

## Point the client at it

```java
String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1";
try (DashScopeClient client = DashScopeClient.builder()
    .apiKey("sk-mock")     // never validated by the mock
    .baseUrl(baseUrl)      // equivalently: -Ddashscope.base.url=http://127.0.0.1:<port>/api/v1
    .build()) {
  ChatCompletion resp = client.chat().completions().create(
      ChatCompletionCreateParams.builder()
          .model("qwen-plus")
          .messages(Collections.singletonList(Message.user("Hello")))
          .build());
  System.out.println(resp.outputText());
}
```

## Drill the error paths

```java
// Path 1: typed exception by default (raiseOnError=true).
try {
  chat(client, "trigger-error");
} catch (DashScopeException exc) {
  System.out.println(exc.getClass().getSimpleName() + " " + exc.getCode()
      + " status=" + exc.getStatusCode());
}

// Path 2: inspect the error inline. The derived client shares the parent's connection pool
// and must not outlive it.
DashScopeClient lenient =
    client.withOptions(ClientOptions.builder().raiseOnError(false).build());
ChatCompletion err = chat(lenient, "trigger-error");
System.out.println("is_error=" + err.isError() + " code=" + err.getCode());
```

Swap the canned 400 for a 429 envelope or a content-filter business code to rehearse
`RateLimitException` / `ContentFilterException` handling — see [Errors and Diagnosis](errors.md).

## Offline test suite

The whole `examples/` project also runs offline against MockWebServer (no API key, no charges):

```bash
mvn -f examples/pom.xml clean test
```