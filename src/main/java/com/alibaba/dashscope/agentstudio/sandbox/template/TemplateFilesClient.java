package com.alibaba.dashscope.agentstudio.sandbox.template;

import com.alibaba.dashscope.agentstudio.sandbox.SandboxApiException;
import com.alibaba.dashscope.agentstudio.sandbox.SandboxWaitTimeoutException;
import com.alibaba.dashscope.agentstudio.sandbox.internal.HttpTransport;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

/** Template-file storage APIs. File transfer does not create or rebuild a template. */
public final class TemplateFilesClient {
    private static final String SOURCE = "sandbox_template";
    private final PlatformHttp http;

    public TemplateFilesClient(PlatformHttp http) {
        this.http = Objects.requireNonNull(http, "http");
    }

    /** Uploads through the platform; checking is a normal initial response state. */
    public TemplateFile upload(Path path) {
        Objects.requireNonNull(path, "path");
        String originalName = path.getFileName().toString();
        if (originalName.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("filename must not contain control characters");
        }
        // multipart 的 filename 是 quoted-string，不是 URL；百分号必须原样保留。
        String filename = originalName.replace("\\", "\\\\").replace("\"", "\\\"");
        String boundary = "bailian-" + UUID.randomUUID();
        String start =
                "--"
                        + boundary
                        + "\r\nContent-Disposition: form-data; name=\"source\"\r\n\r\n"
                        + SOURCE
                        + "\r\n--"
                        + boundary
                        + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                        + filename
                        + "\"\r\nContent-Type: application/octet-stream\r\n\r\n";
        HttpTransport.Body body = HttpTransport.concat(
                HttpTransport.bytes(start.getBytes(StandardCharsets.UTF_8)),
                fileBody(path),
                HttpTransport.bytes(("\r\n--" + boundary + "--\r\n")
                        .getBytes(StandardCharsets.UTF_8)));
        return TemplateFile.fromJson(
                http.exchange(
                        http.request(PlatformHttp.FILES_PREFIX, "", http.requestTimeout)
                                .header(
                                        "Content-Type", "multipart/form-data; boundary=" + boundary)
                                .method("POST", body)));
    }

    public TemplateFile get(String fileId) {
        return get(fileId, http.requestTimeout);
    }

