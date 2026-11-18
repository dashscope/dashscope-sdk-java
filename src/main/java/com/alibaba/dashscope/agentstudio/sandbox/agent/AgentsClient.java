package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.SandboxApiException;
import com.alibaba.dashscope.agentstudio.sandbox.SandboxWaitTimeoutException;
import com.alibaba.dashscope.agentstudio.sandbox.internal.AgentHttp;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Duration;

/** 托管 Agent 业务入口；与普通 Sandbox 生命周期保持独立。 */
public final class AgentsClient {
    private final AgentHttp transport;

    public AgentsClient(PlatformHttp platform) {
        transport = new AgentHttp(platform);
    }

    /** Official images, supported resource pairs and default compute configuration. */
    public JsonNode templateConfig() {
        return transport.get("/template-config", transport.requestTimeout);
    }

    public AgentTemplateConfig templateConfigInfo() {
        return AgentTemplateConfig.from(templateConfig());
    }

    public AgentInstanceInfo getInstance(String instanceId) {
        return AgentInstanceInfo.from(instance(instanceId, transport.requestTimeout));
    }

    /** Returns the first page of instances in the current workspace. */
    public AgentPage<AgentInstanceInfo> listInstances() {
        return listInstances(AgentPage.DEFAULT_LIMIT, null);
    }

    public AgentPage<AgentInstanceInfo> listInstances(int limit, String cursor) {
        return AgentPage.from(
                transport.getPage("/instances", limit, cursor), AgentInstanceInfo::from);
    }

    /** Finds sessions without requiring the instance to be READY. */
    public AgentPage<AgentSessionInfo> listSessions(String instanceId) {
        return listSessions(instanceId, AgentPage.DEFAULT_LIMIT, null);
    }

    public AgentPage<AgentSessionInfo> listSessions(String instanceId, int limit, String cursor) {
        return AgentHandle.listSessions(transport, instanceId, limit, cursor);
    }

    public TurnHandle turn(String turnId) {
        return new TurnHandle(transport, turnId);
    }

    public SessionHandle session(String sessionId) {
        return new SessionHandle(transport, sessionId);
    }

    public OperationHandle operation(String operationId) {
        return new OperationHandle(transport, operationId);
    }

    public LaunchOperation launchAsync(LaunchRequest request) {
        return launchAsync(request, transport.requestTimeout);
    }

    private LaunchOperation launchAsync(LaunchRequest request, Duration timeout) {
        JsonNode data = transport.write("POST", "/instances", request.json(), timeout);
        return new LaunchOperation(
                PlatformHttp.string(data, "instance_id"),
                PlatformHttp.string(data, "operation_id"));
    }

    public AgentHandle launch(LaunchRequest request, Duration timeout) {
        long deadline = System.nanoTime() + PlatformHttp.positive(timeout, "timeout").toNanos();
        LaunchOperation launch = launchAsync(request, timeout);
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
            throw new SandboxWaitTimeoutException(launch.operationId(), "PENDING");
        }
        return launch.await(Duration.ofNanos(remaining));
    }

    public AgentHandle connect(String instanceId) {
        return connect(instanceId, transport.requestTimeout);
    }

    private AgentHandle connect(String instanceId, Duration timeout) {
        JsonNode data = instance(instanceId, timeout);
        if (!"READY".equals(PlatformHttp.string(data, "state"))) {
            throw new SandboxApiException(
                    0, "INSTANCE_NOT_READY", "Instance is not ready: " + instanceId, null, null);
        }
        return new AgentHandle(
                transport, instanceId, PlatformHttp.string(data, "default_session_id"));
    }

    private JsonNode instance(String instanceId, Duration timeout) {
        return transport.get("/instances/" + PlatformHttp.id(instanceId), timeout);
    }

    public OperationHandle release(String instanceId) {
        return AgentHandle.release(transport, instanceId);
    }

    public final class LaunchOperation {
        private final String instanceId;
        private final OperationHandle operation;

        private LaunchOperation(String instanceId, String operationId) {
            this.instanceId = instanceId;
            this.operation = new OperationHandle(transport, operationId);
        }

        public String instanceId() {
            return instanceId;
        }

        public String operationId() {
            return operation.id();
        }

        public AgentHandle await(Duration timeout) {
            long deadline = System.nanoTime() + PlatformHttp.positive(timeout, "timeout").toNanos();
            operation.await(timeout);
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new SandboxWaitTimeoutException(operationId(), "SUCCEEDED");
            }
            try {
                return connect(instanceId, Duration.ofNanos(remaining));
            } catch (SandboxApiException e) {
                if ("REQUEST_TIMEOUT".equals(e.code())
                        && remaining <= transport.requestTimeout.toNanos()) {
                    throw new SandboxWaitTimeoutException(operationId(), "SUCCEEDED");
                }
                throw e;
            }
        }
    }
}
