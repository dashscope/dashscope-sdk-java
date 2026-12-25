// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples;

import com.alibaba.dashscope.legacy_2x.decision.DecisionModelParam;
import com.alibaba.dashscope.transport.EncryptionUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import okhttp3.HttpUrl;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.jetbrains.annotations.NotNull;

/**
 * Canned DashScope backend for the examples dry-run. Routes every endpoint the examples touch
 * (HTTP, SSE and both WebSocket protocols) to minimal success responses cribbed from the SDK's own
 * mock tests.
 */
public final class DryRunDispatcher extends Dispatcher {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String JSON = "application/json";
  private static final String SSE = "text/event-stream";
  /** Sample rate the TTS examples synthesize at; only used to size the mocked WAV container. */
  private static final int TTS_SAMPLE_RATE = 24000;
  /** Must match the content SandboxTemplateFiles uploads, so its download check is meaningful. */
  private static final byte[] TEMPLATE_FILE_CONTENT = "模板文件干跑内容。".getBytes(StandardCharsets.UTF_8);

  private static final String SANDBOX_INSTANCE_JSON =
      "{\"sandboxID\":\"sbx-sandbox-dry\",\"templateID\":\"tpl-sandbox-dry\",\"state\":\"running\"}";

  private final MockWebServer server;
  private final KeyPair encryptionKeyPair;
  private final String basicScenario;
  private int basicPolls;
  private int voiceQueries;

  public DryRunDispatcher(MockWebServer server) {
    this(server, null);
  }

