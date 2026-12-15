// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;

/** Validation and wire mapping for the tts-next audio-generation types. */
class AudioGenerationParamsTest {
  @Test
  void requiredFields() {
    assertThrows(
        IllegalArgumentException.class,
        () -> AudioGenerateParams.builder().textPrompt("t").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> AudioGenerateParams.builder().model("qwen-audio-3.1-tts-next").build());
  }

  @Test
  void referenceFactories() {
    AudioGenerateParams.Reference url = AudioGenerateParams.Reference.ofUrl("https://a/ref.wav");
    assertEquals("https://a/ref.wav", url.getAudioUrl());
    assertNull(url.getAudioData());
    AudioGenerateParams.Reference data =
        AudioGenerateParams.Reference.ofData("data:audio/wav;base64,AAAA");
    assertEquals("data:audio/wav;base64,AAAA", data.getAudioData());
    assertNull(data.getAudioUrl());
  }

  @Test
  void referenceRequiresExactlyOneSource() {
    // Neither source set.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            AudioGenerateParams.builder()
                .model("qwen-audio-3.1-tts-next")
                .textPrompt("t")
                .references(Collections.singletonList(AudioGenerateParams.Reference.ofUrl(null)))
                .build());
    // Null item.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            AudioGenerateParams.builder()
                .model("qwen-audio-3.1-tts-next")
                .textPrompt("t")
                .references(Collections.singletonList(null))
                .build());
    // Valid mix passes.
    AudioGenerateParams params =
        AudioGenerateParams.builder()
            .model("qwen-audio-3.1-tts-next")
            .textPrompt("用 @voice1 和 @voice2 对话")
            .references(
                Arrays.asList(
                    AudioGenerateParams.Reference.ofUrl("https://a/1.wav"),
                    AudioGenerateParams.Reference.ofData("data:audio/mp3;base64,AAAA")))
            .build();
    assertEquals(2, params.getReferences().size());
  }

  @Test
  void channelsMustBeOneOrTwo() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            AudioGenerateParams.builder()
                .model("qwen-audio-3.1-tts-next")
                .textPrompt("t")
                .channels(3)
                .build());
    assertEquals(
        Integer.valueOf(1),
        AudioGenerateParams.builder()
            .model("qwen-audio-3.1-tts-next")
            .textPrompt("t")
            .channels(1)
            .build()
            .getChannels());
  }

  @Test
  void resultMapsWireFields() throws Exception {
    String json =
        "{\"finish_reason\":\"stop\",\"audio\":{\"data\":\"\",\"url\":\"https://a/x.wav\","
            + "\"id\":\"aud-1\",\"expires_at\":1760000000,\"duration\":3.5},"
            + "\"usage\":{\"duration\":4}}";
    AudioGenerationResult result = new ObjectMapper().readValue(json, AudioGenerationResult.class);
    assertEquals("stop", result.getFinishReason());
    assertEquals("https://a/x.wav", result.getAudio().getUrl());
    assertEquals("", result.getAudio().getData());
    assertEquals("aud-1", result.getAudio().getId());
    assertEquals(Long.valueOf(1760000000L), result.getAudio().getExpiresAt());
    assertEquals(Double.valueOf(3.5), result.getAudio().getDuration());
    assertEquals(Integer.valueOf(4), result.getUsage().getDuration());
  }
}
