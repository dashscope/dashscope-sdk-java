package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.SandboxApiException;
import com.alibaba.dashscope.agentstudio.sandbox.internal.AgentHttp;
import com.alibaba.dashscope.agentstudio.sandbox.internal.HttpTransport;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/** Remote instance reference. Use release to release its sandbox. */
public final class AgentHandle {
    private final AgentHttp http;
    private final String id;
    private final SessionHandle session;

    AgentHandle(AgentHttp http, String id, String defaultSessionId) {
        this.http = http;
        this.id = id;
        session = new SessionHandle(http, defaultSessionId);
    }

    public String id() {
        return id;
    }

    public SessionHandle defaultSession() {
        return session;
    }

    /** Instance metadata includes the official image and the platform-created personal template. */
    public JsonNode get() {
        return http.get("/instances/" + PlatformHttp.id(id), http.requestTimeout);
    }

    public AgentInstanceInfo getInfo() {
        return AgentInstanceInfo.from(get());
    }

    /** Returns the first page of sessions belonging to this instance. */
    public AgentPage<AgentSessionInfo> listSessions() {
        return listSessions(AgentPage.DEFAULT_LIMIT, null);
    }

    public AgentPage<AgentSessionInfo> listSessions(int limit, String cursor) {
        return listSessions(http, id, limit, cursor);
    }

    static AgentPage<AgentSessionInfo> listSessions(
            AgentHttp http, String instanceId, int limit, String cursor) {
        return AgentPage.from(
                http.getPage(sessionsPath(instanceId), limit, cursor), AgentSessionInfo::from);
    }

    private static String sessionsPath(String instanceId) {
        return "/instances/" + PlatformHttp.id(instanceId) + "/sessions";
    }

    public SessionHandle newSession() {
        JsonNode data =
                http.write("POST", sessionsPath(id), PlatformHttp.JSON.createObjectNode());
        return new SessionHandle(http, PlatformHttp.string(data, "session_id"));
    }

    /**
     * Streams a local regular file to this Sandbox. The configured request timeout also bounds
     * uploads.
     */
    public UploadedFile upload(Path file) {
        Objects.requireNonNull(file, "file");
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("file must be a regular file");
        }
        try {
            long size = Files.size(file);
            return upload(file.getFileName().toString(), HttpTransport.file(file, size), size);
        } catch (IOException failure) {
            throw new SandboxApiException(
                    0, "FILE_READ_ERROR", "Could not read upload file", null, failure);
        }
    }

    /**
     * Streams a file without buffering it. A size of -1 selects chunked transfer. This method takes
     * ownership of content and closes it on success or failure. It never replays the stream.
     */
    public UploadedFile upload(String name, InputStream content, long sizeBytes) {
        Objects.requireNonNull(content, "content");
        try (InputStream input = content) {
            if (sizeBytes < -1) {
                throw new IllegalArgumentException(
                        "sizeBytes must be nonnegative or -1 for an unknown size");
            }
            if (sizeBytes == 0 && input.read() != -1) {
                throw new IllegalArgumentException(
                        "sizeBytes does not match the upload source");
            }
            HttpTransport.Body body = sizeBytes == 0
                    ? HttpTransport.bytes(new byte[0]) : HttpTransport.stream(input, sizeBytes);
            return upload(name, body, sizeBytes);
        } catch (IOException failure) {
            throw new SandboxApiException(
                    0, "FILE_READ_ERROR", "Could not access upload source", null, failure);
        }
    }

    private UploadedFile upload(String name, HttpTransport.Body content, long expectedSize) {
        PlatformHttp.required(name, "file name");
        if (name.equals(".")
                || name.equals("..")
                || name.indexOf('/') >= 0
                || name.indexOf('\\') >= 0
                || name.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(
                    "file name must be a single name without control characters");
        }
        JsonNode data =
                http.upload(
                        "/instances/"
                                + PlatformHttp.id(id)
                                + "/files?name="
                                + PlatformHttp.id(name),
                        content);
        UploadedFile uploaded = UploadedFile.from(data);
        if (!id.equals(uploaded.instanceId())
                || (expectedSize >= 0 && uploaded.sizeBytes() != expectedSize)) {
            throw PlatformHttp.invalid(
                    "Uploaded file does not match the requested instance or size");
        }
        return uploaded;
    }

    public OperationHandle release() {
        return release(http, id);
    }

    static OperationHandle release(AgentHttp http, String id) {
        JsonNode data = http.write("DELETE", "/instances/" + PlatformHttp.id(id), null);
        return new OperationHandle(http, PlatformHttp.string(data, "operation_id"));
    }
}
