// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.common.Usage;
import org.junit.jupiter.api.Test;

class QwenLiveEventTest {

  @Test
  void mapsLifecycleAndCloseReason() {
    QwenLiveEvent created =
        QwenLiveEvent.from(
            JsonSupport.readTree("{\"type\":\"session.created\",\"session\":{\"id\":\"s-1\"}}"));
    assertEquals(QwenLiveEvent.Type.SESSION_CREATED, created.getType());
    assertEquals("s-1", created.getSessionId());

    QwenLiveEvent updated =
        QwenLiveEvent.from(JsonSupport.readTree("{\"type\":\"session.updated\"}"));
    assertEquals(QwenLiveEvent.Type.SESSION_UPDATED, updated.getType());

    QwenLiveEvent closed =
        QwenLiveEvent.from(
            JsonSupport.readTree("{\"type\":\"session.closed\",\"reason\":\"idle\"}"));
    assertEquals(QwenLiveEvent.Type.SESSION_CLOSED, closed.getType());
    assertEquals("idle", closed.getCloseReason());
  }

  @Test
  void decodesAudioFromEitherField() {
    QwenLiveEvent audio =
        QwenLiveEvent.from(
            JsonSupport.readTree("{\"type\":\"session.output_audio.delta\",\"audio\":\"AQID\"}"));
    assertEquals(QwenLiveEvent.Type.OUTPUT_AUDIO_DELTA, audio.getType());
    assertArrayEquals(new byte[] {1, 2, 3}, audio.getAudio());

    QwenLiveEvent delta =
        QwenLiveEvent.from(
            JsonSupport.readTree("{\"type\":\"session.output_audio.delta\",\"delta\":\"AQID\"}"));
    assertArrayEquals(new byte[] {1, 2, 3}, delta.getAudio());
  }

  @Test
  void readsTranscriptsAndTypedUsage() {
    QwenLiveEvent input =
        QwenLiveEvent.from(
            JsonSupport.readTree("{\"type\":\"session.input_transcript.delta\",\"delta\":\"你\"}"));
    assertEquals("你", input.getTranscript());

    QwenLiveEvent output =
        QwenLiveEvent.from(
            JsonSupport.readTree("{\"type\":\"session.output_transcript.delta\",\"delta\":\"好\"}"));
    assertEquals("好", output.getTranscript());

    QwenLiveEvent usage =
        QwenLiveEvent.from(
            JsonSupport.readTree(
                "{\"type\":\"session.usage.updated\",\"usage\":{\"input_tokens\":1,"
                    + "\"output_tokens\":2,\"total_tokens\":3,\"audio_seconds\":4.5}}"));
    assertEquals(QwenLiveEvent.Type.USAGE_UPDATED, usage.getType());
    Usage tokens = usage.getUsage();
    assertEquals(1, tokens.getInputTokens());
    assertEquals(2, tokens.getOutputTokens());
    assertEquals(3, tokens.getTotalTokens());
    assertEquals(4.5, tokens.getExtra().get("audio_seconds"));
  }

  @Test
  void readsDelegationCreated() {
    QwenLiveEvent delegation =
        QwenLiveEvent.from(
            JsonSupport.readTree(
                "{\"type\":\"session.delegation.created\",\"delegation_id\":\"d-1\"}"));
    assertEquals(QwenLiveEvent.Type.DELEGATION_CREATED, delegation.getType());
    assertEquals("d-1", delegation.getDelegationId());
    assertNull(
        QwenLiveEvent.from(JsonSupport.readTree("{\"type\":\"session.updated\"}"))
            .getDelegationId());
  }

  @Test
  void carriesServerErrorsAndKeepsUnknownFramesRaw() {
    QwenLiveEvent error =
        QwenLiveEvent.from(
            JsonSupport.readTree(
                "{\"type\":\"error\",\"error\":{\"code\":\"bad\",\"message\":\"nope\"}}"));
    assertEquals(QwenLiveEvent.Type.ERROR, error.getType());
    assertEquals("bad", error.getErrorCode());
    assertEquals("nope", error.getErrorMessage());

    QwenLiveEvent unknown =
        QwenLiveEvent.from(JsonSupport.readTree("{\"type\":\"x.custom\",\"value\":7}"));
    assertEquals(QwenLiveEvent.Type.UNKNOWN, unknown.getType());
    assertNull(unknown.getAudio());
    assertEquals(7, unknown.getRaw().path("value").asInt());
  }
}
