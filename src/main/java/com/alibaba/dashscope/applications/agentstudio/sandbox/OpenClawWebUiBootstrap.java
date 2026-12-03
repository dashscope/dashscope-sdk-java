package com.alibaba.dashscope.applications.agentstudio.sandbox;

import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Prepares the image's native Gateway without changing its default configuration. */
final class OpenClawWebUiBootstrap {
  static final int PORT = 18789;
  static final Set<String> MODEL_APIS =
      Collections.unmodifiableSet(
          new HashSet<>(Arrays.asList("openai-completions", "anthropic-messages")));
  private static final String DIRECTORY = "/home/user/.openclaw/sdk-web-preview";
  private static final String MODEL_KEY = DIRECTORY + "/model.key";
  private static final String TOKEN_PREFIX = "OPENCLAW_WEB_TOKEN=";
  private static final String START =
      String.join(
          "\n",
          "umask 077",
          "dir=\"$1\"",
          "patch=\"$2\"",
          "port=\"$3\"",
          "binary=/home/user/.openclaw/bin/openclaw",
          "node=/home/user/.openclaw/tools/node/bin/node",
          "pid_file=\"$dir/gateway.pid\"",
          "token_file=\"$dir/gateway.token\"",
          "export OPENCLAW_CONFIG_PATH=\"$dir/openclaw.json\"",
          "",
          "exec 9>\"$dir/start.lock\"",
          "trap 'rm -f -- \"$patch\"' EXIT",
          "flock -w 15 9",
          "health() { curl --noproxy '*' -fsS --max-time 1 \"http://127.0.0.1:$port/healthz\""
              + " >/dev/null 2>&1; }",
          "if [ -n \"$(ss -H -ltn \"sport = :$port\")\" ]; then",
          "    pid=$(cat \"$pid_file\" 2>/dev/null || true)",
          "    if [[ \"$pid\" =~ ^[1-9][0-9]*$ ]] && [ -s \"$token_file\" ] &&",
          "       grep -zFxq \"OPENCLAW_CONFIG_PATH=$OPENCLAW_CONFIG_PATH\" \"/proc/$pid/environ\""
              + " 2>/dev/null &&",
          "       health; then",
          "        printf 'OPENCLAW_WEB_TOKEN=%s\\n' \"$(cat \"$token_file\")\"",
          "    else",
          "        printf 'OPENCLAW_WEB_PORT_IN_USE\\n'",
          "    fi",
          "    exit 0",
          "fi",
          "",
          "if [ ! -s \"$token_file\" ]; then",
          "    \"$node\" -e"
              + " 'process.stdout.write(require(\"node:crypto\").randomBytes(32).toString(\"hex\"))'"
              + " > \"$token_file\"",
          "fi",
          "export OPENCLAW_GATEWAY_TOKEN=\"$(cat \"$token_file\")\"",
          "if [ ! -e \"$OPENCLAW_CONFIG_PATH\" ] && [ -f /home/user/.openclaw/openclaw.json ];"
              + " then",
          "    cp /home/user/.openclaw/openclaw.json \"$OPENCLAW_CONFIG_PATH\"",
          "fi",
          "\"$binary\" config patch --file \"$patch\" > \"$dir/setup.log\" 2>&1",
          "nohup \"$binary\" gateway run --bind lan --auth token --port \"$port\"     >"
              + " \"$dir/gateway.log\" 2>&1 </dev/null 9>&- &",
          "pid=$!",
          "trap 'kill \"$pid\" 2>/dev/null || true; rm -f -- \"$patch\"' EXIT",
          "deadline=$((SECONDS + 40))",
          "while (( SECONDS < deadline )); do",
          "    kill -0 \"$pid\" 2>/dev/null || exit 1",
          "    if health; then",
          "        printf '%s\\n' \"$pid\" > \"$pid_file\"",
          "        trap 'rm -f -- \"$patch\"' EXIT",
          "        printf 'OPENCLAW_WEB_TOKEN=%s\\n' \"$OPENCLAW_GATEWAY_TOKEN\"",
          "        exit 0",
          "    fi",
          "    sleep 0.5",
          "done",
          "exit 1",
          "");
  private static final String PREPARE =
      String.join(
          "\n",
          "umask 077",
          "install -d -m 700 \"$1\"",
          "set -C",
          ": > \"$2\"",
          "if [ \"$3\" = true ]; then : > \"$4\"; fi",
          "");
  private static final String APPROVE =
      String.join(
          "\n",
          "export OPENCLAW_CONFIG_PATH=\"$1/openclaw.json\"",
          "OPENCLAW_GATEWAY_TOKEN=$(cat \"$1/gateway.token\")",
          "export OPENCLAW_GATEWAY_TOKEN",
          "unset OPENCLAW_GATEWAY_URL",
          "exec /home/user/.openclaw/bin/openclaw devices approve \"$2\" --json",
          "");

