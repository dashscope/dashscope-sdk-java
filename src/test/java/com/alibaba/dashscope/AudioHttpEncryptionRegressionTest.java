// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.PublicErrorCode;
import com.alibaba.dashscope.transport.EncryptionUtils;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.audio.TtsSynthesisResult;
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.BufferedSource;
import okio.ForwardingSource;
import okio.Okio;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class AudioHttpEncryptionRegressionTest {
  private MockWebServer server;
  private DashScopeClient client;
  private OkHttpClient http;
  private final AtomicBoolean responseClosed = new AtomicBoolean();
  private final AtomicReference<JsonNode> decryptedInput = new AtomicReference<>();
  private final AtomicReference<Throwable> serverFailure = new AtomicReference<>();

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    http =
        new OkHttpClient.Builder()
            .addInterceptor(
                chain -> {
                  Response response = chain.proceed(chain.request());
                  if ("/public-keys/latest".equals(chain.request().url().encodedPath())) {
                    return response;
                  }
                  ResponseBody original = response.body();
                  BufferedSource tracked =
                      Okio.buffer(
                          new ForwardingSource(original.source()) {
                            @Override
                            public void close() throws IOException {
                              responseClosed.set(true);
                              super.close();
                            }
                          });
                  return response
                      .newBuilder()
                      .body(
                          new ResponseBody() {
                            @Override
                            public MediaType contentType() {
                              return original.contentType();
                            }

                            @Override
                            public long contentLength() {
                              return original.contentLength();
                            }

                            @Override
                            public BufferedSource source() {
                              return tracked;
                            }
                          })
                      .build();
                })
            .build();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .httpClient(http)
            .timeout(Duration.ofSeconds(5))
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    http.dispatcher().executorService().shutdown();
    http.connectionPool().evictAll();
    server.shutdown();
  }

  @Test
  void encryptedAudioJsonIsDecryptedBeforeTtsMetadataMapping() throws Exception {
    encryptedResponse(
        "{\"finish_reason\":\"stop\",\"audio\":{\"id\":\"encrypted-audio\",\"url\":\"fixture-encrypted-url\",\"expires_at\":789}}",
        false);
    TtsSynthesisResult result = synthesizeEncrypted();
    assertEquals("fixture-encrypted-url", result.getUrl());
    assertEquals("encrypted-audio", result.getId());
    assertEquals(Long.valueOf(789), result.getExpiresAt());
    assertEquals("stop", result.getFinishReason());
    assertEquals("encrypted-response", result.getRequestId());
    assertEquals(7, result.getUsage().getTotalTokens());
    assertTrue(responseClosed.get(), "JSON success must release the HTTP response");
    assertNull(serverFailure.get(), "mock crypto exchange must succeed");
    assertNotNull(decryptedInput.get());
    assertEquals("fixture input", decryptedInput.get().path("text").asText());
  }

  @Test
  void invalidEncryptedAudioJsonRaisesSdkMappedErrorAndClosesResponse() throws Exception {
    encryptedResponse("unused", true);
    assertDecryptionFailure();
  }

  @Test
  void invalidDecryptedAudioJsonRaisesSdkMappedErrorAndClosesResponse() throws Exception {
    encryptedResponse("not-json", false);
    assertDecryptionFailure();
  }

  @Test
  void nonAudioApplicationJsonStillUsesSseBranch() {
    server.enqueue(new MockResponse().setHeader("Content-Type", "application/json").setBody("{}"));
    try (HttpTransport transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .httpClient(http)
                    .maxRetries(0)
                    .build()))) {
      HttpTransport.AudioResponse response =
          transport.executeAudioStream(
              "/fixture-stream",
              JsonSupport.mapper().createObjectNode(),
              "chat",
              RequestOptions.NONE);
      assertFalse(response.isJson(), "JSON fallback is exclusive to the audio module");
      assertFalse(responseClosed.get(), "non-audio stream remains open for its caller");
      response.stream().close();
      assertTrue(responseClosed.get());
    }
  }

  private void assertDecryptionFailure() {
    ApiStatusException error = assertThrows(ApiStatusException.class, this::synthesizeEncrypted);
    assertEquals(PublicErrorCode.INTERNAL_ERROR.getErrorCode(), error.getCode());
    assertNull(error.getStatusCode(), "decryption is SDK-side, not a fabricated HTTP failure");
    assertEquals("encrypted-response", error.getRequestId());
    assertNotNull(error.getCause());
    assertEquals("fixture-marker", error.getHeaders().get("x-fixture-marker"));
    assertTrue(responseClosed.get(), "decryption failure must release the HTTP response");
    assertNull(serverFailure.get(), "failure must originate in client response decryption");
  }

  private TtsSynthesisResult synthesizeEncrypted() {
    return client
        .audio()
        .tts()
        .synthesizeResult(
            TtsSynthesizeParams.builder().model("qwen-tts").text("fixture input").build(),
            RequestOptions.builder().enableEncryption(true).build());
  }

  private void encryptedResponse(String output, boolean corruptCiphertext) throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    KeyPair pair = generator.generateKeyPair();
    String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    server.setDispatcher(
        new Dispatcher() {
          @Override
          public MockResponse dispatch(RecordedRequest request) {
            try {
              if ("/public-keys/latest".equals(request.getPath())) {
                return new MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        "{\"request_id\":\"fixture-key-request\",\"data\":{\"public_key\":\""
                            + publicKey
                            + "\",\"public_key_id\":\"fixture-key\"}}");
              }
              JsonNode header =
                  JsonSupport.mapper().readTree(request.getHeader("X-DashScope-EncryptionKey"));
              Cipher rsa = Cipher.getInstance("RSA");
              rsa.init(Cipher.DECRYPT_MODE, pair.getPrivate());
              byte[] aesBytes =
                  Base64.getDecoder()
                      .decode(
                          new String(
                              rsa.doFinal(
                                  Base64.getDecoder().decode(header.path("encrypt_key").asText())),
                              StandardCharsets.UTF_8));
              SecretKey key = new SecretKeySpec(aesBytes, "AES");
              byte[] iv = Base64.getDecoder().decode(header.path("iv").asText());
              JsonNode requestBody = JsonSupport.mapper().readTree(request.getBody().readUtf8());
              decryptedInput.set(
                  JsonSupport.mapper()
                      .readTree(
                          EncryptionUtils.aesDecrypt(requestBody.path("input").asText(), key, iv)));
              String encrypted =
                  corruptCiphertext
                      ? "invalid-base64!"
                      : EncryptionUtils.aesEncrypt(output, key, iv);
              return new MockResponse()
                  .setHeader("Content-Type", "application/json")
                  .setHeader("X-DashScope-OutputEncrypted", "true")
                  .setHeader("x-fixture-marker", "fixture-marker")
                  .setBody(
                      "{\"request_id\":\"encrypted-response\",\"usage\":{\"total_tokens\":7},\"output\":\""
                          + encrypted
                          + "\"}");
            } catch (Exception e) {
              serverFailure.set(e);
              return new MockResponse().setResponseCode(500).setBody("{}");
            }
          }
        });
  }
}
