package com.alibaba.dashscope.agentstudio.sandbox;

/** Only the local wait expired. The instance, operation or turn may still be active. */
public final class SandboxWaitTimeoutException extends RuntimeException {
    private final String resourceId;
    private final String lastStatus;
    private final String buildId;

    public SandboxWaitTimeoutException(String resourceId, String lastStatus) {
        this(resourceId, null, lastStatus);
    }

    public SandboxWaitTimeoutException(String resourceId, String buildId, String lastStatus) {
        super(
                "Wait timed out for "
                        + resourceId
                        + (buildId == null ? "" : "/" + buildId)
                        + " (last status: "
                        + lastStatus
                        + ")");
        this.resourceId = resourceId;
        this.buildId = buildId;
        this.lastStatus = lastStatus;
    }

    public String buildId() {
        return buildId;
    }

    public String resourceId() {
        return resourceId;
    }

    public String lastStatus() {
        return lastStatus;
    }
}
