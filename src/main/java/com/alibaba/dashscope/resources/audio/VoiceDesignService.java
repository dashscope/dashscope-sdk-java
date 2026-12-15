// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.types.audio.DesignedVoice;
import com.alibaba.dashscope.types.audio.DesignedVoiceList;
import com.alibaba.dashscope.types.audio.VoiceDesignCreateParams;
import com.alibaba.dashscope.types.common.JobStatus;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code audio.voiceDesign} — voice design on the tts customization endpoint: model {@code
 * voice-enrollment}, long action words ({@code create_voice} / {@code list_voice} / {@code
 * query_voice} / {@code delete_voice}) and the {@code voice_id} id field; there is no {@code
 * update} verb on this family. The designed voice name is {@code
 * {target_model}-vd-{prefix}-{unique}}; status is DEPLOYING / OK / UNDEPLOYED.
 */
public final class VoiceDesignService {
  static final String PATH = "/services/audio/tts/customization";
  static final String DEFAULT_MODEL = "voice-enrollment";

  private final HttpTransport transport;

  public VoiceDesignService(HttpTransport transport) {
    this.transport = transport;
  }

  /** Design a voice from a text prompt; the result carries {@code voice_id} + preview audio. */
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
    fields.put("voice_prompt", params.getVoicePrompt());
    fields.put("preview_text", params.getPreviewText());
    fields.put("prefix", params.getPrefix());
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

  /** List designed voices; pages are 0-based on the wire. */
  public DesignedVoiceList list(int pageIndex, int pageSize) {
    return list(pageIndex, pageSize, null, null, RequestOptions.NONE);
  }

  public DesignedVoiceList list(int pageIndex, int pageSize, String model, RequestOptions options) {
    return list(pageIndex, pageSize, null, model, options);
  }

  /** List with an optional voice-name {@code prefix} filter. */
  public DesignedVoiceList list(
      int pageIndex, int pageSize, String prefix, String model, RequestOptions options) {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("page_index", pageIndex);
    fields.put("page_size", pageSize);
    if (prefix != null) {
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

  /** Fetch one designed voice by its {@code voice_id}. */
  public DesignedVoice get(String voiceId) {
    return get(voiceId, null, RequestOptions.NONE);
  }

  public DesignedVoice get(String voiceId, String model, RequestOptions options) {
    CustomizationSupport.requireId(voiceId, "voiceId");
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("voice_id", voiceId);
    return CustomizationSupport.parse(
        transport.execute(
            PATH,
            CustomizationSupport.body(DEFAULT_MODEL, model, "query_voice", fields, null),
            CustomizationSupport.MODULE,
            options),
        DesignedVoice.class);
  }

  /** Delete one designed voice; the wire answers with an empty output object. */
  public JobStatus delete(String voiceId) {
    return delete(voiceId, null, RequestOptions.NONE);
  }

  public JobStatus delete(String voiceId, String model, RequestOptions options) {
    CustomizationSupport.requireId(voiceId, "voiceId");
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("voice_id", voiceId);
    return CustomizationSupport.parse(
        transport.execute(
            PATH,
            CustomizationSupport.body(DEFAULT_MODEL, model, "delete_voice", fields, null),
            CustomizationSupport.MODULE,
            options),
        JobStatus.class);
  }
}
