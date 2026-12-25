/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A mock DashScope HTTP gateway (port of Go's {@code httpRecoveryTestServer}) that performs real
 * ECDH key negotiation and AES-GCM encrypted inference, so the full SDK flow can be exercised
 * end-to-end against a local server.
 */
final class RecoveryTestServer {

  private final com.sun.net.httpserver.HttpServer server;
  private final KeyPair serverSigningKey;
  private final String serverPubKeyPem;

  private final ConcurrentHashMap<String, byte[]> sessionKeys = new ConcurrentHashMap<>();
  private final AtomicInteger keyNegotiations = new AtomicInteger();
  private volatile NegotiationHandler negotiationHandler;
  private volatile InferenceHandler inferenceHandler;
  /** Last raw request body received, for wire-format assertions. */
  private volatile byte[] lastRequestBody;

  private volatile String lastAuthorization;
  private volatile String lastRequestPath;
  /** Headers of every {@code action=inference} request received, for header assertions. */
  private final java.util.List<com.sun.net.httpserver.Headers> inferenceRequestHeaders =
      new java.util.concurrent.CopyOnWriteArrayList<>();

  interface NegotiationHandler {
    void handle(JsonElement input);
  }

  interface InferenceHandler {
    /** Fully handles the HTTP response (writes status/headers/body). Returns true if handled. */
    boolean handle(
        com.sun.net.httpserver.HttpExchange exchange,
        JsonElement inputNode,
        byte[] sessionKey,
        String sessionKeyId)
        throws IOException;
  }

  RecoveryTestServer() throws IOException {
    serverSigningKey = CryptoUtils.generateP256KeyPair();
    serverPubKeyPem =
        CryptoUtils.convertEcdsaPubKeyToPem((ECPublicKey) serverSigningKey.getPublic());
    server = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    // Use a real thread pool so one stalled request can't block others
    // (the singleflight retry test relies on a second negotiation succeeding
    // while the first is deliberately stalled).
    server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
    server.createContext(
        "/",
        exchange -> {
          try {
            handle(exchange);
          } catch (Throwable t) {
            t.printStackTrace();
            try {
              sendJson(
                  exchange, 500, "{\"message\":\"test server error: " + t.getMessage() + "\"}");
            } catch (IOException ignored) {
            }
          } finally {
            exchange.close();
          }
        });
    server.start();
  }

  String endpoint() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/services";
  }

  String serverPubKeyPem() {
    return serverPubKeyPem;
  }

  void setNegotiationHandler(NegotiationHandler h) {
    this.negotiationHandler = h;
  }

  void setInferenceHandler(InferenceHandler h) {
    this.inferenceHandler = h;
  }

  int keyNegotiationCount() {
    return keyNegotiations.get();
  }

  byte[] lastRequestBody() {
    return lastRequestBody;
  }

  String lastRequestBodyString() {
    return lastRequestBody == null ? null : new String(lastRequestBody, StandardCharsets.UTF_8);
  }

  String lastAuthorization() {
    return lastAuthorization;
  }

  String lastRequestPath() {
    return lastRequestPath;
  }

  java.util.List<com.sun.net.httpserver.Headers> inferenceRequestHeaders() {
    return inferenceRequestHeaders;
  }

  void stop() {
    server.stop(0);
  }

  @SuppressWarnings("unchecked")
  private void handle(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
    if (!"POST".equals(exchange.getRequestMethod())) {
      sendJson(exchange, 405, "{}");
      return;
    }
    byte[] body = readAll(exchange.getRequestBody());
    lastRequestBody = body;
    lastAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
    lastRequestPath = exchange.getRequestURI().getPath();
    JsonElement req = Json.readTree(body);
    JsonElement inputNode = req.getAsJsonObject().get("input");
    // Number-preserving decode, like the Go gateway's typed request: a float-encoded integer
    // (max_tokens 100.0) must not silently pass here or the tests would mask a wire-format bug.
    Map<String, Object> input = Json.toMap(inputNode);
    String action = (String) input.get("action");

    if ("inference".equals(action)) {
      com.sun.net.httpserver.Headers snapshot = new com.sun.net.httpserver.Headers();
      com.sun.net.httpserver.Headers received = exchange.getRequestHeaders();
      for (String name : received.keySet()) {
        for (String value : received.get(name)) {
          snapshot.add(name, value);
        }
      }
      inferenceRequestHeaders.add(snapshot);
    }

    if ("key_negotiation".equals(action)) {
      if (negotiationHandler != null) {
        negotiationHandler.handle(inputNode);
      }
      handleKeyNegotiation(exchange, input);
      return;
    }
    if ("inference".equals(action)) {
      String sessionKey = (String) input.get("session_key_id");
      byte[] key = sessionKeys.get(sessionKey);
      if (key == null) {
        sendJson(
            exchange,
            422,
            "{\"code\":\"SessionKeyUnavailable\",\"message\":\"unknown session key\"}");
        return;
      }
      if (inferenceHandler != null) {
        boolean handled = inferenceHandler.handle(exchange, inputNode, key, sessionKey);
        if (handled) {
          return;
        }
        return;
      }
      handleInference(exchange, input, key);
      return;
    }
    sendJson(exchange, 400, "{\"message\":\"unknown action: " + action + "\"}");
  }

  private void handleKeyNegotiation(
      com.sun.net.httpserver.HttpExchange exchange, Map<String, Object> input) throws IOException {
    String clientPubKeyPem = (String) input.get("client_public_key");
    assertNotNull(clientPubKeyPem, "client_public_key required");
    ECPublicKey clientPubKey = CryptoUtils.parseEcdsaPubKeyFromPem(clientPubKeyPem);
    byte[] clientPubKeyRaw = CryptoUtils.marshalEcdhPublicKey(clientPubKey);

    KeyPair ephemeral = CryptoUtils.generateP256KeyPair();
    ECPrivateKey ephemeralPriv = (ECPrivateKey) ephemeral.getPrivate();
    ECPublicKey ephemeralPub = (ECPublicKey) ephemeral.getPublic();
    byte[] ephemeralPubRaw = CryptoUtils.marshalEcdhPublicKey(ephemeralPub);
    byte[] sharedSecret = CryptoUtils.computeEcdhSharedSecret(ephemeralPriv, clientPubKeyRaw);
    byte[] sessionKey =
        CryptoUtils.deriveSessionKey(sharedSecret, clientPubKeyRaw, ephemeralPubRaw);
    java.util.Arrays.fill(sharedSecret, (byte) 0);

    String ephemeralPem = CryptoUtils.convertEcdsaPubKeyToPem(ephemeralPub);
    byte[] signature =
        CryptoUtils.signEcdsaPublicKey(ephemeralPub, (ECPrivateKey) serverSigningKey.getPrivate());
    String signatureB64 = Base64.getEncoder().encodeToString(signature);

    int n = keyNegotiations.incrementAndGet();
    String sessionKeyId = "key-" + n;
    sessionKeys.put(sessionKeyId, sessionKey);

    JsonObject bundle = new JsonObject();
    bundle.addProperty("server_public_key", serverPubKeyPem);
    bundle.addProperty("ephemeral_key_share", ephemeralPem);
    bundle.addProperty("signature", signatureB64);
    bundle.addProperty("tee_type", "TDX");
    JsonObject evidence = new JsonObject();
    evidence.addProperty("quote", "");
    bundle.add("evidence", evidence);

    JsonObject output = new JsonObject();
    output.addProperty("protocol_version", 1);
    output.addProperty("session_key_id", sessionKeyId);
    output.add("attestation_bundle", bundle);

    JsonObject resp = new JsonObject();
    resp.addProperty("request_id", "req-" + n);
    resp.add("output", output);
    resp.add("usage", new JsonObject());
    sendJson(exchange, 200, Json.toJsonBytes(resp));
  }

  private void handleInference(
      com.sun.net.httpserver.HttpExchange exchange, Map<String, Object> input, byte[] sessionKey)
      throws IOException {
    // Decrypt first message content to prove the key works.
    Object messagesNode = input.get("messages");
    byte[] messagesBytes = Json.toJsonBytes(messagesNode);
    JsonElement[] firstMsg =
        Json.gson()
            .fromJson(new String(messagesBytes, StandardCharsets.UTF_8), JsonElement[].class);
    String encryptedContent = firstMsg[0].getAsJsonObject().get("content").getAsString();
    String plaintext = ContentCrypto.decryptContent(encryptedContent, sessionKey);

    // Return an encrypted completion with one choice.
    String respContent = ContentCrypto.encryptContent("echo:" + plaintext, sessionKey);
    JsonObject message = new JsonObject();
    message.addProperty("role", "assistant");
    message.addProperty("content", respContent);
    JsonObject choice = new JsonObject();
    choice.addProperty("index", 0);
    choice.addProperty("finish_reason", "stop");
    choice.add("message", message);
    JsonObject output = new JsonObject();
    output.addProperty("protocol_version", 1);
    JsonArray choices = new JsonArray();
    choices.add(choice);
    output.add("choices", choices);

    JsonObject resp = new JsonObject();
    resp.addProperty("request_id", "infer-1");
    resp.add("output", output);
    resp.add("usage", new JsonObject());
    sendJson(exchange, 200, Json.toJsonBytes(resp));
  }

  /** Sends an SSE response body with the given raw lines (no trailing [DONE] by default). */
  static void sendSse(com.sun.net.httpserver.HttpExchange exchange, String sseBody)
      throws IOException {
    sendSse(exchange, 200, sseBody);
  }

  static void sendSse(com.sun.net.httpserver.HttpExchange exchange, int status, String sseBody)
      throws IOException {
    byte[] data = sseBody.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
    exchange.sendResponseHeaders(status, data.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(data);
      out.flush();
    }
  }

  /** Builds an SSE data line carrying one encrypted inference output frame. */
  String sseChunk(byte[] sessionKey, String content, String finishReason) {
    JsonObject message = new JsonObject();
    message.addProperty("role", "assistant");
    message.addProperty("content", ContentCrypto.encryptContent(content, sessionKey));
    JsonObject delta = new JsonObject();
    delta.add("delta", message);
    delta.addProperty("index", 0);
    if (finishReason != null) {
      delta.addProperty("finish_reason", finishReason);
    }
    JsonObject output = new JsonObject();
    output.addProperty("protocol_version", 1);
    JsonArray choices = new JsonArray();
    choices.add(delta);
    output.add("choices", choices);
    JsonObject frame = new JsonObject();
    frame.addProperty("request_id", "sse-1");
    frame.add("output", output);
    frame.add("usage", new JsonObject());
    return "data: " + new String(Json.toJsonBytes(frame), StandardCharsets.UTF_8) + "\n\n";
  }

  static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, byte[] body)
      throws IOException {
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, body.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(body);
    }
  }

  static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String json)
      throws IOException {
    sendJson(exchange, status, json.getBytes(StandardCharsets.UTF_8));
  }

  private static byte[] readAll(java.io.InputStream in) throws IOException {
    java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
    byte[] chunk = new byte[8192];
    int n;
    while ((n = in.read(chunk)) != -1) {
      buf.write(chunk, 0, n);
    }
    return buf.toByteArray();
  }
}
