# 本地 Mock 调试

对着一个 canned 网关开发调试：**除 loopback 外零网络调用、零 token 成本**。JDK `HttpServer`
在进程内返回预设的 chat 信封；用 `builder.baseUrl(...)` 把客户端指向它，即可确定性地演练成功
与错误路径 —— 不花一个真实 token。去掉 override，同一份调用代码即可跑真实网关。

完整可运行示例：
[LocalMockDebugging](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/testing/LocalMockDebugging.java)。

??? example "完整可运行示例：LocalMockDebugging.java（自动同步）"
    ```java
    --8<-- "examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/testing/LocalMockDebugging.java"
    ```

## Mock 网关

按请求体路由，一个服务器服务多个场景 —— 消息包含 `trigger-error` 返回 400，其余返回正常补全
信封：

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
        + "{\"role\":\"assistant\",\"content\":\"你好，这是本地 Mock 返回。\"}}]},"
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

## 把客户端指向它

```java
String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1";
try (DashScopeClient client = DashScopeClient.builder()
    .apiKey("sk-mock")     // mock 不会校验 key
    .baseUrl(baseUrl)      // 等价写法：-Ddashscope.base.url=http://127.0.0.1:<port>/api/v1
    .build()) {
  ChatCompletion resp = client.chat().completions().create(
      ChatCompletionCreateParams.builder()
          .model("qwen-plus")
          .messages(Collections.singletonList(Message.user("你好")))
          .build());
  System.out.println(resp.outputText());
}
```

## 演练错误路径

```java
// 路径 1：默认抛类型化异常（raiseOnError=true）。
try {
  chat(client, "trigger-error");
} catch (DashScopeException exc) {
  System.out.println(exc.getClass().getSimpleName() + " " + exc.getCode()
      + " status=" + exc.getStatusCode());
}

// 路径 2：内联检查错误。派生客户端共享父客户端连接池，不能比父客户端活得更久。
DashScopeClient lenient =
    client.withOptions(ClientOptions.builder().raiseOnError(false).build());
ChatCompletion err = chat(lenient, "trigger-error");
System.out.println("is_error=" + err.isError() + " code=" + err.getCode());
```

把预设的 400 换成 429 信封或内容过滤业务码，即可排练 `RateLimitException` /
`ContentFilterException` 的处理 —— 见[错误与诊断](errors.md)。

## 离线测试套件

整个 `examples/` 工程也可以对着 MockWebServer 离线运行（无 API key、无费用）：

```bash
mvn -f examples/pom.xml clean test
```