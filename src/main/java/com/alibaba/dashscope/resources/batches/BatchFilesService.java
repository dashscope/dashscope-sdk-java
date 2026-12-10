// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.shared.CompatibleModeSupport;
import com.alibaba.dashscope.shared.UrlEncoding;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.RawResponse;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.batches.BatchFile;
import com.alibaba.dashscope.types.batches.BatchFile.FileDeletion;
import com.alibaba.dashscope.types.batches.BatchFileListParams;
import com.alibaba.dashscope.types.batches.BatchFileUploadParams;
import com.alibaba.dashscope.types.batches.BatchValidation;
import com.alibaba.dashscope.types.batches.FileContent;
import com.alibaba.dashscope.types.common.CursorPage;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compatible-mode file sub-resource (spec §2.4, B1): upload/content/list/get/delete under {@code
 * /compatible-mode/v1/files}. Distinct from the native files resource: singular multipart field
 * {@code file}, flat OpenAI file objects, cursor pagination, raw-byte content downloads.
 */
public final class BatchFilesService {
  static final String MODULE = "batches";
  static final String BASE_PATH = "/files";

  private final HttpTransport transport;

  public BatchFilesService(HttpTransport transport) {
    this.transport = transport;
  }

  private String endpoint(String path) {
    return CompatibleModeSupport.endpoint(transport.config(), path);
  }

  public BatchFile upload(BatchFileUploadParams params) {
    return upload(params, RequestOptions.NONE);
  }

  public BatchFile upload(BatchFileUploadParams params, RequestOptions options) {
    Path file = params.getFilePath();
    if (!Files.isRegularFile(file)) {
      throw new IllegalArgumentException("file not found: " + file);
    }
    if ("batch".equals(params.getPurpose())) {
      validateJsonl(file);
    }
    byte[] content;
    try {
      content = Files.readAllBytes(file);
    } catch (IOException e) {
      throw Errors.io(SdkErrorCode.SDK_IO_ERROR, "read upload file " + file, e);
    }
    Map<String, String> fields = new LinkedHashMap<>();
    fields.put("purpose", params.getPurpose());
    ResponseEnvelope envelope =
        transport.executeForm(
            endpoint(BASE_PATH),
            fields,
            "file",
            file.getFileName().toString(),
            content,
            contentTypeOf(file),
            MODULE,
            options);
    BatchFile result =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                BatchFile.class);
    fillEnvelope(result, envelope);
    return result;
  }

  public FileContent content(String fileId) {
    return content(fileId, RequestOptions.NONE);
  }

  public FileContent content(String fileId, RequestOptions options) {
    String id = BatchValidation.requireId(fileId, "file_id");
    RawResponse raw =
        transport.executeGetRaw(
            endpoint(BASE_PATH + "/" + UrlEncoding.percentEncode(id, false) + "/content"),
            MODULE,
            options);
    FileContent result = new FileContent(raw.getBody());
    result.fillEnvelope(
        raw.getRequestId(),
        raw.getStatusCode(),
        raw.getErrorCode(),
        raw.getErrorMessage(),
        raw.getHeaders());
    return result;
  }

  public CursorPage<BatchFile> list(BatchFileListParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CursorPage<BatchFile> list(BatchFileListParams params, RequestOptions options) {
    BatchFileListParams p = params == null ? BatchFileListParams.builder().build() : params;
    Map<String, String> query = new LinkedHashMap<>();
    if (p.getPurpose() != null) {
      query.put("purpose", p.getPurpose());
    }
    if (p.getAfter() != null) {
      query.put("after", p.getAfter());
    }
    if (p.getLimit() != null) {
      query.put("limit", String.valueOf(p.getLimit()));
    }
    if (p.getCreateBefore() != null) {
      query.put("create_before", String.valueOf(p.getCreateBefore()));
    }
    if (p.getCreateAfter() != null) {
      query.put("create_after", String.valueOf(p.getCreateAfter()));
    }
    return fetchList(query, options);
  }

  private CursorPage<BatchFile> fetchList(Map<String, String> query, RequestOptions options) {
    ResponseEnvelope envelope = transport.executeGet(endpoint(BASE_PATH), query, MODULE, options);
    JsonNode body = envelope.getBody();
    List<BatchFile> items = new ArrayList<>();
    for (JsonNode node : JsonSupport.arrayElements(body == null ? null : body.get("data"))) {
      items.add(JsonSupport.mapper().convertValue(node, BatchFile.class));
    }
    boolean hasMore = body != null && body.path("has_more").asBoolean(false);
    String object = body == null ? null : body.path("object").asText(null);
    CursorPage<BatchFile> page =
        new CursorPage<>(
            items,
            hasMore,
            object,
            cursor -> {
              Map<String, String> nextQuery = new LinkedHashMap<>(query);
              nextQuery.put("after", cursor);
              return fetchList(nextQuery, options);
            },
            BatchFile::getId);
    fillEnvelope(page, envelope);
    return page;
  }

  public BatchFile get(String fileId) {
    return get(fileId, RequestOptions.NONE);
  }

  public BatchFile get(String fileId, RequestOptions options) {
    String id = BatchValidation.requireId(fileId, "file_id");
    ResponseEnvelope envelope =
        transport.executeGet(
            endpoint(BASE_PATH + "/" + UrlEncoding.percentEncode(id, false)),
            (Map<String, String>) null,
            MODULE,
            options);
    BatchFile result =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                BatchFile.class);
    fillEnvelope(result, envelope);
    return result;
  }

  public FileDeletion delete(String fileId) {
    return delete(fileId, RequestOptions.NONE);
  }

  public FileDeletion delete(String fileId, RequestOptions options) {
    String id = BatchValidation.requireId(fileId, "file_id");
    ResponseEnvelope envelope =
        transport.executeDelete(
            endpoint(BASE_PATH + "/" + UrlEncoding.percentEncode(id, false)), MODULE, options);
    FileDeletion result =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                FileDeletion.class);
    fillEnvelope(result, envelope);
    return result;
  }

  /** Every non-blank line must be valid JSON; at least one non-blank line required (spec §4.4). */
  private static void validateJsonl(Path file) {
    List<String> lines;
    try {
      lines = Files.readAllLines(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw Errors.io(SdkErrorCode.SDK_IO_ERROR, "read upload file " + file, e);
    }
    int nonBlank = 0;
    for (int i = 0; i < lines.size(); i++) {
      String line = lines.get(i).trim();
      if (line.isEmpty()) {
        continue;
      }
      nonBlank++;
      try {
        JsonSupport.mapper().readTree(line);
      } catch (IOException e) {
        throw new IllegalArgumentException(
            "file " + file + " line " + (i + 1) + " is not valid JSONL");
      }
    }
    if (nonBlank == 0) {
      throw new IllegalArgumentException("file " + file + " has no non-blank JSONL lines");
    }
  }

  private static String contentTypeOf(Path file) {
    try {
      String probed = Files.probeContentType(file);
      if (probed != null) {
        return probed;
      }
    } catch (IOException e) {
      // fall through to the default
    }
    return "application/octet-stream";
  }

  static void fillEnvelope(ResponseBase result, ResponseEnvelope envelope) {
    result.fillEnvelope(
        JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
        envelope.getStatusCode(),
        JsonSupport.errorCode(envelope.getBody()),
        JsonSupport.errorMessage(envelope.getBody()),
        envelope.getHeaders());
  }
}
