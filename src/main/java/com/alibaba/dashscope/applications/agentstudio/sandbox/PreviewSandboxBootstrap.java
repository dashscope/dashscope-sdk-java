package com.alibaba.dashscope.applications.agentstudio.sandbox;

import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.HttpTransport;
import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.PlatformHttp;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Private envd bootstrap for native Web UI in an ordinary Sandbox. */
final class PreviewSandboxBootstrap {
  private static final int ENVD_PORT = 49983;
  private static final int DSH_WEB_PORT = 8080;
  private static final Duration TIMEOUT = Duration.ofSeconds(90);
  private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
  private static final String CREDENTIALS = "/home/user/.dsh/.credentials.yaml";
  private static final String MODEL_PATCH = "/home/user/.dsh/native-web-preview.json";
  private static final String TOKEN_PREFIX = "DSH_WEB_TOKEN=";
  private static final ObjectReader FRAME_READER =
      PlatformHttp.JSON.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private static final String START_WEB =
      String.join(
          "\n",
          "umask 077",
          "wrapper=$(mktemp -d)",
          "trap 'rm -rf -- \"$wrapper\"' EXIT",
          "cat > \"$wrapper/dsh\" <<'SH'",
          "#!/bin/bash",
          "if [ \"$1\" != web ]; then",
          "    exec /home/user/.dsh/bin/dsh \"$@\"",
          "fi",
          "shift",
          "if [ \"$DSH_PREVIEW_FRESH\" = true ]; then",
          "    unset DASHSCOPE_API_KEY DEEPSEEK_API_KEY",
          "fi",
          "if [ \"${DEEPSEEK_API_KEY:-}\" = \"$DSH_PREVIEW_PLACEHOLDER\" ]; then",
          "    unset DEEPSEEK_API_KEY",
          "fi",
          "unset DSH_PREVIEW_PLACEHOLDER",
          "if [ -f \"$DSH_PREVIEW_PATCH\" ]; then",
          "    exec /home/user/.dsh/bin/dsh --profile web --patch \"$DSH_PREVIEW_PATCH\" \"$@\"",
          "fi",
          "exec /home/user/.dsh/bin/dsh web \"$@\"",
          "SH",
          "chmod 700 \"$wrapper/dsh\"",
          "export PATH=\"$wrapper:$PATH\" DSH_PREVIEW_PATCH=\"$1\" DSH_PREVIEW_FRESH=\"$3\"",
          "# Only for the image script's startup check. Remove the placeholder before starting the"
              + " DSH process.",
          "export DSH_PREVIEW_PLACEHOLDER=unused-preview-placeholder",
          "DEEPSEEK_API_KEY=\"${DEEPSEEK_API_KEY:-$DSH_PREVIEW_PLACEHOLDER}\"    "
              + " /opt/deepseek-harness/start.sh --trusted-host \"$2\"",
          "");

  private final String sandboxId;
  private final SandboxConnection connection;
  private final URI envd;
  // One transport per bootstrap: a fresh client per send would re-run config resolution and
  // tear down the connection pool every time. Closed by Route owners (or on prepare failure).
  private HttpTransport transport;
  // Sticky: a late pairing-thread send after close must fail, not resurrect a transport that
  // nobody would ever close.
  private boolean closed;

  private PreviewSandboxBootstrap(String sandboxId, SandboxConnection connection)
      throws IOException {
    this.sandboxId = sandboxId;
    this.connection = connection;
    envd = endpoint(connection.envdUrl());
  }

  static final class Route {
    private final URI upstream;
    private final String loginToken;
    private final Map<String, String> headers;
    private final boolean openClaw;
    private final PreviewSandboxBootstrap bootstrap;

    Route(
        URI upstream,
        String loginToken,
        Map<String, String> headers,
        boolean openClaw,
        PreviewSandboxBootstrap bootstrap) {
      this.upstream = upstream;
      this.loginToken = loginToken;
      this.headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
      this.openClaw = openClaw;
      this.bootstrap = bootstrap;
    }

