package com.alibaba.dashscope.agentstudio.sandbox.template;

import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/** Platform file metadata, distinct from an Agent's instance-local attachment. */
public final class TemplateFile {
    private final String id;
    private final String type;
    private final String filename;
    private final String mimeType;
    private final Long sizeBytes;
    private final Boolean downloadable;
    private final String status;
    private final String createdAt;

    public TemplateFile(
            String id,
            String type,
            String filename,
            String mimeType,
            Long sizeBytes,
            Boolean downloadable,
            String status,
            String createdAt) {
        this.id = id;
        this.type = type;
        this.filename = filename;
        this.mimeType = mimeType;
        this.sizeBytes = sizeBytes;
        this.downloadable = downloadable;
        this.status = status;
        this.createdAt = createdAt;
    }

    public String id() {
        return id;
    }

    public String type() {
        return type;
    }

    public String filename() {
        return filename;
    }

    public String mimeType() {
        return mimeType;
    }

    public Long sizeBytes() {
        return sizeBytes;
    }

    public Boolean downloadable() {
        return downloadable;
    }

    public String status() {
        return status;
    }

    public String createdAt() {
        return createdAt;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof TemplateFile)) {
            return false;
        }
        TemplateFile that = (TemplateFile) other;
        return Objects.equals(id, that.id)
                && Objects.equals(type, that.type)
                && Objects.equals(filename, that.filename)
                && Objects.equals(mimeType, that.mimeType)
                && Objects.equals(sizeBytes, that.sizeBytes)
                && Objects.equals(downloadable, that.downloadable)
                && Objects.equals(status, that.status)
                && Objects.equals(createdAt, that.createdAt);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(id);
        hash = 31 * hash + Objects.hashCode(type);
        hash = 31 * hash + Objects.hashCode(filename);
        hash = 31 * hash + Objects.hashCode(mimeType);
        hash = 31 * hash + Objects.hashCode(sizeBytes);
        hash = 31 * hash + Objects.hashCode(downloadable);
        hash = 31 * hash + Objects.hashCode(status);
        return 31 * hash + Objects.hashCode(createdAt);
    }

    @Override
    public String toString() {
        return "TemplateFile[id=" + id
                + ", type=" + type
                + ", filename=" + filename
                + ", mimeType=" + mimeType
                + ", sizeBytes=" + sizeBytes
                + ", downloadable=" + downloadable
                + ", status=" + status
                + ", createdAt=" + createdAt + "]";
    }

    static TemplateFile fromJson(JsonNode value) {
        return new TemplateFile(
                PlatformHttp.string(value, "id"),
                text(value, "type"),
                text(value, "filename"),
                text(value, "mime_type"),
                value.path("size_bytes").isNumber() ? value.path("size_bytes").longValue() : null,
                value.path("downloadable").isBoolean()
                        ? value.path("downloadable").booleanValue()
                        : null,
                PlatformHttp.string(value, "status"),
                text(value, "created_at"));
    }

    private static String text(JsonNode value, String field) {
        return value.path(field).isTextual() ? value.path(field).textValue() : null;
    }
}