    public TemplateFile awaitAvailable(String fileId, Duration wait) {
        PlatformHttp.required(fileId, "fileId");
        long deadline = System.nanoTime() + PlatformHttp.positive(wait, "wait").toNanos();
        String status = "unknown";
        while (true) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new SandboxWaitTimeoutException(fileId, status);
            }
            Duration timeout = Duration.ofNanos(Math.min(http.requestTimeout.toNanos(), remaining));
            TemplateFile file;
            try {
                file = get(fileId, timeout);
            } catch (SandboxApiException failure) {
                if ("REQUEST_TIMEOUT".equals(failure.code())
                        && remaining <= http.requestTimeout.toNanos()) {
                    throw new SandboxWaitTimeoutException(fileId, status);
                }
                throw failure;
            }
            status = file.status();
            if ("available".equals(status)) {
                return file;
            }
            if ("rejected".equals(status)
                    || "type_rejected".equals(status)
                    || "failed".equals(status)
                    || "deleted".equals(status)) {
                throw new SandboxApiException(
                        0,
                        "FILE_" + status.toUpperCase(Locale.ROOT),
                        "Template file " + fileId + " is " + status,
                        null,
                        null);
            }
            remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new SandboxWaitTimeoutException(fileId, status);
            }
            try {
                TimeUnit.NANOSECONDS.sleep(Math.min(http.pollInterval.toNanos(), remaining));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new SandboxApiException(
                        0, "INTERRUPTED", "Template file wait interrupted", null, interrupted);
            }
        }
    }

    public UploadTicket prepareUpload(UploadRequest request) {
        Objects.requireNonNull(request, "request");
        ObjectNode body =
                PlatformHttp.JSON
                        .createObjectNode()
                        .put("filename", request.filename())
                        .put("source", SOURCE);
        if (request.mimeType() != null) {
            body.put("mime_type", request.mimeType());
        }
        if (request.sizeBytes() != null) {
            body.put("size_bytes", request.sizeBytes());
        }
        return UploadTicket.fromJson(
                http.write("POST", PlatformHttp.FILES_PREFIX, "", body, http.requestTimeout));
    }

    /** Performs only the signed PUT. Completion is an explicit separate platform operation. */
    public void uploadContent(UploadTicket ticket, Path path) {
        Objects.requireNonNull(ticket, "ticket");
        URI uri = URI.create(PlatformHttp.required(ticket.uploadUrl(), "uploadUrl"));
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException(
                    "uploadUrl must be an HTTP(S) URL without userinfo or fragment");
        }
        HttpTransport.Request request = new HttpTransport.Request(uri, http.requestTimeout)
                .method("PUT", fileBody(path));
        HttpTransport.Response<byte[]> response = http.send(
                request, (status, input) -> HttpTransport.readBytes(input, Integer.MAX_VALUE));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw PlatformHttp.error(
                    response.statusCode(), parseError(response.body()), response);
        }
    }

    public TemplateFile complete(String fileId) {
        return TemplateFile.fromJson(
                http.write(
                        "POST",
                        PlatformHttp.FILES_PREFIX,
                        "/" + PlatformHttp.id(fileId) + "/complete",
                        null,
                        http.requestTimeout));
    }

    /** Replaces the target only after the complete binary response succeeds. */
    public Path download(String fileId, Path target) {
        Objects.requireNonNull(target, "target");
        HttpTransport.Request request =
                http.request(
                                PlatformHttp.FILES_PREFIX,
                                "/" + PlatformHttp.id(fileId) + "/content",
                                http.requestTimeout)
                        .header("Accept", "application/octet-stream");
        Path temporary;
        try {
            temporary =
                    Files.createTempFile(
                            target.toAbsolutePath().getParent(), ".bailian-download-", ".part");
        } catch (IOException failure) {
            throw fileError("Cannot create a download file", failure);
        }
        try {
            HttpTransport.Response<Void> response = http.send(request, (status, input) -> {
                // 不创建文件，避免请求超时后迟到的响应重新生成已清理的临时文件。
                try (OutputStream output = Files.newOutputStream(
                        temporary, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                    HttpTransport.copy(input, output);
                }
                return null;
            });
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                JsonNode error;
                try (InputStream input = Files.newInputStream(temporary)) {
                    try {
                        error = PlatformHttp.JSON.readTree(input);
                    } catch (IOException malformed) {
                        error = NullNode.getInstance();
                    }
                }
                throw PlatformHttp.error(response.statusCode(), error, response);
            }
            try {
                Files.move(
                        temporary,
                        target.toAbsolutePath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target.toAbsolutePath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return target;
        } catch (IOException failure) {
            throw fileError("Cannot save the downloaded file", failure);
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException failure) {
                throw fileError("Cannot clean up the download file", failure);
            }
        }
    }

    public void delete(String fileId) {
        http.write(
                "DELETE",
                PlatformHttp.FILES_PREFIX,
                "/" + PlatformHttp.id(fileId),
                null,
                http.requestTimeout);
    }

    private TemplateFile get(String fileId, Duration timeout) {
        return TemplateFile.fromJson(
                http.get(PlatformHttp.FILES_PREFIX, "/" + PlatformHttp.id(fileId), timeout));
    }

    private static HttpTransport.Body fileBody(Path path) {
        try {
            return HttpTransport.file(Objects.requireNonNull(path, "path"));
        } catch (IOException failure) {
            throw fileError("Cannot read the upload file", failure);
        }
    }

    private static JsonNode parseError(byte[] text) {
        try {
            JsonNode value = PlatformHttp.JSON.readTree(text);
            return value == null ? NullNode.getInstance() : value;
        } catch (IOException malformed) {
            return NullNode.getInstance();
        }
    }

    private static SandboxApiException fileError(String message, IOException failure) {
        return new SandboxApiException(0, "FILE_IO_ERROR", message, null, failure);
    }

    public static final class UploadRequest {
        private final String filename;
        private final String mimeType;
        private final Long sizeBytes;

        public UploadRequest(String filename, String mimeType, Long sizeBytes) {
            this.filename = PlatformHttp.required(filename, "filename");
            if (sizeBytes != null && sizeBytes < 0) {
                throw new IllegalArgumentException("sizeBytes must not be negative");
            }
            this.mimeType = mimeType;
            this.sizeBytes = sizeBytes;
        }

        public UploadRequest(String filename) {
            this(filename, null, null);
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

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof UploadRequest)) {
                return false;
            }
            UploadRequest request = (UploadRequest) other;
            return filename.equals(request.filename) && Objects.equals(mimeType, request.mimeType)
                    && Objects.equals(sizeBytes, request.sizeBytes);
        }

        @Override
        public int hashCode() {
            return Objects.hash(filename, mimeType, sizeBytes);
        }

        @Override
        public String toString() {
            return "UploadRequest[filename=" + filename + ", mimeType=" + mimeType
                    + ", sizeBytes=" + sizeBytes + "]";
        }
    }
}
