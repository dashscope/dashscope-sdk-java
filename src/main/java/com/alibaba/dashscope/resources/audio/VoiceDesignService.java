// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.types.audio.DesignedVoice;
import com.alibaba.dashscope.types.audio.DesignedVoiceList;
import com.alibaba.dashscope.types.audio.VoiceDesignCreateParams;
import com.alibaba.dashscope.types.audio.VoiceOperationResult;
import java.util.LinkedHashMap;
import java.util.Map;

/** Voice design via {@code voice-enrollment}; designed voices have no update operation. */
public final class VoiceDesignService {
  static final String PATH = "/services/audio/tts/customization";
  static final String DEFAULT_MODEL = "voice-enrollment";

  private final HttpTransport transport;

  public VoiceDesignService(HttpTransport transport) {
    this.transport = transport;
  }

  /** Design a voice from a text prompt; the result carries {@code voice_id} and preview audio. */
  public DesignedVoice create(VoiceDesignCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public DesignedVoice create(VoiceDesignCreateParams params, RequestOptions options) {
    Map<String, Object> fields = new LinkedHashMap<>();
    if (params.getExtraInput() != null) {
      fields.putAll(params.getExtraInput());
    }
    // Named fields win over the extraInput escape hatch.
    fields.put("target_model", params.getTargetModel());
    fields.put("prefix", params.getPrefix());
    fields.put("voice_prompt", params.getVoicePrompt());
    fields.put("preview_text", params.getPreviewText());
    if (params.getLanguageHints() != null) {
      fields.put("language_hints", params.getLanguageHints());
    }
    return CustomizationSupport.parse(
        transport.execute(
            PATH,
            CustomizationSupport.body(
                DEFAULT_MODEL, params.getModel(), "create_voice", fields, params.getParameters()),
            CustomizationSupport.MODULE,
            options),
        DesignedVoice.class);
  }

  /** List designed voices without a prefix filter; pages are 0-based on the wire. */
  public DesignedVoiceList list(int pageIndex, int pageSize) {
    return list(null, pageIndex, pageSize, null, RequestOptions.NONE);
  }

  public DesignedVoiceList list(int pageIndex, int pageSize, String model, RequestOptions options) {
    return list(null, pageIndex, pageSize, model, options);
  }

  /** List designed voices, optionally filtered by prefix; null or empty omits the filter. */
  public DesignedVoiceList list(String prefix, int pageIndex, int pageSize) {
    return list(prefix, pageIndex, pageSize, null, RequestOptions.NONE);
  }

  public DesignedVoiceList list(
      String prefix, int pageIndex, int pageSize, String model, RequestOptions options) {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("page_index", pageIndex);
    fields.put("page_size", pageSize);
    if (prefix != null && !prefix.isEmpty()) {
      fields.put("prefix", prefix);
    }
    return CustomizationSupport.parse(
        transport.execute(
            PATH,
            CustomizationSupport.body(DEFAULT_MODEL, model, "list_voice", fields, null),
            CustomizationSupport.MODULE,
            options),
        DesignedVoiceList.class);
  }

  /** Query deployment status and metadata via {@code query_voice}. */
  public DesignedVoice get(String voice) {
    return get(voice, null, RequestOptions.NONE);
  }

  public DesignedVoice get(String voice, String model, RequestOptions options) {
    CustomizationSupport.requireId(voice, "voice_id");
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("voice_id", voice);
    return CustomizationSupport.parse(
        transport.execute(
            PATH,
            CustomizationSupport.body(DEFAULT_MODEL, model, "query_voice", fields, null),
            CustomizationSupport.MODULE,
            options),
        DesignedVoice.class);
  }

  /** Delete one designed voice; the official {@code output} is empty, not a job status. */
  public VoiceOperationResult delete(String voice) {
    return delete(voice, null, RequestOptions.NONE);
  }

  public VoiceOperationResult delete(String voice, String model, RequestOptions options) {
    CustomizationSupport.requireId(voice, "voice_id");
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("voice_id", voice);
    return CustomizationSupport.parse(
        transport.execute(
            PATH,
            CustomizationSupport.body(DEFAULT_MODEL, model, "delete_voice", fields, null),
            CustomizationSupport.MODULE,
            options),
        VoiceOperationResult.class);
  }
}
