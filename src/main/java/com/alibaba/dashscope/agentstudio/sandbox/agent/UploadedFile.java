package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/**
 * Metadata for one file stored in an Agent instance's Sandbox. Contains no file bytes or
 * credentials.
 */
public final class UploadedFile {
    private final String id;
    private final String instanceId;
    private final String name;
    private final String path;
    private final long sizeBytes;

    @JsonCreator
    public UploadedFile(
            @JsonProperty("id") String id,
            @JsonProperty("instanceId") String instanceId,
            @JsonProperty("name") String name,
            @JsonProperty("path") String path,
            @JsonProperty("sizeBytes") long sizeBytes) {
        PlatformHttp.required(id, "file ID");
        PlatformHttp.required(instanceId, "instance ID");
        PlatformHttp.required(name, "file name");
        PlatformHttp.required(path, "Sandbox file path");
        if (!path.startsWith("/") || sizeBytes < 0) {
            throw new IllegalArgumentException(
                    "Uploaded file must have an absolute Sandbox path and nonnegative size");
        }
        this.id = id;
        this.instanceId = instanceId;
        this.name = name;
        this.path = path;
        this.sizeBytes = sizeBytes;
    }

    @JsonProperty("id")
    public String id() {
        return id;
    }

    @JsonProperty("instanceId")
    public String instanceId() {
        return instanceId;
    }

    @JsonProperty("name")
    public String name() {
        return name;
    }

    @JsonProperty("path")
    public String path() {
        return path;
    }

    @JsonProperty("sizeBytes")
    public long sizeBytes() {
        return sizeBytes;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof UploadedFile)) {
            return false;
        }
        UploadedFile that = (UploadedFile) other;
        return Objects.equals(id, that.id)
                && Objects.equals(instanceId, that.instanceId)
                && Objects.equals(name, that.name)
                && Objects.equals(path, that.path)
                && sizeBytes == that.sizeBytes;
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(id);
        hash = 31 * hash + Objects.hashCode(instanceId);
        hash = 31 * hash + Objects.hashCode(name);
        hash = 31 * hash + Objects.hashCode(path);
        hash = 31 * hash + Long.hashCode(sizeBytes);
        return hash;
    }

    @Override
    public String toString() {
        return "UploadedFile[id=" + id
                + ", instanceId=" + instanceId
                + ", name=" + name
                + ", path=" + path
                + ", sizeBytes=" + sizeBytes
                + ']';
    }

    static UploadedFile from(JsonNode data) {
        JsonNode size = data.path("size_bytes");
        if (!size.isIntegralNumber() || !size.canConvertToLong() || size.longValue() < 0) {
            throw PlatformHttp.invalid("Invalid uploaded file size");
        }
        String path = PlatformHttp.string(data, "path");
        if (!path.startsWith("/")) {
            throw PlatformHttp.invalid("Invalid uploaded file path");
        }
        return new UploadedFile(
                PlatformHttp.string(data, "file_id"),
                PlatformHttp.string(data, "instance_id"),
                PlatformHttp.string(data, "name"),
                path,
                size.longValue());
    }
}
