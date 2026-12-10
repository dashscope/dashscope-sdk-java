// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.finetunes.CompressTemplateList;
import com.alibaba.dashscope.types.finetunes.CompressTemplateList.CustomModel;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code compress().templates()} — the quantization catalog (not paginated, spec §1.3). */
public final class CompressTemplatesService {
  static final String BASE_PATH = "/fine-tunes/compress";
  static final String MODULE = "finetune";

  private final HttpTransport transport;

  public CompressTemplatesService(HttpTransport transport) {
    this.transport = transport;
  }

  public CompressTemplateList list() {
    return list(null, null, RequestOptions.NONE);
  }

  public CompressTemplateList list(String model, String lang) {
    return list(model, lang, RequestOptions.NONE);
  }

  public CompressTemplateList list(String model, String lang, RequestOptions options) {
    Map<String, String> query = new LinkedHashMap<>();
    if (model != null) {
      query.put("model", model);
    }
    if (lang != null) {
      query.put("lang", lang);
    }
    ResponseEnvelope envelope =
        transport.executeGet(BASE_PATH + "/templates", query, MODULE, options);
    ObjectNode flat = JsonSupport.flattenEnvelope(envelope.getBody());
    // Non-list wire values read as empty rather than failing the parse.
    CompressTemplateList result =
        new CompressTemplateList(
            stringList(flat.get("base_models")), modelList(flat.get("custom_models")));
    CompressSupport.fillFromFlat(result, flat, envelope);
    return result;
  }

  private static List<String> stringList(JsonNode node) {
    List<String> out = new ArrayList<>();
    if (node != null && node.isArray()) {
      for (JsonNode item : node) {
        out.add(JsonSupport.mapper().convertValue(item, String.class));
      }
    }
    return out;
  }

  private static List<CustomModel> modelList(JsonNode node) {
    List<CustomModel> out = new ArrayList<>();
    if (node != null && node.isArray()) {
      for (JsonNode item : node) {
        out.add(JsonSupport.mapper().convertValue(item, CustomModel.class));
      }
    }
    return out;
  }
}
