// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ApiKey;
import com.alibaba.dashscope.management.types.ListApiKeysParams;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.Collections;

/**
 * {@code apiKeys()} resource: list and inspect workspace API keys. Read-only — even these reads
 * return the plaintext key value, masked behind {@code SecretValue} on {@link
 * ApiKey#getApiKeyValue()}.
 */
public final class ApiKeysService extends ManagementResource {
  public ApiKeysService(ManagementTransport transport) {
    super(transport);
  }

  public TokenPage<ApiKey> list() {
    return list(null, RequestOptions.NONE);
  }

  public TokenPage<ApiKey> list(ListApiKeysParams params) {
    return list(params, RequestOptions.NONE);
  }

  /** List API keys, paginated by {@code nextToken}. */
  public TokenPage<ApiKey> list(ListApiKeysParams params, RequestOptions options) {
    ListApiKeysParams p = params != null ? params : ListApiKeysParams.builder().build();
    TokenPage<ApiKey> page = tokenPage("ListApiKeys", p.toParamMap(), ApiKey.class, options);
    return page.bindPagination(token -> list(p.toBuilder().nextToken(token).build(), options));
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope listRaw(ListApiKeysParams params, RequestOptions options) {
    ListApiKeysParams p = params != null ? params : ListApiKeysParams.builder().build();
    return request("ListApiKeys", p.toParamMap(), options);
  }

  public ApiKey get(long apiKeyId) {
    return get(apiKeyId, RequestOptions.NONE);
  }

  /** Inspect one API key by id (GetApiKey); the id rides the path, never the query. */
  public ApiKey get(long apiKeyId, RequestOptions options) {
    ResponseEnvelope envelope =
        request("GetApiKey", Collections.singletonMap("apiKeyId", apiKeyId), options);
    return ManagementParse.parseOne(ApiKey.class, envelope, "apiKey");
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope getRaw(long apiKeyId, RequestOptions options) {
    return request("GetApiKey", Collections.singletonMap("apiKeyId", apiKeyId), options);
  }
}