  DryRunDispatcher(MockWebServer server, String basicScenario) {
    this.server = server;
    this.basicScenario = basicScenario;
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      this.encryptionKeyPair = generator.generateKeyPair();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  @Override
  public @NotNull MockResponse dispatch(@NotNull RecordedRequest request) {
    String path = request.getPath() == null ? "/" : request.getPath();
    String method = request.getMethod();
    String body = request.getBody().clone().readUtf8();
    try {
      return route(method, path, request, body);
    } catch (Exception e) {
      return json(500, "{\"code\":\"DryRunError\",\"message\":\"" + e.getMessage() + "\"}");
    }
  }

  private MockResponse route(String method, String path, RecordedRequest request, String body)
      throws Exception {
    if (basicScenario != null) {
      return basicAudio(method, path, body);
    }
    // WebSocket endpoints.
    if (path.startsWith("/api-ws/v1/inference")) {
      return MockWs.upgrade(new MockWs.TaskSocket());
    }
    if (path.startsWith("/api-ws/v1/live")) {
      return MockWs.upgrade(new MockWs.LiveSocket());
    }
    if (path.startsWith("/api-ws/v1/realtime")) {
      HttpUrl url = request.getRequestUrl();
      return MockWs.upgrade(
          new MockWs.RealtimeSocket(url == null ? null : url.queryParameter("model")));
    }
    if (path.startsWith("/api/v1/agentstudio/sandbox/")) {
      return sandbox(method, path.substring("/api/v1/agentstudio/sandbox".length()), body);
    }
    if (path.startsWith("/api/v1/agentstudio/agent-runtime/")) {
      return sandboxAgent(
          method, path.substring("/api/v1/agentstudio/agent-runtime".length()), body);
    }
    if (path.startsWith("/api/v1/agentstudio/files")) {
      return sandboxFiles(
          method, path.substring("/api/v1/agentstudio/files".length()), request, body);
    }
    // AgentStudio (2.x shared service) lives under its own base URL.
    if (path.startsWith("/api/v1/agentstudio/")) {
      return agentStudio(method, path.substring("/api/v1/agentstudio/".length()));
    }
    // OSS policy + upload for local-file multimodal inputs.
    if (path.startsWith("/uploads")) {
      return json(
          200,
          "{\"data\":{\"upload_host\":\""
              + server.url("/oss/")
              + "\",\"oss_access_key_id\":\"ak\",\"signature\":\"sig\",\"policy\":\"pol\","
              + "\"upload_dir\":\"dir/mm\",\"x_oss_object_acl\":\"private\","
              + "\"x_oss_forbid_overwrite\":\"true\"}}");
    }
    if (path.startsWith("/oss")) {
      return new MockResponse().setResponseCode(200);
    }
    // J7 encryption channel: serve the RSA public key the SDK wraps its per-request AES key with.
    if (path.equals("/public-keys/latest")) {
      String publicKey =
          Base64.getEncoder().encodeToString(encryptionKeyPair.getPublic().getEncoded());
      return json(
          200,
          "{\"request_id\":\"key-dry\",\"data\":{\"public_key\":\""
              + publicKey
              + "\",\"public_key_id\":\"key-dry\"}}");
    }
    // HappyOyster world-model Open API: numeric envelope, per-mode slug.
    if (path.startsWith("/api/v2/apps/happyoyster-1.0-")) {
      return happyOyster(method, path);
    }
    switch (path) {
      case "/services/aigc/text-generation/generation":
        if (request.getHeader("X-DashScope-EncryptionKey") != null) {
          return encryptedChat(request, body);
        }
        return isSse(request) ? sse(chatDeltaFrames()) : json(200, CHAT_JSON);
      case "/services/aigc/multimodal-generation/generation":
        return multimodal(request, body);
      case "/services/embeddings/text-embedding/text-embedding":
        if (isAsync(request)) {
          return jobCreate("dry-task");
        }
        return json(200, embeddingsJson(body));
      case "/services/embeddings/multimodal-embedding/multimodal-embedding":
        return json(
            200,
            "{\"output\":{\"embeddings\":[{\"index\":0,\"type\":\"text\",\"embedding\":[0.1,0.2]}]},"
                + "\"usage\":{\"input_tokens\":2,\"image_count\":0},\"request_id\":\"me-1\"}");
      case "/services/rerank/text-rerank/text-rerank":
        return json(
            200,
            "{\"output\":{\"results\":[{\"index\":1,\"relevance_score\":0.9,"
                + "\"document\":{\"text\":\"doc-b\"}},{\"index\":0,\"relevance_score\":0.1,"
                + "\"document\":{\"text\":\"doc-a\"}}]},\"usage\":{\"total_tokens\":10},"
                + "\"request_id\":\"rr1\"}");
      case "/services/aigc/text2image/image-synthesis":
      case "/services/aigc/image-generation/generation":
      case "/services/aigc/video-generation/video-synthesis":
      case "/services/audio/asr/transcription":
        return jobCreate("dry-task");
      case "/services/aigc/image2video/video-synthesis":
        return jobCreate("dry-task");
      case "/services/aigc/image2image/image-synthesis":
        if (!isAsync(request)) {
          return json(
              200,
              "{\"output\":{\"image_url\":\"https://img.example/translated.jpg\"},"
                  + "\"usage\":{\"image_count\":1},\"request_id\":\"r-mt\"}");
        }
        return jobCreate("dry-task");
      case "/services/aigc/image2video/face-detect":
        return json(
            200,
            "{\"output\":{\"check_pass\":true,\"humanoid\":true},"
                + "\"usage\":{\"image_count\":1},\"request_id\":\"r-fd\"}");
      case "/chat/completions":
        return json(200, OPENAI_CHAT_JSON);
      case "/embeddings":
        return json(200, OPENAI_EMBEDDINGS_JSON);
      case "/images/generations":
        return json(200, OPENAI_IMAGE_JSON);
      case "/services/audio/tts/SpeechSynthesizer":
        return sse(ttsAudioFrames(body));
      case "/services/audio/tts/customization":
        return voiceCustomization(body);
      case "/services/audio/asr/customization":
        return json(200, "{\"output\":{\"vocabulary_id\":\"vocab-dry\"},\"request_id\":\"r1\"}");
      case "/tokenizer":
        return json(
            200,
            "{\"output\":{\"token_ids\":[2610,525,264],\"tokens\":[\"You\",\" are\",\" helpful\"]},"
                + "\"usage\":{\"input_tokens\":3},\"request_id\":\"tk1\"}");
      case "/systemone":
      case "/compatible-mode/v1/systemone":
        return json(200, DECISION_JSON);
      default:
        break;
    }
    if (path.startsWith("/apps/") && path.endsWith("/completion")) {
      return isSse(request) ? sse(appDeltaFrames()) : json(200, APP_JSON);
    }
    if (path.equals("/tasks")) {
      return json(
          200,
          "{\"output\":{\"data\":[{\"task_id\":\"dry-task\",\"task_status\":\"SUCCEEDED\"}],"
              + "\"total\":1,\"page_no\":1,\"page_size\":10},\"request_id\":\"r-list\"}");
    }
    if (path.startsWith("/tasks/")) {
      String taskId = path.substring("/tasks/".length());
      int slash = taskId.indexOf('/');
      if (slash > 0) {
        taskId = taskId.substring(0, slash);
      }
      return json(200, taskJson(taskId));
    }
    if (path.equals("/files") && "POST".equals(method)) {
      return json(
          200,
          "{\"data\":{\"uploaded_files\":[{\"file_id\":\"file-dry\",\"name\":\"dry.jsonl\","
              + "\"purpose\":\"fine-tune\",\"size\":16,\"uploaded_at\":\"2026-10-22 10:00:00\"}]},"
              + "\"request_id\":\"r1\"}");
    }
    if (path.startsWith("/files?")) {
      return json(
          200,
          "{\"data\":{\"files\":[{\"file_id\":\"file-dry\",\"purpose\":\"fine-tune\"}],"
              + "\"page_no\":1,\"page_size\":10,\"total\":1},\"request_id\":\"r2\"}");
    }
    if (path.startsWith("/files/")) {
      if ("DELETE".equals(method)) {
        return json(200, "{\"data\":{\"deleted\":true},\"request_id\":\"r4\"}");
      }
      return json(
          200,
          "{\"data\":{\"file_id\":\"file-dry\",\"name\":\"dry.jsonl\",\"size\":16,"
              + "\"upload_time\":\"2026-10-01\"},\"request_id\":\"r3\"}");
    }
    if (path.startsWith("/models/limits")) {
      return json(
          200,
          "{\"output\":{\"quotas\":[{\"model\":\"qwen3.8-max\","
              + "\"model_limit\":{\"request_limit\":600,\"request_limit_period\":60}}],"
              + "\"page_no\":1,\"page_size\":20,\"total\":1},\"request_id\":\"r-lim\"}");
    }
    if (path.startsWith("/models/permissions")) {
      return json(
          200,
          "{\"output\":{\"permissions\":[{\"model\":\"qwen3.8-max\","
              + "\"permissions\":{\"inference\":true,\"fine_tune\":false,\"deploy\":false}}],"
              + "\"page_no\":1,\"page_size\":20,\"total\":1},\"request_id\":\"r-perm\"}");
    }
    if (path.startsWith("/models")) {
      HttpUrl url = request.getRequestUrl();
      if (url != null && url.queryParameter("model") != null) {
        return json(
            200,
            "{\"output\":{\"models\":[{\"model\":\"qwen3.8-max\",\"provider\":\"Alibaba\"}]},"
                + "\"request_id\":\"r2\"}");
      }
      return json(
          200,
          "{\"output\":{\"models\":[{\"model\":\"qwen3.8-max\",\"provider\":\"Alibaba\","
              + "\"opensource\":false}],\"page_no\":1,\"page_size\":10,\"total\":1},"
              + "\"request_id\":\"r1\"}");
    }
    if (path.startsWith("/fine-tunes")) {
      if (path.equals("/fine-tunes") || path.startsWith("/fine-tunes?")) {
        return json(
            200,
            "{\"output\":{\"jobs\":[{\"job_id\":\"ft-dry\",\"status\":\"SUCCEEDED\"}],"
                + "\"page_no\":1,\"page_size\":10,\"total\":1},\"request_id\":\"r3\"}");
      }
      return json(
          200,
          "{\"output\":{\"job_id\":\"ft-dry\",\"status\":\"SUCCEEDED\",\"finetuned_output\":\"m\","
              + "\"create_time\":\"2026-10-01\"},\"request_id\":\"r2\"}");
    }
    if (path.startsWith("/deployments")) {
      if (path.equals("/deployments") || path.startsWith("/deployments?")) {
        return json(
            200,
            "{\"output\":{\"deployments\":[{\"deployed_model\":\"dep-dry\","
                + "\"status\":\"RUNNING\",\"capacity\":1}],"
                + "\"page_no\":1,\"page_size\":10,\"total\":1},\"request_id\":\"r-dep1\"}");
      }
      return json(
          200,
          "{\"output\":{\"deployed_model\":\"dep-dry\",\"status\":\"RUNNING\",\"capacity\":1,"
              + "\"ready_capacity\":1},\"request_id\":\"r-dep2\"}");
    }
    // Management plane (RAM AK/SK signed, read-only): modelstudio token pages + tokenplan offsets.
    if (path.startsWith("/modelstudio/workspaces")) {
      return json(
          200,
          "{\"success\":true,\"code\":\"200\",\"requestId\":\"r-mgmt1\","
              + "\"workspaces\":[{\"workspaceId\":\"ws-dry\",\"workspaceName\":\"dry-space\"}],"
              + "\"nextToken\":null,\"totalCount\":1}");
    }
    if (path.startsWith("/modelstudio/models")) {
      return json(
          200,
          "{\"success\":true,\"code\":\"200\",\"requestId\":\"r-mgmt2\","
              + "\"models\":[{\"model\":\"qwen3.8-max\",\"name\":\"Qwen3.8-Max\"}],"
              + "\"nextToken\":null,\"totalCount\":1}");
    }
    if (path.startsWith("/modelstudio/apikeys/")) {
      return json(
          200,
          "{\"success\":true,\"requestId\":\"r-mgmt3\",\"apiKey\":"
              + "{\"apiKeyId\":5,\"apiKeyValue\":\"sk-dry1234567890\","
              + "\"workspaceId\":\"ws-dry\"}}");
    }
    if (path.startsWith("/modelstudio/apikeys")) {
      return json(
          200,
          "{\"success\":true,\"requestId\":\"r-mgmt4\","
              + "\"apiKeys\":[{\"apiKeyId\":5,\"apiKeyValue\":\"sk-dry1234567890\","
              + "\"workspaceId\":\"ws-dry\"}],\"nextToken\":null,\"totalCount\":1}");
    }
    if (path.startsWith("/modelstudio/billing/overview")) {
      return json(
          200,
          "{\"success\":true,\"code\":\"200\",\"requestId\":\"r-mgmt5\","
              + "\"data\":{\"currency\":\"CNY\",\"totalAmount\":\"12.34\"}}");
    }
    if (path.startsWith("/tokenplan/account")) {
      return json(
          200,
          "{\"Success\":true,\"Code\":\"200\",\"RequestId\":\"r-mgmt6\","
              + "\"Data\":{\"AccountId\":\"acc-dry\",\"Name\":\"demo\"}}");
    }
    if (path.startsWith("/tokenplan/organization/members")) {
      return json(
          200,
          "{\"Success\":true,\"Code\":\"200\",\"RequestId\":\"r-mgmt7\","
              + "\"Data\":[{\"AccountId\":\"a1\",\"AccountName\":\"alice\"}],"
              + "\"PageNo\":1,\"PageSize\":20,\"Total\":1}");
    }
    if (path.startsWith("/tokenplan/subscription/seat-detail")) {
      return json(
          200,
          "{\"Success\":true,\"RequestId\":\"r-mgmt8\","
              + "\"Data\":{\"Items\":[{\"SeatId\":\"seat-dry\"}],"
              + "\"PageNo\":1,\"PageSize\":20,\"Total\":1}}");
    }
    // Milestone C: Responses / Conversations / Anthropic Messages (explicit-base paths).
    if (path.equals("/responses") && "POST".equals(method)) {
      if (MAPPER.readTree(body).path("stream").asBoolean(false)) {
        return sse(RESPONSES_SSE);
      }
      return json(200, RESPONSE_JSON);
    }
    if (path.startsWith("/responses/")) {
      if (path.endsWith("/input_items")) {
        return json(200, RESPONSE_INPUT_ITEMS_JSON);
      }
      if ("DELETE".equals(method)) {
        return json(200, "{\"id\":\"resp-dry\",\"deleted\":true}");
      }
      return json(200, RESPONSE_JSON);
    }
    if (path.equals("/conversations") && "POST".equals(method)) {
      return json(200, CONVERSATION_JSON);
    }
    if (path.startsWith("/conversations/")) {
      if (path.endsWith("/items")) {
        return json(200, CONVERSATION_ITEMS_JSON);
      }
      if (path.contains("/items/")) {
        if ("DELETE".equals(method)) {
          return json(
              200,
              "{\"id\":\"item-dry\",\"object\":\"conversation.item.deleted\",\"deleted\":true}");
        }
        return json(200, CONVERSATION_ITEM_JSON);
      }
      if ("DELETE".equals(method)) {
        return json(
            200, "{\"id\":\"conv-dry\",\"object\":\"conversation.deleted\",\"deleted\":true}");
      }
      if ("POST".equals(method)) {
        // update：回显请求 metadata，dry-run 才能验证全量替换语义。
        JsonNode req = MAPPER.readTree(body);
        String metadata = req.has("metadata") ? req.get("metadata").toString() : "{}";
        return json(
            200,
            "{\"id\":\"conv-dry\",\"object\":\"conversation\",\"created_at\":1760000000000,"
                + "\"metadata\":"
                + metadata
                + "}");
      }
      return json(200, CONVERSATION_JSON);
    }
    if (path.equals("/v1/messages") && "POST".equals(method)) {
      if (MAPPER.readTree(body).path("stream").asBoolean(false)) {
        return sse(MESSAGES_SSE);
      }
      return json(200, MESSAGE_JSON);
    }
    return json(
        404, "{\"code\":\"NotFound\",\"message\":\"dry-run has no route for " + path + "\"}");
  }

  /**
   * J7 encrypted chat roundtrip: unwrap the AES key with the mock RSA private key, verify the
   * encrypted {@code input} decrypts, then AES-encrypt the canned {@code output} back (same wire
   * shape as the SDK's EncryptionMockTest).
   */
  private MockResponse encryptedChat(RecordedRequest request, String body) throws Exception {
    JsonNode keyHeader = MAPPER.readTree(request.getHeader("X-DashScope-EncryptionKey"));
    Cipher rsa = Cipher.getInstance("RSA");
    rsa.init(Cipher.DECRYPT_MODE, encryptionKeyPair.getPrivate());
    byte[] aesBytes =
        Base64.getDecoder()
            .decode(
                new String(
                    rsa.doFinal(Base64.getDecoder().decode(keyHeader.get("encrypt_key").asText())),
                    StandardCharsets.UTF_8));
    SecretKey aesKey = new SecretKeySpec(aesBytes, "AES");
    byte[] iv = Base64.getDecoder().decode(keyHeader.get("iv").asText());
    JsonNode requestBody = MAPPER.readTree(body);
    // Roundtrip check: the encrypted input must decrypt back to the chat request JSON.
    EncryptionUtils.aesDecrypt(requestBody.get("input").asText(), aesKey, iv);
    String output =
        "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\","
            + "\"content\":\"你好\"}}]}";
    String encryptedOutput = EncryptionUtils.aesEncrypt(output, aesKey, iv);
    return json(200, "{\"request_id\":\"enc-1\",\"output\":\"" + encryptedOutput + "\"}")
        .setHeader("X-DashScope-OutputEncrypted", "true");
  }

  private synchronized MockResponse basicAudio(String method, String path, String body)
      throws Exception {
    String secret = "private transcript fixture-signature dry-run";
    if (path.startsWith("/transcript")) {
      if (basicScenario.equals("download-error")) {
        return json(403, "{\"message\":\"" + secret + "\"}");
      }
      if (basicScenario.equals("empty-transcript")) {
        return json(200, "{\"transcripts\":[]}");
      }
      return json(
          200,
          basicScenario.equals("sentences")
              ? "{\"transcripts\":[{\"sentences\":[{\"text\":\"private"
                  + " \"},{\"text\":\"transcript\"}]}]}"
              : "{\"transcripts\":[{\"text\":\"private"
                  + " transcript\",\"sentences\":[{\"text\":\"ignored\"}]}]}");
    }
    if (path.equals("/services/audio/tts/customization")) {
      String action = MAPPER.readTree(body).path("input").path("action").asText();
      if (action.equals("create_voice")) {
        return json(
            200, "{\"output\":{\"voice_id\":\"voice-dry\"},\"request_id\":\"voice-create\"}");
      }
      if (action.equals("query_voice")) {
        if (basicScenario.equals("query-error")) {
          return json(
              200,
              "{\"code\":\"InvalidParameter\",\"message\":\""
                  + secret
                  + "\",\"request_id\":\"voice-error\"}");
        }
        String status =
            basicScenario.equals("unavailable")
                ? "UNDEPLOYED"
                : ++voiceQueries == 1 ? "DEPLOYING" : "OK";
        return json(
            200,
            "{\"output\":{\"voice_id\":\"voice-dry\",\"status\":\""
                + status
                + "\",\"preview_audio\":{\"url\":\"https://example.com/?fixture-signature\"}},"
                + "\"request_id\":\"voice-query\"}");
      }
      return json(400, "{\"code\":\"UnexpectedAction\"}");
    }
    if ("POST".equals(method)) {
      if (basicScenario.equals("create-error")) {
        return json(
            400,
            "{\"code\":\"InvalidParameter\",\"message\":\""
                + secret
                + "\",\"request_id\":\"unsafe requestId fixture-signature\"}");
      }
      if (path.equals("/services/audio/asr/transcription")) return jobCreate("dry-asr");
      if (path.equals("/services/aigc/multimodal-generation/generation"))
        return jobCreate("dry-tw");
    }
    if ("GET".equals(method) && path.startsWith("/tasks/")) {
      String taskId = path.substring("/tasks/".length());
      ObjectNode root = MAPPER.createObjectNode();
      root.put("request_id", "basic-fetch");
      ObjectNode output = root.putObject("output");
      output.put("task_id", taskId);
      output.put(
          "task_status",
          ++basicPolls == 1 ? "RUNNING" : basicScenario.equals("failed") ? "FAILED" : "SUCCEEDED");
      if (taskId.equals("dry-asr")) {
        ObjectNode result = output.putArray("results").addObject();
        result.put("file_url", "https://example.com/input.wav");
        result.put(
            "subtask_status", basicScenario.equals("subtask-failed") ? "FAILED" : "SUCCEEDED");
        result.put("transcription_url", server.url("/transcript?fixture-signature").toString());
      } else {
        output.put("TaskId", taskId);
        output.put("Result", "{\"summary\":\"private transcript\"}");
        output.put("url", "https://example.com/result?fixture-signature");
      }
      root.putObject("usage").put("duration", 1.25);
      return json(200, MAPPER.writeValueAsString(root));
    }
    return json(404, "{\"code\":\"UnexpectedBasicRequest\"}");
  }

  private MockResponse multimodal(RecordedRequest request, String body) throws Exception {
    if (isAsync(request)) {
      String model = MAPPER.readTree(body).path("model").asText("");
      return jobCreate(model.startsWith("tingwu") ? "dry-tw" : "dry-task");
    }
    if (isSse(request)) {
      String model = MAPPER.readTree(body).path("model").asText("");
      if (model.contains("tts")) {
        return sse(ttsAudioFrames(body));
      }
      return sse(
          "data: {\"output\":{\"choices\":[{\"message\":{\"role\":\"assistant\","
              + "\"content\":[{\"text\":\"你\"}]}}]},\"request_id\":\"m2\"}\n\n"
              + "data: {\"output\":{\"choices\":[{\"message\":{\"content\":[{\"text\":\"你好\"}]},"
              + "\"finish_reason\":\"stop\"}]},\"usage\":{\"input_tokens\":10,\"output_tokens\":5,"
              + "\"total_tokens\":15},\"request_id\":\"m2\"}\n\n");
    }
    return json(
        200,
        "{\"output\":{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\","
            + "\"content\":[{\"text\":\"一只猫\"},{\"text\":\"在睡觉\"}]}}]},\"usage\":{\"input_tokens\":10,"
            + "\"output_tokens\":5,\"total_tokens\":15,\"image_tokens\":8},\"request_id\":\"mm-1\"}");
  }

  private MockResponse voiceCustomization(String body) throws Exception {
    String action = MAPPER.readTree(body).path("input").path("action").asText("");
    switch (action) {
      case "create_voice":
      case "query_voice":
        return json(
            200,
            "{\"output\":{\"voice_id\":\"voice-dry\",\"status\":\"OK\",\"prefix\":\"dry\"},"
                + "\"request_id\":\"r3\"}");
      case "list_voice":
        return json(
            200,
            "{\"output\":{\"voice_list\":[{\"voice_id\":\"voice-dry\",\"prefix\":\"dry\"}]},"
                + "\"request_id\":\"r2\"}");
      case "delete_voice":
      case "update_voice":
        return json(200, "{\"output\":{\"status\":\"SUCCEEDED\"},\"request_id\":\"r4\"}");
      default:
        return json(
            400, "{\"code\":\"InvalidParameter\",\"message\":\"unknown action " + action + "\"}");
    }
  }

  private MockResponse sandbox(String method, String path, String body) throws Exception {
    if ("DELETE".equals(method)) return new MockResponse().setResponseCode(204);
    if (path.equals("/images/code-interpreter-v1")) {
      return json(
          200,
          "{\"imageName\":\"code-interpreter-v1\","
              + "\"imageUrl\":\"registry.example/code-interpreter:current\"}");
    }
    if (path.equals("/v3/templates") && "POST".equals(method)) {
      JsonNode request = MAPPER.readTree(body);
      if (!"code-interpreter-v1".equals(request.path("imageName").asText())
          || !"registry.example/code-interpreter:current"
              .equals(request.path("fromImage").asText())) {
        return json(400, "{\"message\":\"expected catalog-selected image\"}");
      }
      return json(202, "{\"templateID\":\"tpl-sandbox-dry\",\"buildID\":\"build-sandbox-dry\"}");
    }
    if (path.equals("/templates/tpl-sandbox-dry/builds/build-sandbox-dry/status")) {
      return json(
          200,
          "{\"templateID\":\"tpl-sandbox-dry\",\"buildID\":\"build-sandbox-dry\",\"status\":\"ready\"}");
    }
    if (path.startsWith("/v2/templates")) {
      return json(
          200,
          "[{\"templateID\":\"tpl-sandbox-dry\",\"templateName\":\"dry-template\",\"version\":1}]");
    }
    if (path.startsWith("/v2/sandboxes")) {
      return json(200, "[" + SANDBOX_INSTANCE_JSON + "]");
    }
    if (path.equals("/sandboxes") && "POST".equals(method)) {
      JsonNode request = MAPPER.readTree(body);
      if (!"tpl-sandbox-dry".equals(request.path("templateID").asText())
          || request.path("timeout").asInt() != 600) {
        return json(400, "{\"message\":\"expected template and timeout\"}");
      }
      return json(200, SANDBOX_INSTANCE_JSON);
    }
    if (path.equals("/sandboxes/sbx-sandbox-dry/pause") && "POST".equals(method)) {
      return json(200, "{}");
    }
    if (path.equals("/sandboxes/sbx-sandbox-dry")
        || path.equals("/sandboxes/sbx-sandbox-dry/resume")) {
      return json(200, SANDBOX_INSTANCE_JSON);
    }
    return json(404, "{\"message\":\"unknown Sandbox dry-run route\"}");
  }

  /** Template-file storage: multipart upload, signed ticket flow and binary download. */
  private MockResponse sandboxFiles(
      String method, String path, RecordedRequest request, String body) throws Exception {
    if ("DELETE".equals(method)) {
      return new MockResponse().setResponseCode(204);
    }
    if (path.isEmpty() && "POST".equals(method)) {
      String contentType = request.getHeader("Content-Type");
      if (contentType != null && contentType.startsWith("multipart/form-data")) {
        if (!body.contains("sandbox_template")) {
          return json(400, "{\"message\":\"expected sandbox_template source\"}");
        }
        return json(200, "{\"id\":\"file-multipart-dry\",\"status\":\"checking\"}");
      }
      return json(
          200,
          "{\"id\":\"file-signed-dry\",\"status\":\"uploading\",\"upload_url\":\""
              + server.url("/oss/signed-put")
              + "\"}");
    }
    if (path.equals("/file-signed-dry/complete") && "POST".equals(method)) {
      return json(200, "{\"id\":\"file-signed-dry\",\"status\":\"checking\"}");
    }
    if (path.equals("/file-multipart-dry/content") || path.equals("/file-signed-dry/content")) {
      return new MockResponse()
          .setResponseCode(200)
          .setHeader("Content-Type", "application/octet-stream")
          .setBody(new Buffer().write(TEMPLATE_FILE_CONTENT));
    }
    if (path.equals("/file-multipart-dry") || path.equals("/file-signed-dry")) {
      return json(200, "{\"id\":\"" + path.substring(1) + "\",\"status\":\"available\"}");
    }
    return json(404, "{\"message\":\"unknown template-file dry-run route\"}");
  }

  private MockResponse sandboxAgent(String method, String path, String body) throws Exception {
    if (path.equals("/instances") && "POST".equals(method)) {
      JsonNode request = MAPPER.readTree(body);
      if (!"deepseek-harness".equals(request.path("image_name").asText())
          || !"dry-model-key".equals(request.at("/model_config/api_key").asText())
          || !"https://model.example/v1".equals(request.at("/model_config/base_url").asText())) {
        return json(400, "{\"message\":\"expected independent model configuration\"}");
      }
      return json(
          202, "{\"data\":{\"instance_id\":\"ai-sandbox-dry\",\"operation_id\":\"op-start-dry\"}}");
    }
    if (path.startsWith("/operations/")) {
      return json(
          200,
          "{\"data\":{\"operation_id\":\""
              + path.substring("/operations/".length())
              + "\",\"status\":\"SUCCEEDED\"}}");
    }
    if (path.equals("/instances/ai-sandbox-dry") && "DELETE".equals(method)) {
      return json(202, "{\"data\":{\"operation_id\":\"op-release-dry\"}}");
    }
    if (path.equals("/instances/ai-sandbox-dry")) {
      return json(
          200,
          "{\"data\":{\"instance_id\":\"ai-sandbox-dry\",\"state\":\"READY\","
              + "\"default_session_id\":\"as-sandbox-dry\",\"template_id\":\"tpl-agent-dry\"}}");
    }
    if (path.equals("/sessions/as-sandbox-dry/turns") && "POST".equals(method)) {
      if (!"只计算7乘8并返回结果。".equals(MAPPER.readTree(body).at("/input/0/text").asText())) {
        return json(400, "{\"message\":\"expected Chinese question\"}");
      }
      return json(202, "{\"data\":{\"turn_id\":\"ar-sandbox-dry\"}}");
    }
    if (path.equals("/turns/ar-sandbox-dry")) {
      return json(
          200,
          "{\"data\":{\"turn_id\":\"ar-sandbox-dry\",\"status\":\"SUCCEEDED\","
              + "\"output\":[{\"type\":\"text\",\"text\":\"56\"}]}}");
    }
    if (path.equals("/template-config")) {
      return json(
          200,
          "{\"data\":{\"images\":[{\"name\":\"deepseek-harness\","
              + "\"image_url\":\"registry.example/deepseek-harness:current\","
              + "\"harness_type\":\"dsh\"}],"
              + "\"resource_configs\":[{\"cpu\":1,\"memory_mib\":2048}],"
              + "\"default_compute\":{\"cpu\":1,\"memory_mib\":2048}}}");
    }
    if (path.startsWith("/instances?")) {
      if (path.contains("cursor=")) {
        return json(200, "{\"data\":{\"items\":[],\"next_cursor\":null}}");
      }
      return json(
          200,
          "{\"data\":{\"items\":[{\"instance_id\":\"ai-sandbox-dry\",\"state\":\"READY\"}],"
              + "\"next_cursor\":\"cursor-2\"}}");
    }
    if (path.startsWith("/instances/ai-sandbox-dry/sessions?")) {
      return json(
          200,
          "{\"data\":{\"items\":[{\"session_id\":\"as-sandbox-dry\","
              + "\"instance_id\":\"ai-sandbox-dry\",\"state\":\"ACTIVE\"}]}}");
    }
    if (path.startsWith("/sessions/as-sandbox-dry/turns?") && "GET".equals(method)) {
      return json(
          200,
          "{\"data\":{\"items\":[{\"turn_id\":\"ar-sandbox-dry\","
              + "\"session_id\":\"as-sandbox-dry\",\"instance_id\":\"ai-sandbox-dry\","
              + "\"status\":\"SUCCEEDED\"}]}}");
    }
    return json(404, "{\"message\":\"unknown Agent dry-run route\"}");
  }

  private MockResponse agentStudio(String method, String resource) {
    if (resource.equals("dynamic_workflows")
        || resource.startsWith("dynamic_workflows/")
        || resource.startsWith("dynamic_workflows?")) {
      ObjectNode workflow = MAPPER.createObjectNode();
      workflow.put("id", "wf-dry");
      workflow.put("type", "dynamic_workflow");
      workflow.put("name", "echo-workflow");
      workflow.put("version", 1);
      workflow.put("status", "published");
      workflow.put("archived", resource.endsWith("/archive"));
      workflow.put("script", "return {value:args.value};");
      workflow.putObject("input_schema");
      workflow.put("request_id", "r-w1");
      if ("GET".equals(method)
          && (resource.matches("dynamic_workflows(?:\\?.*)?")
              || resource.matches("dynamic_workflows/[^/]+/versions(?:\\?.*)?"))) {
        ObjectNode page = MAPPER.createObjectNode();
        page.putArray("data").add(workflow);
        page.putNull("next_page");
        page.put("request_id", "r-w2");
        return json(200, page.toString());
      }
      return json(200, workflow.toString());
    }
    if (resource.matches("agents/[^/]+/archive") && "POST".equals(method)) {
      return json(
          200,
          "{\"id\":\"agent-dry\",\"archived_at\":\"2026-01-01T00:00:00Z\",\"request_id\":\"r-a2\"}");
    }
    if (resource.equals("environments") && "POST".equals(method)) {
      return json(
          200,
          "{\"id\":\"env-dry\",\"type\":\"environment\",\"name\":\"quickstart-env\","
              + "\"request_id\":\"r-e1\"}");
    }
    if (resource.equals("agents") && "POST".equals(method)) {
      return json(
          200,
          "{\"id\":\"agent-dry\",\"type\":\"agent\",\"name\":\"quickstart-agent\","
              + "\"request_id\":\"r-a1\"}");
    }
    if (resource.equals("sessions") && "POST".equals(method)) {
      return json(200, "{\"id\":\"sess-dry\",\"type\":\"session\",\"request_id\":\"r-s1\"}");
    }
    if (resource.matches("sessions/[^/]+/events") && "POST".equals(method)) {
      return json(200, "{\"id\":\"evt-dry\",\"request_id\":\"r-s2\"}");
    }
    if (resource.matches("sessions/[^/]+/events/stream.*")) {
      return sse(
          "data: {\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"text\","
              + "\"text\":\"西湖的断桥其实不断。\"}]}\n\n"
              + "data: {\"type\":\"session_status\",\"content\":[{\"type\":\"data\","
              + "\"data\":{\"session_status\":\"idle\"}}]}\n\n");
    }
    if (resource.matches("sessions/[^/]+/archive")) {
      return json(200, "{\"id\":\"sess-dry\",\"request_id\":\"r-s3\"}");
    }
    if (resource.equals("deployments") && "POST".equals(method)) {
      return json(
          200,
          "{\"id\":\"dep-dry\",\"name\":\"daily-summary\",\"status\":\"READY\",\"requestId\":\"r-d1\"}");
    }
    if (resource.matches("deployments/[^/]+/run")) {
      return json(
          200,
          "{\"id\":\"run-dry\",\"status\":\"RUNNING\",\"trigger_source\":\"manual\","
              + "\"requestId\":\"r-d2\"}");
    }
    if (resource.matches("deployments/[^/]+/runs.*")) {
      return json(
          200,
          "{\"data\":[{\"id\":\"run-dry\",\"status\":\"SUCCEEDED\",\"trigger_source\":\"manual\"}],"
              + "\"next_page\":null,\"requestId\":\"r-d3\"}");
    }
    if (resource.equals("memory_stores") && "POST".equals(method)) {
      return json(
          200,
          "{\"id\":\"memstore-dry\",\"type\":\"memory_store\",\"name\":\"demo-preferences\","
              + "\"request_id\":\"r-m1\"}");
    }
    if (resource.matches("memory_stores/[^/]+/memories") && "POST".equals(method)) {
      return json(
          200,
          "{\"id\":\"mem-dry\",\"type\":\"memory\",\"memory_store_id\":\"memstore-dry\","
              + "\"path\":\"/formatting_standards.md\",\"content_sha256\":\"sha-dry-1\","
              + "\"content_size_bytes\":31,\"request_id\":\"r-m2\"}");
    }
    if (resource.matches("memory_stores/[^/]+/memories/[^/]+") && "POST".equals(method)) {
      return json(
          200,
          "{\"id\":\"mem-dry\",\"type\":\"memory\",\"memory_store_id\":\"memstore-dry\","
              + "\"path\":\"/formatting_standards.md\",\"content_sha256\":\"sha-dry-2\","
              + "\"content_size_bytes\":47,\"request_id\":\"r-m4\"}");
    }
    if (resource.matches("memory_stores/[^/]+/memories/[^/]+") && "GET".equals(method)) {
      return json(
          200,
          "{\"id\":\"mem-dry\",\"type\":\"memory\",\"memory_store_id\":\"memstore-dry\","
              + "\"path\":\"/formatting_standards.md\","
              + "\"content\":\"All reports use GAAP formatting.\",\"content_sha256\":\"sha-dry-1\","
              + "\"content_size_bytes\":31,\"request_id\":\"r-m9\"}");
    }
    if (resource.matches("memory_stores/[^/]+/memories/[^/]+") && "DELETE".equals(method)) {
      return json(200, "{\"id\":\"mem-dry\",\"type\":\"memory_deleted\",\"request_id\":\"r-m10\"}");
    }
    if (resource.matches("memory_stores/[^/]+/memories.*") && "GET".equals(method)) {
      return json(
          200,
          "{\"data\":[{\"id\":\"mem-dry\",\"type\":\"memory\","
              + "\"path\":\"/formatting_standards.md\","
              + "\"content\":\"All reports use GAAP formatting.\",\"content_sha256\":\"sha-dry-1\","
              + "\"content_size_bytes\":31}],\"next_page\":null,\"prefixes\":[],"
              + "\"request_id\":\"r-m3\"}");
    }
    if (resource.matches("memory_stores/[^/]+/memory_versions/[^/]+/redact")
        && "POST".equals(method)) {
      return json(
          200,
          "{\"id\":\"memver-dry\",\"type\":\"memory_version\",\"operation\":\"modified\","
              + "\"redacted_at\":\"2026-01-01T00:00:00Z\",\"request_id\":\"r-m6\"}");
    }
    if (resource.matches("memory_stores/[^/]+/memory_versions/[^/]+") && "GET".equals(method)) {
      return json(
          200,
          "{\"id\":\"memver-dry\",\"type\":\"memory_version\","
              + "\"memory_store_id\":\"memstore-dry\",\"memory_id\":\"mem-dry\","
              + "\"operation\":\"modified\",\"path\":\"/formatting_standards.md\","
              + "\"request_id\":\"r-m11\"}");
    }
    if (resource.matches("memory_stores/[^/]+/memory_versions.*") && "GET".equals(method)) {
      return json(
          200,
          "{\"data\":[{\"id\":\"memver-dry\",\"type\":\"memory_version\","
              + "\"operation\":\"modified\",\"path\":\"/formatting_standards.md\"}],"
              + "\"next_page\":null,\"request_id\":\"r-m5\"}");
    }
    if (resource.matches("memory_stores/[^/]+") && "DELETE".equals(method)) {
      return json(
          200,
          "{\"id\":\"memstore-dry\",\"type\":\"memory_store_deleted\",\"request_id\":\"r-m8\"}");
    }
    if (resource.matches("memory_stores/[^/]+") && "GET".equals(method)) {
      return json(
          200,
          "{\"id\":\"memstore-dry\",\"type\":\"memory_store\",\"name\":\"demo-preferences\","
              + "\"request_id\":\"r-m12\"}");
    }
    if (resource.matches("memory_stores.*") && "GET".equals(method)) {
      return json(
          200,
          "{\"data\":[{\"id\":\"memstore-dry\",\"type\":\"memory_store\","
              + "\"name\":\"demo-preferences\"}],\"next_page\":null,\"request_id\":\"r-m7\"}");
    }
    return json(
        404, "{\"code\":\"NotFound\",\"message\":\"dry-run agentstudio: " + resource + "\"}");
  }

  private static MockResponse jobCreate(String taskId) {
    return json(
        200,
        "{\"output\":{\"task_id\":\""
            + taskId
            + "\",\"task_status\":\"PENDING\"},"
            + "\"request_id\":\"r-submit\"}");
  }

  private static String taskJson(String taskId) {
    if ("dry-tw".equals(taskId)) {
      return "{\"output\":{\"task_id\":\"dry-tw\",\"task_status\":\"SUCCEEDED\",\"TaskId\":\"dry-tw\","
                 + "\"Result\":\"{\\\"summary\\\":\\\"ok\\\"}\"},\"request_id\":\"r-fetch\"}";
    }
    return "{\"output\":{\"task_id\":\""
        + taskId
        + "\",\"task_status\":\"SUCCEEDED\","
        + "\"results\":[{\"url\":\"https://img.example/1.png\"},{\"url\":\"https://img.example/2.png\"}],"
        + "\"video_url\":\"https://vid.example/1.mp4\",\"url\":\"https://files.example/result.txt\"},"
        + "\"usage\":{\"input_tokens\":10},\"request_id\":\"r-fetch\"}";
  }

  private static String embeddingsJson(String body) throws Exception {
    JsonNode texts = MAPPER.readTree(body).path("input").path("texts");
    int count = texts.isArray() ? texts.size() : 1;
    ObjectNode root = MAPPER.createObjectNode();
    ArrayNode embeddings = root.putObject("output").putArray("embeddings");
    for (int i = 0; i < count; i++) {
      ObjectNode item = embeddings.addObject();
      item.put("text_index", i);
      item.putArray("embedding").add(0.1).add(0.2).add(0.3);
    }
    root.putObject("usage").put("input_tokens", count).put("total_tokens", count);
    root.put("request_id", "e1");
    return MAPPER.writeValueAsString(root);
  }

  private static boolean isSse(RecordedRequest request) {
    String header = request.getHeader("X-DashScope-SSE");
    return "enable".equalsIgnoreCase(header == null ? "" : header);
  }

  private static boolean isAsync(RecordedRequest request) {
    String header = request.getHeader("X-DashScope-Async");
    return "enable".equalsIgnoreCase(header == null ? "" : header);
  }

  private MockResponse happyOyster(String method, String path) {
    int open = path.indexOf("/openapi/v1");
    String mode = path.substring("/api/v2/apps/happyoyster-1.0-".length(), open);
    String resource = path.substring(open + "/openapi/v1".length());
    String route = resource.contains("?") ? resource.substring(0, resource.indexOf('?')) : resource;
    int modeNum = mode.equals("adventure") ? 1 : mode.equals("directing") ? 2 : 3;
    String version =
        mode.equals("adventure") ? "wanderV2" : mode.equals("directing") ? "storyV2" : "actingV2";
    String data;
    switch (route) {
      case "/worlds":
        if ("GET".equals(method)) {
          data =
              "{\"items\":[{\"encryptedWorldId\":\"enc-dry\",\"name\":\"Dry World\","
                  + "\"status\":\"ready\",\"mode\":"
                  + modeNum
                  + ",\"createdAt\":\"2026-12-15T00:00:00Z\"}],"
                  + "\"pagination\":{\"page\":1,\"pageSize\":20,\"total\":1,\"hasMore\":false}}";
        } else {
          data = "{\"encryptedWorldId\":\"enc-dry\",\"status\":\"generating\",\"firstFrame\":null}";
        }
        break;
      case "/worlds/build-status":
        data =
            "{\"encryptedWorldId\":\"enc-dry\",\"status\":\"ready\","
                + "\"firstFrame\":\"https://example.com/f.png\",\"name\":\"Dry World\",\"mode\":"
                + modeNum
                + "}";
        break;
      case "/worlds/get-travel-credential":
        data = "{\"ticket\":\"tk-dry\",\"expiresIn\":1800,\"encryptedWorldId\":\"enc-dry\"}";
        break;
      case "/worlds/detail":
        data =
            "{\"encryptedWorldId\":\"enc-dry\",\"name\":\"Dry World\",\"status\":\"ready\","
                + "\"mode\":"
                + modeNum
                + ",\"creationModel\":\"simple\",\"resolution\":\"480p\"}";
        break;
      case "/worlds/delete":
        data = "{\"encryptedWorldId\":\"enc-dry\",\"deleted\":true}";
        break;
      case "/travels/enter-travel":
        data =
            "{\"encryptedTravelId\":\"trvl-dry\",\"encryptedWorldId\":\"enc-dry\",\"mode\":"
                + modeNum
                + ",\"creationModel\":\"simple\",\"playUrl\":null,"
                + "\"firstFrame\":\"https://example.com/f.png\",\"rtcConfig\":null,\"version\":\""
                + version
                + "\",\"aspectRatio\":"
                + (modeNum == 3 ? "\"9:16\"" : "null")
                + ",\"noStreamAutoEndTimeoutSec\":30,\"maxExperienceTimeSec\":"
                + (modeNum == 1 ? "60" : "null")
                + "}";
        break;
      case "/travels/status":
        data =
            "{\"encryptedTravelId\":\"trvl-dry\",\"status\":\"running\","
                + "\"rtcStatus\":\"connected\",\"updateTime\":\"2026-12-15T00:00:00Z\","
                + "\"characterActions\":[],\"environmentActions\":[]}";
        break;
      case "/travels/end":
        data =
            "{\"encryptedTravelId\":\"trvl-dry\",\"status\":\"completed\",\"errorCode\":null,"
                + "\"errorMessage\":null,\"endedAt\":\"2026-12-15T00:01:00Z\",\"durationSec\":60}";
        break;
      case "/travels":
        data =
            "{\"items\":[{\"encryptedTravelId\":\"trvl-dry\",\"status\":\"completed\",\"mode\":"
                + modeNum
                + ",\"encryptedWorldId\":\"enc-dry\",\"durationSec\":60,"
                + "\"createdAt\":\"2026-12-15T00:00:00Z\",\"endedAt\":\"2026-12-15T00:01:00Z\"}],"
                + "\"pagination\":{\"page\":1,\"pageSize\":20,\"total\":1,\"hasMore\":false}}";
        break;
      case "/travels/artifacts":
        data =
            "{\"encryptedTravelId\":\"trvl-dry\",\"composeStatus\":\"ready\","
                + "\"video\":{\"original\":{\"url\":\"https://example.com/v.mp4\","
                + "\"status\":\"ready\",\"resolution\":\"480p\",\"durationSec\":60}}}";
        break;
      case "/travels/pause":
        data = "{\"encryptedTravelId\":\"trvl-dry\",\"status\":\"paused\"}";
        break;
      case "/travels/resume":
      case "/travels/rewind":
        data =
            "{\"encryptedTravelId\":\"trvl-dry\",\"status\":\"running\","
                + "\"resumedAtSec\":84.0,\"actualRewindToSec\":84.0}";
        break;
      case "/travels/instruct":
        data =
            "{\"encryptedTravelId\":\"trvl-dry\",\"content\":\"dry instruction\","
                + "\"accepted\":true}";
        break;
      case "/travels/update-script":
        data = "{\"encryptedTravelId\":\"trvl-dry\",\"accepted\":true,\"turnCount\":45}";
        break;
      default:
        return json(
            404,
            "{\"code\":404000,\"message\":\"unknown dry-run route " + route + "\",\"data\":null}");
    }
    return json(200, "{\"code\":0,\"message\":null,\"data\":" + data + "}");
  }

  private static MockResponse json(int code, String body) {
    return new MockResponse().setResponseCode(code).setHeader("Content-Type", JSON).setBody(body);
  }

  private static MockResponse sse(String frames) {
    return new MockResponse().setResponseCode(200).setHeader("Content-Type", SSE).setBody(frames);
  }

  private static String chatDeltaFrames() {
    return "data:"
               + " {\"output\":{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"你\"}}]},\"request_id\":\"s1\"}\n\n"
               + "data:"
               + " {\"output\":{\"choices\":[{\"message\":{\"content\":\"你好\"},\"finish_reason\":\"stop\"}]},\"usage\":{\"input_tokens\":1,\"output_tokens\":2,\"total_tokens\":3},\"request_id\":\"s1\"}\n\n";
  }

  private static String appDeltaFrames() {
    return "data: {\"output\":{\"text\":\"你\",\"session_id\":\"s1\"},\"request_id\":\"rs1\"}\n\n"
               + "data:"
               + " {\"output\":{\"text\":\"你好\",\"finish_reason\":\"stop\"},\"usage\":{\"input_tokens\":1,\"output_tokens\":2,\"total_tokens\":3},\"request_id\":\"rs1\"}\n\n";
  }

  /**
   * TTS frames honoring the requested {@code input.format}: {@code wav} yields one RIFF/WAVE
   * container, anything else yields raw PCM chunks. The mock has to be format-aware for the dry-run
   * to mean anything here: an example that asks for a container yet treats the payload as raw PCM
   * (or the reverse) then fails against the mock, not only against the real gateway.
   */
  private static String ttsAudioFrames(String body) throws Exception {
    String format = MAPPER.readTree(body).path("input").path("format").asText("");
    if ("wav".equalsIgnoreCase(format)) {
      String container =
          java.util.Base64.getEncoder().encodeToString(MockWs.wavFileBytes(TTS_SAMPLE_RATE));
      return "data: {\"output\":{\"audio\":\""
          + container
          + "\",\"finish_reason\":\"stop\"},\"usage\":{\"input_tokens\":2},\"request_id\":\"tts-dry\"}\n\n"
          + "data: [DONE]\n\n";
    }
    String chunk1 = java.util.Base64.getEncoder().encodeToString(MockWs.pcmChunk(2400));
    String chunk2 = java.util.Base64.getEncoder().encodeToString(MockWs.pcmChunk(2400));
    return "data: {\"output\":{\"audio\":\""
        + chunk1
        + "\"}}\n\n"
        + "data: {\"output\":{\"audio\":\""
        + chunk2
        + "\",\"finish_reason\":\"stop\"},\"usage\":{\"input_tokens\":2},\"request_id\":\"tts-dry\"}\n\n"
        + "data: [DONE]\n\n";
  }

  private static final String CHAT_JSON =
      "{\"output\":{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\","
          + "\"content\":\"你好\"}}]},\"usage\":{\"input_tokens\":10,\"output_tokens\":5,"
          + "\"total_tokens\":15},\"request_id\":\"req-abc\"}";

  private static final String OPENAI_CHAT_JSON =
      "{\"id\":\"chatcmpl-dry\",\"object\":\"chat.completion\",\"created\":1700000000,"
          + "\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,"
          + "\"message\":{\"role\":\"assistant\",\"content\":\"你好\"},\"finish_reason\":\"stop\"}],"
          + "\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}";

  private static final String OPENAI_EMBEDDINGS_JSON =
      "{\"data\":[{\"embedding\":[0.1,0.2],\"index\":0,\"object\":\"embedding\"}],"
          + "\"model\":\"text-embedding-v4\",\"object\":\"list\","
          + "\"usage\":{\"total_tokens\":8},\"id\":\"emb-dry\"}";

  private static final String OPENAI_IMAGE_JSON =
      "{\"created\":1700000000,\"data\":[{\"url\":\"https://img.example/openai-dry.png\"}],"
          + "\"usage\":{\"image_count\":1,\"width\":1024,\"height\":1024}}";

  private static final String APP_JSON =
      "{\"output\":{\"text\":\"答案\",\"finish_reason\":\"stop\",\"session_id\":\"sess-1\"},"
          + "\"usage\":{\"input_tokens\":10,\"output_tokens\":5,\"total_tokens\":15},"
          + "\"request_id\":\"req-app-1\"}";

  private static final String DECISION_JSON =
      "{\"model\":\""
          + DecisionModelParam.Models.DECISION_MODEL
          + "\",\"answers\":{"
          + "\"department\":{\"type\":\"choice\",\"choice\":\"technical\",\"confidence\":0.87,"
          + "\"probabilities\":{\"billing\":0.13,\"technical\":0.87}},"
          + "\"escalate\":{\"type\":\"noul\",\"noul\":0.05},"
          + "\"severity\":{\"type\":\"score\",\"score\":1.43,\"confidence\":0.62,"
          + "\"probabilities\":{\"0\":0.1,\"1\":0.6,\"2\":0.3},"
          + "\"legend\":{\"0\":\"low\",\"1\":\"mid\",\"2\":\"high\"}}},"
          + "\"usage\":{\"input_tokens\":128},\"latency_ms\":35.2,\"request_id\":\"req-dec-1\"}";

  private static final String RESPONSE_JSON =
      "{\"id\":\"resp-dry\",\"object\":\"response\",\"created_at\":1760000000,"
          + "\"status\":\"completed\",\"model\":\"qwen-plus\",\"output\":["
          + "{\"type\":\"function_call\",\"id\":\"fc-dry\",\"call_id\":\"call-dry\","
          + "\"name\":\"get_weather\",\"arguments\":\"{\\\"city\\\":\\\"Hangzhou\\\"}\"},"
          + "{\"type\":\"message\",\"id\":\"msg-dry\",\"role\":\"assistant\",\"status\":\"completed\",\"content\":[{\"type\":\"output_text\",\"text\":\"Sunny,"
          + " 25C in Hangzhou.\"}]}],\"usage\":{\"input_tokens\":10,\"output_tokens\":7}}";
  private static final String RESPONSES_SSE =
      "data:"
          + " {\"type\":\"response.created\",\"sequence_number\":0,\"response\":{\"id\":\"resp-dry\",\"status\":\"in_progress\"}}\n\n"
          + "data:"
          + " {\"type\":\"response.output_text.delta\",\"sequence_number\":1,\"delta\":\"你好\"}\n\n"
          + "data:"
          + " {\"type\":\"response.output_text.delta\",\"sequence_number\":2,\"delta\":\"世界\"}\n\n"
          + "data:"
          + " {\"type\":\"response.completed\",\"sequence_number\":3,\"response\":{\"id\":\"resp-dry\",\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"你好世界\"}]}]}}\n\n";
  private static final String RESPONSE_INPUT_ITEMS_JSON =
      "{\"object\":\"list\",\"id\":\"resp-dry\",\"model\":\"qwen-plus\",\"created_at\":1760000000000,"
          + "\"data\":[{\"id\":\"msg-dry\",\"type\":\"message\",\"role\":\"user\","
          + "\"content\":[{\"type\":\"input_text\",\"text\":\"hi\"}]}],"
          + "\"first_id\":\"msg-dry\",\"last_id\":\"msg-dry\",\"has_more\":false}";
  private static final String CONVERSATION_JSON =
      "{\"id\":\"conv-dry\",\"object\":\"conversation\",\"created_at\":1760000000000,"
          + "\"metadata\":{\"topic\":\"weather\"}}";
  private static final String CONVERSATION_ITEM_JSON =
      "{\"id\":\"item-dry\",\"type\":\"message\",\"role\":\"user\",\"status\":\"completed\","
          + "\"content\":\"Remember: my favorite city is Hangzhou.\"}";
  private static final String CONVERSATION_ITEMS_JSON =
      "{\"object\":\"list\",\"data\":[{\"id\":\"item-dry\",\"type\":\"message\",\"role\":\"user\","
          + "\"status\":\"completed\",\"content\":\"Remember: my favorite city is Hangzhou.\"}],"
          + "\"first_id\":\"item-dry\",\"last_id\":\"item-dry\",\"has_more\":false}";
  private static final String MESSAGE_JSON =
      "{\"id\":\"msg-dry\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"qwen-plus\","
          + "\"content\":[{\"type\":\"text\",\"text\":\"Hello!\"}],\"stop_reason\":\"end_turn\","
          + "\"usage\":{\"input_tokens\":10,\"output_tokens\":7}}";
  private static final String MESSAGES_SSE =
      "data:"
          + " {\"type\":\"message_start\",\"message\":{\"id\":\"msg-dry\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"qwen-plus\",\"content\":[],\"usage\":{\"input_tokens\":10}}}\n\n"
          + "data:"
          + " {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n"
          + "data:"
          + " {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hello\"}}\n\n"
          + "data:"
          + " {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\""
          + " world\"}}\n\n"
          + "data: {\"type\":\"content_block_stop\",\"index\":0}\n\n"
          + "data:"
          + " {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":7}}\n\n"
          + "data: {\"type\":\"message_stop\"}\n\n";
}