    URI upstream() {
      return upstream;
    }

    String loginToken() {
      return loginToken;
    }

    Map<String, String> headers() {
      return headers;
    }

    boolean openClaw() {
      return openClaw;
    }

    PreviewSandboxBootstrap bootstrap() {
      return bootstrap;
    }

    @Override
    public String toString() {
      return "Route[upstream=" + upstream + ", credentials=<redacted>]";
    }
  }

  static Route prepare(
      String sandboxId,
      SandboxConnection connection,
      OfficialImage image,
      boolean fresh,
      String modelUrl,
      String modelId,
      String modelKey,
      String modelApi)
      throws IOException, InterruptedException {
    String domain = connection.domain();
    String accessToken = connection.envdAccessToken();
    if (domain == null
        || Java8.isBlank(domain)
        || accessToken == null
        || Java8.isBlank(accessToken)) {
      throw new IOException("Incomplete Sandbox connection information");
    }
    boolean openClaw = image == OfficialImage.OPENCLAW;
    int port = openClaw ? OpenClawWebUiBootstrap.PORT : DSH_WEB_PORT;
    String host = port + "-" + sandboxId + "." + domain;
    URI upstream = endpoint("https://" + host);
    if (!host.equals(upstream.getHost())) {
      throw new IOException("Invalid Sandbox Web endpoint");
    }
    PreviewSandboxBootstrap bootstrap = new PreviewSandboxBootstrap(sandboxId, connection);
    String token;
    try {
      token =
          openClaw
              ? OpenClawWebUiBootstrap.start(
                  bootstrap, "https://" + host, fresh, modelUrl, modelId, modelKey, modelApi)
              : bootstrap.startDsh(host, fresh, modelUrl, modelId, modelKey);
    } catch (IOException | InterruptedException | RuntimeException failure) {
      bootstrap.close();
      throw failure;
    }
    Map<String, String> headers = new LinkedHashMap<>();
    String trafficToken = connection.trafficAccessToken();
    if (trafficToken != null && !Java8.isBlank(trafficToken)) {
      headers.put("e2b-traffic-access-token", trafficToken);
    }
    if (openClaw) {
      headers.put("x-access-token", accessToken);
      headers.put("e2b-sandbox-id", sandboxId);
      headers.put("e2b-sandbox-port", Integer.toString(port));
    }
    return new Route(upstream, token, headers, openClaw, bootstrap);
  }

  private String startDsh(
      String host, boolean fresh, String modelUrl, String modelId, String modelKey)
      throws IOException, InterruptedException {
    if (fresh && !modelUrl.isEmpty()) {
      configureModel(modelUrl, modelId, modelKey);
    }
    String stdout =
        command(
            Arrays.asList(
                "/bin/bash",
                "-ec",
                START_WEB,
                "start-dsh-web",
                MODEL_PATCH,
                host,
                Boolean.toString(fresh)));
    return readToken(stdout, TOKEN_PREFIX);
  }

  static String readToken(String stdout, String prefix) throws IOException {
    return Arrays.stream(stdout.split("\r\n|\n|\r"))
        .filter(line -> line.startsWith(prefix))
        .map(line -> Java8.strip(line.substring(prefix.length())))
        .filter(value -> value.matches("[A-Za-z0-9_-]+"))
        .findFirst()
        .orElseThrow(() -> new IOException("Missing native Web UI token"));
  }

