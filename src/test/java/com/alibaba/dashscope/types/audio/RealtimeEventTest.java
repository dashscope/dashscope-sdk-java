// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.common.Usage;
import org.junit.jupiter.api.Test;

class RealtimeEventTest {

  @Test
  void mapsSessionAndResponseLifecycle() {
    RealtimeEvent created =
        RealtimeEvent.from(
            JsonSupport.readTree("{\"type\":\"session.created\",\"session\":{\"id\":\"s-1\"}}"));
    assertEquals(RealtimeEvent.Type.SESSION_CREATED, created.getType());
    assertEquals("session.created", created.getWireType());
    assertEquals("s-1", created.getSessionId());

    RealtimeEvent responseCreated =
        RealtimeEvent.from(
            JsonSupport.readTree("{\"type\":\"response.created\",\"response\":{\"id\":\"r-1\"}}"));
    assertEquals(RealtimeEvent.Type.RESPONSE_CREATED, responseCreated.getType());
    assertEquals("r-1", responseCreated.getResponseId());

    RealtimeEvent done =
        RealtimeEvent.from(
            JsonSupport.readTree(
                "{\"type\":\"response.done\",\"response\":{\"id\":\"r-1\",\"status\":\"completed\"}}"));
    assertEquals(RealtimeEvent.Type.RESPONSE_DONE, done.getType());
    assertEquals("completed", done.getResponseStatus());

    RealtimeEvent finished =
        RealtimeEvent.from(JsonSupport.readTree("{\"type\":\"session.finished\"}"));
    assertEquals(RealtimeEvent.Type.SESSION_FINISHED, finished.getType());
  }

  @Test
  void decodesAudioAndReadsTranscripts() {
    RealtimeEvent audio =
        RealtimeEvent.from(
            JsonSupport.readTree(
                "{\"type\":\"response.audio.delta\",\"event_id\":\"e-1\",\"delta\":\"AQID\"}"));
    assertEquals(RealtimeEvent.Type.AUDIO_DELTA, audio.getType());
    assertEquals("e-1", audio.getEventId());
    assertArrayEquals(new byte[] {1, 2, 3}, audio.getAudio());
    assertNull(audio.getTranscript());

    RealtimeEvent transcriptDelta =
        RealtimeEvent.from(
            JsonSupport.readTree("{\"type\":\"response.audio_transcript.delta\",\"delta\":\"你\"}"));
    assertEquals("你", transcriptDelta.getTranscript());

    RealtimeEvent transcriptDone =
        RealtimeEvent.from(
            JsonSupport.readTree(
                "{\"type\":\"response.audio_transcript.done\",\"transcript\":\"你好\"}"));
    assertEquals("你好", transcriptDone.getTranscript());

    RealtimeEvent text =
        RealtimeEvent.from(
            JsonSupport.readTree("{\"type\":\"response.text.delta\",\"delta\":\"hi\"}"));
    assertEquals("hi", text.getText());

    RealtimeEvent input =
        RealtimeEvent.from(
            JsonSupport.readTree(
                "{\"type\":\"conversation.item.input_audio_transcription.completed\","
                    + "\"transcript\":\"问题\"}"));
    assertEquals("问题", input.getTranscript());
  }

  @Test
  void readsTypedUsageFromResponseDone() {
    RealtimeEvent done =
        RealtimeEvent.from(
            JsonSupport.readTree(
                "{\"type\":\"response.done\",\"response\":{\"status\":\"completed\","
                    + "\"usage\":{\"total_tokens\":646,\"input_tokens\":523,"
                    + "\"output_tokens\":123,\"input_tokens_details\":{\"text_tokens\":418,"
                    + "\"audio_tokens\":105}}}}"));
    Usage usage = done.getUsage();
    assertEquals(523, usage.getInputTokens());
    assertEquals(123, usage.getOutputTokens());
    assertEquals(646, usage.getTotalTokens());
    assertTrue(usage.getExtra().containsKey("input_tokens_details"));

    RealtimeEvent withoutUsage =
        RealtimeEvent.from(
            JsonSupport.readTree(
                "{\"type\":\"response.done\",\"response\":{\"status\":\"completed\"}}"));
    assertNull(withoutUsage.getUsage());
    assertNull(
        RealtimeEvent.from(JsonSupport.readTree("{\"type\":\"session.created\"}")).getUsage());
  }

  @Test
  void carriesServerErrorsAndKeepsUnknownFramesRaw() {
    RealtimeEvent error =
        RealtimeEvent.from(
            JsonSupport.readTree(
                "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
                    + "\"code\":\"bad\",\"message\":\"nope\"}}"));
    assertEquals(RealtimeEvent.Type.ERROR, error.getType());
    assertEquals("bad", error.getErrorCode());
    assertEquals("nope", error.getErrorMessage());

    RealtimeEvent unknown =
        RealtimeEvent.from(JsonSupport.readTree("{\"type\":\"x.custom\",\"value\":7}"));
    assertEquals(RealtimeEvent.Type.UNKNOWN, unknown.getType());
    assertEquals("x.custom", unknown.getWireType());
    assertEquals(7, unknown.getRaw().path("value").asInt());
  }

  @Test
  void mapsTypelessGatewayErrorFrame() {
    RealtimeEvent error =
        RealtimeEvent.from(
            JsonSupport.readTree(
                "{\"code\":\"Model.AccessDenied\",\"message\":\"Model access denied\","
                    + "\"request_id\":\"r-1\"}"));
    assertEquals(RealtimeEvent.Type.ERROR, error.getType());
    assertEquals("Model.AccessDenied", error.getErrorCode());
    assertEquals("Model access denied", error.getErrorMessage());
    assertEquals("", error.getWireType());
    assertEquals("r-1", error.getRaw().path("request_id").asText());
  }

  @Test
  void keepsTypelessFrameWithoutCodeUnknown() {
    RealtimeEvent unknown = RealtimeEvent.from(JsonSupport.readTree("{\"message\":\"hello\"}"));
    assertEquals(RealtimeEvent.Type.UNKNOWN, unknown.getType());
    assertNull(unknown.getErrorCode());
    assertNull(unknown.getErrorMessage());
  }
}
