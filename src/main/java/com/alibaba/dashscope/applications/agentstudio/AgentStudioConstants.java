// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio;

import com.alibaba.dashscope.shared.EnvNames;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

public final class AgentStudioConstants {
  public static final String BASE_URL_TEMPLATE =
      "https://%s.%s.maas.aliyuncs.com/api/v1/agentstudio";
  public static final String DEFAULT_REGION = "cn-beijing";
  public static final int DEFAULT_TIMEOUT_MS = 600_000;
  public static final String ENV_BASE_URL = "DASHSCOPE_AGENTSTUDIO_URL";
  public static final String ENV_BASE_URL_ALT = "AGENTSTUDIO_URL";
  public static final String ENV_WORKSPACE = "DASHSCOPE_WORKSPACE";
  public static final String ENV_REGION = "DASHSCOPE_API_REGION";

  private AgentStudioConstants() {}

  public static final class SSEEventType {
    public static final String MESSAGE = "message";
    public static final String INTERRUPT = "interrupt";
    public static final String TOOL_APPROVAL_RESPONSE = "tool_approval_response";
    public static final String FUNCTION_CALL_OUTPUT = "function_call_output";
    public static final String TOOL_CALL_OUTPUT = "tool_call_output";
    public static final String DEFINE_OUTCOME = "define_outcome";
    public static final String FUNCTION_CALL = "function_call";
    public static final String TOOL_CALL = "tool_call";
    public static final String REASONING = "reasoning";
    public static final String MCP_CALL = "mcp_call";
    public static final String MCP_CALL_OUTPUT = "mcp_call_output";
    public static final String TOOL_APPROVAL_REQUEST = "tool_approval_request";
    public static final String SESSION_STATUS = "session_status";
    public static final String ERROR = "error";
    public static final String SESSION_UPDATED = "session_updated";
    public static final String THREAD_CREATED = "thread_created";
    public static final String THREAD_STATUS = "thread_status";
    public static final String THREAD_MESSAGE_SENT = "thread_message_sent";
    public static final String THREAD_MESSAGE_RECEIVED = "thread_message_received";
    public static final String THREAD_CONTEXT_COMPACTED = "thread_context_compacted";
    public static final String MODEL_REQUEST_START = "model_request_start";
    public static final String MODEL_REQUEST_END = "model_request_end";
    public static final String OUTCOME_EVALUATION = "outcome_evaluation";

    private SSEEventType() {}
  }

  public static final class MessageRole {
    public static final String USER = "user";
    public static final String ASSISTANT = "assistant";
    public static final String TOOL = "tool";

    private MessageRole() {}
  }

  public static final class BlockType {
    public static final String TEXT = "text";
    public static final String IMAGE = "image";
    public static final String AUDIO = "audio";
    public static final String DATA = "data";
    public static final String FILE = "file";
    public static final String REFUSAL = "refusal";
    public static final String ERROR = "error";

    private BlockType() {}
  }

  public static final class SessionStatusValue {
    public static final String IDLE = "idle";
    public static final String RUNNING = "running";
    public static final String RESCHEDULED = "rescheduled";
    public static final String TERMINATED = "terminated";
    public static final String DELETED = "deleted";

    private SessionStatusValue() {}
  }

  /** {@code stop_reason.type} values carried by {@code session_status} idle events. */
  public static final class StopReasonType {
    public static final String END_TURN = "end_turn";
    public static final String REQUIRES_ACTION = "requires_action";
    public static final String RETRIES_EXHAUSTED = "retries_exhausted";

    private StopReasonType() {}
  }

  /** Tool approval policy ({@code permission_policy.type}). */
  public static final class PermissionPolicyType {
    public static final String ALWAYS_ALLOW = "always_allow";
    public static final String ALWAYS_ASK = "always_ask";

    private PermissionPolicyType() {}
  }

  /** Reserved thread/agent identifier used by the built-in Advisor sub-thread. */
  public static final String ADVISOR_AGENT_NAME = "bailian.advisor";

  /** Advisor configuration type ({@code multiagent.advisor.type}). */
  public static final class AdvisorType {
    public static final String ENABLED = "enabled";

    private AdvisorType() {}
  }

  public static String resolveBaseUrl(String workspace, String region) {
    String ws = workspace;
    if (ws == null || ws.isEmpty()) {
      ws = System.getenv(ENV_WORKSPACE);
    }
    if (ws == null || ws.isEmpty()) {
      throw new IllegalArgumentException(
          "workspace is required. Pass it to the constructor, "
              + "set DASHSCOPE_WORKSPACE env var, or set DASHSCOPE_AGENTSTUDIO_URL.");
    }
    String r = region;
    if (r == null || r.isEmpty()) {
      r = System.getenv(ENV_REGION);
    }
    if (r == null || r.isEmpty()) {
      r = DEFAULT_REGION;
    }
    return String.format(BASE_URL_TEMPLATE, ws, r);
  }

  /**
   * Default HTTP base URL used when a service option carries no explicit base URL. Reads the
   * neutral {@code DASHSCOPE_HTTP_BASE_URL} environment variable and falls back to the public
   * DashScope endpoint for the configured API version. AgentStudio owns this resolution; mutable
   * legacy global state no longer applies.
   */
  public static String defaultHttpBaseUrl() {
    String apiVersion = System.getenv().getOrDefault(EnvNames.DASHSCOPE_API_VERSION, "v1");
    return System.getenv()
        .getOrDefault(
            EnvNames.DASHSCOPE_HTTP_BASE_URL, "https://dashscope.aliyuncs.com/api/" + apiVersion);
  }

  /**
   * Append {@code key=value} (URL-encoded) to {@code sb} if value is non-null. Joins with {@literal
   * &}.
   */
  public static void appendParam(StringBuilder sb, String key, Object value) {
    if (value == null) {
      return;
    }
    if (sb.length() > 0) {
      sb.append("&");
    }
    try {
      sb.append(key).append("=").append(URLEncoder.encode(value.toString(), "UTF-8"));
    } catch (UnsupportedEncodingException e) {
      sb.append(key).append("=").append(value);
    }
  }
}