  private void configureModel(String url, String model, String key)
      throws IOException, InterruptedException {
    // When the key is empty, write only the model config and keep DSH's own credentials file.
    if (key.isEmpty()) {
      command(
          Arrays.asList(
              "/bin/sh", "-ec", "umask 077; set -C; : > \"$1\"", "model-config", MODEL_PATCH));
    } else {
      // Platform initialization may have created the credentials file; an explicit key may update
      // that regular file, while the preview config is still created only once.
      command(
          Arrays.asList(
              "/bin/sh",
              "-ec",
              "umask 077; set -C; : > \"$2\"; "
                  + "if [ -e \"$1\" ]; then [ -f \"$1\" ]; [ ! -L \"$1\" ]; "
                  + "else : > \"$1\"; fi; chmod 600 \"$1\"",
              "model-config",
              CREDENTIALS,
              MODEL_PATCH));
      ObjectNode credentials = PlatformHttp.JSON.createObjectNode().put("version", 1);
      credentials.putObject("refs").put("DASHSCOPE_API_KEY", key);
      putJson(CREDENTIALS, credentials);
    }
    ArrayNode patch = PlatformHttp.JSON.createArrayNode();
    ObjectNode provider =
        patch
            .addObject()
            .put("id", "llm-pi-ai")
            .putObject("config")
            .putObject("providers")
            .putObject("bailian-qwen");
    provider
        .put("displayName", "Bailian")
        .put("apiKeyEnv", "DASHSCOPE_API_KEY")
        .put("api", "openai-completions")
        .put("baseURL", url)
        .putArray("models")
        .addObject()
        .put("id", model)
        .put("maxTokens", 8192);
    patch
        .addObject()
        .put("id", "agent-default-model")
        .putObject("config")
        .put("provider", "bailian-qwen")
        .put("model", model);
    putJson(MODEL_PATCH, patch);
  }

  void putJson(String path, Object data) throws IOException, InterruptedException {
    putFile(path, PlatformHttp.JSON.writeValueAsBytes(data));
  }

  void putFile(String path, byte[] data) throws IOException, InterruptedException {
    send(
        request("files?path=" + PlatformHttp.formEncode(path) + "&username=user")
            .header("Content-Type", "application/octet-stream")
            .method("POST", HttpTransport.bytes(data)));
  }

  String command(List<String> argv) throws IOException, InterruptedException {
    ObjectNode process =
        PlatformHttp.JSON.createObjectNode().put("cmd", argv.get(0)).put("cwd", "/home/user");
    process.set("args", PlatformHttp.JSON.valueToTree(argv.subList(1, argv.size())));
    ObjectNode input = PlatformHttp.JSON.createObjectNode().put("stdin", false);
    input.set("process", process);
    byte[] message = PlatformHttp.JSON.writeValueAsBytes(input);
    byte[] payload =
        ByteBuffer.allocate(5 + message.length)
            .put((byte) 0)
            .putInt(message.length)
            .put(message)
            .array();
    byte[] response =
        send(
            request("process.Process/Start")
                .header("Content-Type", "application/connect+json")
                .header("Connect-Protocol-Version", "1")
                .header("connect-content-encoding", "identity")
                .method("POST", HttpTransport.bytes(payload)));
    return stdout(response);
  }

  private static String stdout(byte[] response) throws IOException {
    ByteBuffer buffer = ByteBuffer.wrap(response);
    StringBuilder stdout = new StringBuilder();
    boolean started = false;
    boolean ended = false;
    boolean finished = false;
    while (buffer.hasRemaining()) {
      if (buffer.remaining() < 5 || finished) {
        throw new IOException("Invalid Sandbox process stream");
      }
      int flags = buffer.get();
      int length = buffer.getInt();
      if ((flags != 0 && flags != 2) || length < 0 || length > buffer.remaining()) {
        throw new IOException("Invalid Sandbox process frame");
      }
      byte[] frame = new byte[length];
      buffer.get(frame);
      JsonNode value = frame(frame);
      if (flags == 2) {
        if (!ended || value.hasNonNull("error")) {
          throw new IOException("Sandbox process stream failed");
        }
        finished = true;
        continue;
      }
      if (ended) {
        throw new IOException("Sandbox process returned data after exit");
      }
      JsonNode event = value.path("event");
      if (event.has("start")) {
        if (started || event.path("start").path("pid").asInt() <= 0) {
          throw new IOException("Invalid Sandbox process start");
        }
        started = true;
      }
      JsonNode data = event.path("data").path("stdout");
      if (data.isTextual() && started) {
        try {
          stdout.append(new String(data.binaryValue(), StandardCharsets.UTF_8));
        } catch (IOException invalidOutput) {
          throw new IOException("Invalid Sandbox process output");
        }
      }
      if (event.has("end")) {
        JsonNode end = event.path("end");
        JsonNode exitCode = end.path("exitCode");
        if (!started
            || !end.path("exited").asBoolean()
            || (!exitCode.isMissingNode()
                && (!exitCode.isIntegralNumber() || !exitCode.canConvertToInt()))
            || exitCode.asInt() != 0
            || !end.path("error").asText("").isEmpty()) {
          throw new IOException("Sandbox process failed");
        }
        ended = true;
      }
    }
    if (!ended) {
      throw new IOException("Sandbox process did not confirm its exit");
    }
    return stdout.toString();
  }