  private OpenClawWebUiBootstrap() {}

  static String start(
      PreviewSandboxBootstrap bootstrap,
      String origin,
      boolean fresh,
      String modelUrl,
      String modelId,
      String modelKey,
      String modelApi)
      throws IOException, InterruptedException {
    String patch = DIRECTORY + "/patch-" + UUID.randomUUID() + ".json";
    boolean configureModel = fresh && !modelUrl.isEmpty();
    boolean writeModelKey = configureModel && !modelKey.isEmpty();
    bootstrap.command(
        Arrays.asList(
            "/bin/sh",
            "-ec",
            PREPARE,
            "prepare-openclaw-web",
            DIRECTORY,
            patch,
            Boolean.toString(writeModelKey),
            MODEL_KEY));
    if (writeModelKey) {
      bootstrap.putFile(MODEL_KEY, modelKey.getBytes(StandardCharsets.UTF_8));
    }
    bootstrap.putJson(
        patch, config(origin, configureModel, modelUrl, modelId, modelApi, writeModelKey));

    String output =
        bootstrap.command(
            Arrays.asList(
                "/bin/bash",
                "-ec",
                START,
                "start-openclaw-web",
                DIRECTORY,
                patch,
                Integer.toString(PORT)));
    if (Arrays.asList(output.split("\\r\\n|[\\r\\n]")).contains("OPENCLAW_WEB_PORT_IN_USE")) {
      throw new SandboxApiException(
          0,
          "WEB_UI_PORT_IN_USE",
          "OpenClaw port 18789 is in use by a Gateway this preview did not start",
          null,
          null);
    }
    return PreviewSandboxBootstrap.readToken(output, TOKEN_PREFIX);
  }

  static void approve(PreviewSandboxBootstrap bootstrap, String requestId)
      throws IOException, InterruptedException {
    if (!requestId.matches("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) {
      throw new IOException("Invalid OpenClaw pairing request ID");
    }
    bootstrap.command(
        Arrays.asList("/bin/sh", "-ec", APPROVE, "approve-openclaw-device", DIRECTORY, requestId));
  }

  private static ObjectNode config(
      String origin,
      boolean configureModel,
      String modelUrl,
      String modelId,
      String modelApi,
      boolean hasKey) {
    ObjectNode config = PlatformHttp.JSON.createObjectNode();
    ObjectNode gateway =
        config.putObject("gateway").put("mode", "local").put("bind", "lan").put("port", PORT);
    gateway.putObject("tls").put("enabled", false);
    gateway.putObject("tailscale").put("mode", "off");
    gateway
        .putObject("auth")
        .put("mode", "token")
        .put("allowTailscale", false)
        .putObject("token")
        .put("source", "env")
        .put("provider", "default")
        .put("id", "OPENCLAW_GATEWAY_TOKEN");
    gateway
        .putObject("controlUi")
        .put("enabled", true)
        .put("basePath", "")
        .put("allowInsecureAuth", false)
        .put("dangerouslyDisableDeviceAuth", false)
        .put("dangerouslyAllowHostHeaderOriginFallback", false)
        .putArray("allowedOrigins")
        .add(origin);
    if (configureModel) {
      ObjectNode provider =
          config
              .putObject("models")
              .putObject("providers")
              .putObject("bailian-qwen")
              .put("baseUrl", modelUrl)
              .put("api", modelApi.isEmpty() ? "openai-completions" : modelApi);
      provider.putArray("models").addObject().put("id", modelId).put("name", modelId);
      if (hasKey) {
        config
            .putObject("secrets")
            .putObject("providers")
            .putObject("sdkwebmodel")
            .put("source", "file")
            .put("mode", "singleValue")
            .put("path", MODEL_KEY);
        provider
            .putObject("apiKey")
            .put("source", "file")
            .put("provider", "sdkwebmodel")
            .put("id", "value");
      }
      config
          .putObject("agents")
          .putObject("defaults")
          .putObject("model")
          .put("primary", "bailian-qwen/" + modelId);
    }
    return config;
  }
}
