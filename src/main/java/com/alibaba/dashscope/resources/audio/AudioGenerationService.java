// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.audio.AudioGenerateParams;
import com.alibaba.dashscope.types.audio.AudioGenerationResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Audio generation (tts-next): one plain JSON POST — not the SSE channel of {@link TtsHttpService}.
 * Audio is delivered by {@code output.audio.url} (valid 24 hours); fetch it yourself, the SDK does
 * not download it. There is no {@code voice} field on this contract.
 */
public final class AudioGenerationService {
  private final HttpTransport transport;

  public AudioGenerationService(HttpTransport transport) {
    this.transport = transport;
  }

  public AudioGenerationResult generate(AudioGenerateParams params) {
    return generate(params, RequestOptions.NONE);
  }

  public AudioGenerationResult generate(AudioGenerateParams params, RequestOptions options) {
    return CustomizationSupport.parse(
        transport.execute(
            AudioModelRouter.httpPath(params.getModel()),
            buildBody(params),
            CustomizationSupport.MODULE,
            options),
        AudioGenerationResult.class);
  }

  static ObjectNode buildBody(AudioGenerateParams params) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", params.getModel());
    ObjectNode input = root.putObject("input");
    // extraInput first so named fields win on conflict.
    if (params.getExtraInput() != null) {
      params.getExtraInput().forEach((k, v) -> input.set(k, mapper.valueToTree(v)));
    }
    input.put("text_prompt", params.getTextPrompt());
    if (params.getReferences() != null && !params.getReferences().isEmpty()) {
      ArrayNode references = input.putArray("references");
      for (AudioGenerateParams.Reference reference : params.getReferences()) {
        ObjectNode item = references.addObject();
        if (reference.getAudioUrl() != null) {
          item.put("audio_url", reference.getAudioUrl());
        } else {
          item.put("audio_data", reference.getAudioData());
        }
      }
    }
    putIfNotNull(input, "format", params.getFormat());
    putIfNotNull(input, "sample_rate", params.getSampleRate());
    putIfNotNull(input, "channels", params.getChannels());
    putIfNotNull(input, "volume", params.getVolume());
    putIfNotNull(input, "enable_cbr", params.getEnableCbr());
    putIfNotNull(input, "bit_rate", params.getBitRate());
    putIfNotNull(input, "quality", params.getQuality());
    putIfNotNull(input, "rate", params.getRate());
    putIfNotNull(input, "seed", params.getSeed());
    putIfNotNull(input, "enable_aigc_tag", params.getEnableAigcTag());
    return root;
  }

  private static void putIfNotNull(ObjectNode node, String key, String value) {
    if (value != null) {
      node.put(key, value);
    }
  }

  private static void putIfNotNull(ObjectNode node, String key, Integer value) {
    if (value != null) {
      node.put(key, value);
    }
  }

  private static void putIfNotNull(ObjectNode node, String key, Boolean value) {
    if (value != null) {
      node.put(key, value);
    }
  }

  private static void putIfNotNull(ObjectNode node, String key, Double value) {
    if (value != null) {
      node.put(key, value);
    }
  }
}
