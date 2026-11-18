package com.alibaba.dashscope.agentstudio.sandbox.template;

import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/** A short-lived signed URL; its upload material is excluded from toString(). */
public final class UploadTicket {
    private final String id;
    private final String status;
    private final String uploadUrl;
    private final String uploadExpiresAt;

    public UploadTicket(String id, String status, String uploadUrl, String uploadExpiresAt) {
        this.id = id;
        this.status = status;
        this.uploadUrl = uploadUrl;
        this.uploadExpiresAt = uploadExpiresAt;
    }

    public String id() {
        return id;
    }

    public String status() {
        return status;
    }

    public String uploadUrl() {
        return uploadUrl;
    }

    public String uploadExpiresAt() {
        return uploadExpiresAt;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof UploadTicket)) {
            return false;
        }
        UploadTicket that = (UploadTicket) other;
        return Objects.equals(id, that.id)
                && Objects.equals(status, that.status)
                && Objects.equals(uploadUrl, that.uploadUrl)
                && Objects.equals(uploadExpiresAt, that.uploadExpiresAt);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(id);
        hash = 31 * hash + Objects.hashCode(status);
        hash = 31 * hash + Objects.hashCode(uploadUrl);
        return 31 * hash + Objects.hashCode(uploadExpiresAt);
    }

    static UploadTicket fromJson(JsonNode value) {
        return new UploadTicket(
                PlatformHttp.string(value, "id"),
                PlatformHttp.string(value, "status"),
                PlatformHttp.string(value, "upload_url"),
                value.path("upload_expires_at").asText(null));
    }

    @Override
    public String toString() {
        return "UploadTicket[id="
                + id
                + ", status="
                + status
                + ", uploadUrl=<redacted>, uploadExpiresAt="
                + uploadExpiresAt
                + "]";
    }
}