  private static JsonNode frame(byte[] frame) throws IOException {
    try {
      JsonNode value = FRAME_READER.readTree(frame);
      if (value != null && value.isObject()) {
        return value;
      }
    } catch (IOException invalid) {
      // JSON source snippets may contain a login token.
    }
    throw new IOException("Invalid Sandbox process response");
  }

  private HttpTransport.Request request(String path) {
    HttpTransport.Request request =
        new HttpTransport.Request(envd.resolve(path), TIMEOUT)
            .header("Authorization", "Basic dXNlcjo=")
            .header("X-Access-Token", connection.envdAccessToken())
            .header("E2B-Sandbox-Id", sandboxId)
            .header("E2B-Sandbox-Port", Integer.toString(ENVD_PORT))
            .header("Accept-Encoding", "identity");
    String traffic = connection.trafficAccessToken();
    if (traffic != null && !Java8.isBlank(traffic)) {
      request.header("E2B-Traffic-Access-Token", traffic);
    }
    return request;
  }

  private byte[] send(HttpTransport.Request request) throws IOException, InterruptedException {
    try {
      return transport()
          .send(
              request,
              (status, input) -> {
                if (status < 200 || status >= 300) {
                  throw new IOException("Sandbox data-plane HTTP " + status);
                }
                byte[] bytes = HttpTransport.readBytes(input, MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                  throw new IOException("Sandbox response exceeds its size limit");
                }
                return bytes;
              })
          .body();
    } catch (SocketTimeoutException expired) {
      throw new IOException("Sandbox data-plane request timed out");
    } catch (IOException failure) {
      if (failure.getMessage() != null && failure.getMessage().startsWith("Sandbox ")) {
        throw failure;
      }
      // Do not expose endpoint or the request's data-plane credentials in exceptions.
      throw new IOException("Sandbox data-plane request failed");
    }
  }

  private synchronized HttpTransport transport() throws IOException {
    if (closed) {
      throw new IOException("Sandbox bootstrap is closed");
    }
    if (transport == null) {
      transport = new HttpTransport();
    }
    return transport;
  }

  synchronized void close() {
    closed = true;
    if (transport != null) {
      transport.close();
      transport = null;
    }
  }

  private static URI endpoint(String value) throws IOException {
    if (value == null || Java8.isBlank(value)) {
      throw new IOException("Missing Sandbox endpoint");
    }
    try {
      URI uri = URI.create(value);
      boolean localHttp = "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
      if (uri.getHost() != null
          && ("https".equals(uri.getScheme()) || localHttp)
          && uri.getRawUserInfo() == null
          && uri.getRawQuery() == null
          && uri.getRawFragment() == null) {
        return uri.getRawPath().endsWith("/") ? uri : URI.create(uri + "/");
      }
    } catch (IllegalArgumentException invalid) {
      // Do not attach the malformed URI, which may contain credentials.
    }
    throw new IOException("Invalid Sandbox endpoint");
  }
}
