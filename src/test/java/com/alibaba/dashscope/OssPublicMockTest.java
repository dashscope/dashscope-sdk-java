// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.resources.oss.OssUploader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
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
class OssPublicMockTest {
  private MockWebServer server;
  private DashScopeClient client;
  private DashScopeAsyncClient asyncClient;
  private Path wav;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
    asyncClient =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
    wav = Files.createTempFile("oss-public", ".wav");
    Files.write(wav, "RIFFfake-wav".getBytes(StandardCharsets.UTF_8));
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    asyncClient.close();
    server.shutdown();
    Files.deleteIfExists(wav);
  }

  private void enqueuePolicy() {
    String uploadHost = server.url("/").toString().replaceAll("/$", "");
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"data\":{\"upload_host\":\""
                    + uploadHost
                    + "\",\"oss_access_key_id\":\"ak\","
                    + "\"signature\":\"sig\",\"policy\":\"pol\",\"upload_dir\":\"dir/oss\","
                    + "\"x_oss_object_acl\":\"private\",\"x_oss_forbid_overwrite\":\"true\"}}"));
  }

  @Test
  void uploadTwoStepFlowReturnsOssReference() throws Exception {
    enqueuePolicy();
    server.enqueue(new MockResponse().setResponseCode(200));
    String ref = client.oss().upload("qwen-vl-max", wav);
    assertEquals("oss://dir/oss/" + wav.getFileName(), ref);
    RecordedRequest policy = server.takeRequest(5, TimeUnit.SECONDS);
    assertTrue(policy.getPath().startsWith("/uploads?action=getPolicy&model=qwen-vl-max"));
    RecordedRequest upload = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", upload.getMethod());
    String multipart = upload.getBody().readUtf8();
    assertTrue(multipart.contains("name=\"OSSAccessKeyId\""));
    assertTrue(multipart.contains("name=\"policy\""));
    assertTrue(multipart.contains("name=\"key\""));
    assertTrue(multipart.contains("dir/oss/" + wav.getFileName()));
    assertTrue(multipart.contains("name=\"file\""));
    assertTrue(multipart.contains("audio/wav"));
  }

  @Test
  void certificateReusedAcrossUploads() throws Exception {
    enqueuePolicy();
    server.enqueue(new MockResponse().setResponseCode(200));
    server.enqueue(new MockResponse().setResponseCode(200));
    OssUploader.Certificate cert = client.oss().certificate("qwen-vl-max");
    assertEquals("dir/oss", cert.getUploadDir());
    String ref1 = client.oss().uploadWithCertificate(cert, wav);
    Path second = Files.createTempFile("oss-public-2", ".wav");
    try {
      String ref2 = client.oss().uploadWithCertificate(cert, second);
      assertEquals("oss://dir/oss/" + wav.getFileName(), ref1);
      assertEquals("oss://dir/oss/" + second.getFileName(), ref2);
    } finally {
      Files.deleteIfExists(second);
    }
    assertEquals(3, server.getRequestCount());
  }

  @Test
  void stringPathOverloadMatchesPath() throws Exception {
    enqueuePolicy();
    server.enqueue(new MockResponse().setResponseCode(200));
    String ref = client.oss().upload("qwen-vl-max", wav.toString());
    assertEquals("oss://dir/oss/" + wav.getFileName(), ref);
  }

  @Test
  void validationNegativesFailBeforeAnyRequest() {
    assertThrows(IllegalArgumentException.class, () -> client.oss().upload(" ", wav));
    assertThrows(IllegalArgumentException.class, () -> client.oss().upload("m", (Path) null));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.oss().upload("m", wav.getParent().resolve("no-such-file.wav")));
    assertThrows(IllegalArgumentException.class, () -> client.oss().certificate(" "));
    assertThrows(
        IllegalArgumentException.class, () -> client.oss().uploadWithCertificate(null, wav));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void uploadFailureMapsToErrorFamily() {
    enqueuePolicy();
    server.enqueue(new MockResponse().setResponseCode(403).setBody("<Error>denied</Error>"));
    ApiStatusException e =
        assertThrows(ApiStatusException.class, () -> client.oss().upload("qwen-vl-max", wav));
    assertEquals("HTTP_403", e.getCode());
  }

  @Test
  void asyncUploadTwin() throws Exception {
    enqueuePolicy();
    server.enqueue(new MockResponse().setResponseCode(200));
    String ref = asyncClient.oss().upload("qwen-vl-max", wav).get(10, TimeUnit.SECONDS);
    assertEquals("oss://dir/oss/" + wav.getFileName(), ref);
  }

  @Test
  void asyncCertificateAndUploadWithCertificate() throws Exception {
    enqueuePolicy();
    server.enqueue(new MockResponse().setResponseCode(200));
    OssUploader.Certificate cert =
        asyncClient.oss().certificate("qwen-vl-max").get(10, TimeUnit.SECONDS);
    String ref = asyncClient.oss().uploadWithCertificate(cert, wav).get(10, TimeUnit.SECONDS);
    assertEquals("oss://dir/oss/" + wav.getFileName(), ref);
  }
}
