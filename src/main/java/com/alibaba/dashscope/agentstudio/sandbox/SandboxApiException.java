package com.alibaba.dashscope.agentstudio.sandbox;

/** Platform or transport error. WRITE_OUTCOME_UNKNOWN means the server may have applied a write. */
public class SandboxApiException extends RuntimeException {
    private final int httpStatus;
    private final String code;
    private final String requestId;

    public SandboxApiException(
            int httpStatus, String code, String message, String requestId, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.code = code;
        this.requestId = requestId;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String code() {
        return code;
    }

    public String requestId() {
        return requestId;
    }
}
