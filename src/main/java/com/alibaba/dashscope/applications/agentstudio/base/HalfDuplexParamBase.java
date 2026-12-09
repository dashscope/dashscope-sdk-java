// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.base;

import com.alibaba.dashscope.applications.agentstudio.exception.InputRequiredException;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentBridge;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.gson.JsonObject;
import java.nio.ByteBuffer;
import java.util.Map;
import lombok.Builder;
import lombok.Data;
import lombok.Singular;
import lombok.experimental.SuperBuilder;

/** The user input and parameter. */
@Data
@SuperBuilder
public abstract class HalfDuplexParamBase {
  /** The apiKey. */
  private String apiKey;

  /** Open security check */
  @Builder.Default private boolean securityCheck = false;

  /** workspace */
  private String workspace;

  @Builder.Default private Boolean enableEncrypt = false;

  /** The extra parameters. */
  @Singular protected Map<String, Object> parameters;

  public abstract String getModel();

  /**
   * The service parameters.
   *
   * @return The parameters
   */
  public abstract Map<String, Object> getParameters();

  /** The custom http header. */
  @Singular protected Map<String, Object> headers;

  /**
   * The custom http header.
   *
   * @return The headers.
   */
  public abstract Map<String, String> getHeaders();

  /**
   * Get the batch request data. Http body include {"model": "model_name", "input": "input data",
   * "parameters": "The request parameters"}
   *
   * @return The http request body
   */
  public abstract JsonObject getHttpBody();

  /** Internal Jackson view. Honor subclasses overriding the public 3.0 Gson contract. */
  public ObjectNode getHttpBodyNode() {
    JsonObject body = getHttpBody();
    return body == null ? null : (ObjectNode) AgentBridge.toJsonNode(body);
  }

  /**
   * Whether explicitly added JSON null values should be preserved when serializing the HTTP body.
   *
   * @return {@code true} to preserve explicit JSON null values
   */
  public boolean shouldSerializeExplicitNulls() {
    return false;
  }

  /**
   * Get the request input data.
   *
   * @return The input data object.
   */
  public abstract Object getInput();

  /**
   * Get the request resources
   *
   * @return The resource object
   */
  public abstract Object getResources();

  /**
   * Get the binary data, only websocket, if no binary data, return null.
   *
   * @return The binary data
   */
  public abstract ByteBuffer getBinaryData();

  /**
   * Validate the input and parameters.
   *
   * @throws InputRequiredException Missing input fields.
   */
  public abstract void validate() throws InputRequiredException;
}
