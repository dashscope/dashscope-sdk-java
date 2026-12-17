// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.message.ClientEvents;
import com.alibaba.dashscope.applications.agentstudio.model.DeliveryMode;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.alibaba.dashscope.applications.agentstudio.resource.SessionInbox;
import com.alibaba.dashscope.applications.agentstudio.resource.Sessions;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.gson.JsonObject;
import java.util.Collections;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Wire-contract tests for the session steering inbox endpoints. */
class AgentStudioSessionInboxMockTest {
  private static final String MOCK_API_KEY = "test-key";
  private MockWebServer mockServer;
  private String mockBaseUrl;

  @BeforeEach
  void before() throws Exception {
    mockServer = new MockWebServer();
    mockServer.start();
    mockBaseUrl = String.format("http://127.0.0.1:%s/api/v1/", mockServer.getPort());
  }

  @AfterEach
  void after() throws Exception {
    mockServer.close();
  }

  private SessionInbox inbox() {
    return new SessionInbox(mockBaseUrl, null, MOCK_API_KEY);
  }

  private Sessions sessions() {
    return new Sessions(mockBaseUrl, null, MOCK_API_KEY);
  }

  private void enqueue(String body) {
    mockServer.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body));
  }

  private static JsonNode recordedBody(RecordedRequest request) throws Exception {
    return AgentStudioJson.mapper().readTree(request.getBody().readUtf8());
  }

  private static JsonObject textBlock(String text) {
    JsonObject block = new JsonObject();
    block.addProperty("type", "text");
    block.addProperty("text", text);
    return block;
  }

  @Test
  void listUsesGetInboxPath() throws Exception {
    enqueue("{\"items\":[],\"steered\":[],\"request_id\":\"req_1\"}");
    inbox().list("sess_1");
    RecordedRequest request = mockServer.takeRequest();
    assertEquals("GET", request.getMethod());
    assertTrue(request.getPath().endsWith("/sessions/sess_1/inbox"), request.getPath());
  }

  @Test
  void steerUsesPostSteerPathWithEmptyBody() throws Exception {
    enqueue("{\"event_id\":\"sevt_1\",\"request_id\":\"req_1\"}");
    inbox().steer("sess_1", "sevt_1");
    RecordedRequest request = mockServer.takeRequest();
    assertEquals("POST", request.getMethod());
    assertTrue(
        request.getPath().endsWith("/sessions/sess_1/inbox/events/sevt_1/steer"),
        request.getPath());
    assertEquals("{}", request.getBody().readUtf8());
  }

  @Test
  void editUsesPostItemPathWithContentAndVersion() throws Exception {
    enqueue("{\"event_id\":\"sevt_1\",\"version\":2,\"request_id\":\"req_1\"}");
    inbox().edit("sess_1", "sevt_1", Collections.singletonList(textBlock("hi")), 1);
    RecordedRequest request = mockServer.takeRequest();
    assertEquals("POST", request.getMethod());
    assertTrue(
        request.getPath().endsWith("/sessions/sess_1/inbox/events/sevt_1"), request.getPath());
    JsonNode body = recordedBody(request);
    assertEquals("text", body.get("content").get(0).get("type").asText());
    assertEquals("hi", body.get("content").get(0).get("text").asText());
    assertEquals(1, body.get("expected_version").asInt());
  }

  @Test
  void cancelUsesDeleteItemPath() throws Exception {
    enqueue("{}");
    inbox().cancel("sess_1", "sevt_1");
    RecordedRequest request = mockServer.takeRequest();
    assertEquals("DELETE", request.getMethod());
    assertTrue(
        request.getPath().endsWith("/sessions/sess_1/inbox/events/sevt_1"), request.getPath());
  }

  @Test
  void sendWritesDeliveryField() throws Exception {
    enqueue("{}");
    sessions()
        .events()
        .send(
            "sess_1",
            Collections.singletonList(ClientEvents.userMessage("hi")),
            DeliveryMode.STEER);
    RecordedRequest request = mockServer.takeRequest();
    assertEquals("POST", request.getMethod());
    JsonNode body = recordedBody(request);
    assertEquals("steer", body.get("delivery").asText());
  }
}
