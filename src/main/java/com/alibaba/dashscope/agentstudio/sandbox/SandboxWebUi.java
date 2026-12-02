package com.alibaba.dashscope.agentstudio.sandbox;

import com.alibaba.dashscope.agentstudio.sandbox.agent.AgentsClient;
import com.alibaba.dashscope.agentstudio.sandbox.agent.ModelConfig;
import com.alibaba.dashscope.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.alibaba.dashscope.agentstudio.sandbox.internal.SdkThreads;
import com.alibaba.dashscope.agentstudio.sandbox.template.OfficialImage;
import com.alibaba.dashscope.agentstudio.sandbox.template.TemplateCreateRequest;
import com.alibaba.dashscope.agentstudio.sandbox.template.TemplateInfo;
import com.alibaba.dashscope.agentstudio.sandbox.template.TemplatesClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Collections;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 一次本机浏览器预览。请在关闭 SDK 客户端之前关闭本对象。 */
public final class SandboxWebUi implements AutoCloseable {
    private static final ProcessBuilder.Redirect DISCARD_OUTPUT =
            ProcessBuilder.Redirect.to(new File(File.separatorChar == '\\' ? "NUL" : "/dev/null"));

    /** sandboxId 选择已有实例，readyTemplateId 选择或核对模板。模型字段用于新实例。OpenClaw 默认自动配对。 */
    public static final class Options {
        private final String sandboxId;
        private final String readyTemplateId;
        private final String imageUrl;
        private final String modelBaseUrl;
        private final String modelId;
        private final String modelApiKey;
        private final String openClawModelApi;
        private final boolean autoPairOpenClaw;

        public Options(
                String sandboxId,
                String readyTemplateId,
                String imageUrl,
                String modelBaseUrl,
                String modelId,
                String modelApiKey,
                String openClawModelApi,
                boolean autoPairOpenClaw) {
            this.sandboxId = sandboxId;
            this.readyTemplateId = readyTemplateId;
            this.imageUrl = imageUrl;
            this.modelBaseUrl = modelBaseUrl;
            this.modelId = modelId;
            this.modelApiKey = modelApiKey;
            this.openClawModelApi = openClawModelApi;
            this.autoPairOpenClaw = autoPairOpenClaw;
        }

        public Options(
                String sandboxId, String readyTemplateId, String imageUrl, String modelBaseUrl,
                String modelId, String modelApiKey, String openClawModelApi) {
            this(sandboxId, readyTemplateId, imageUrl, modelBaseUrl, modelId, modelApiKey, openClawModelApi, true);
        }

        public Options(
                String sandboxId, String readyTemplateId, String imageUrl, String modelBaseUrl,
                String modelId, String modelApiKey) {
            this(sandboxId, readyTemplateId, imageUrl, modelBaseUrl, modelId, modelApiKey, null);
        }

        public Options(
                String readyTemplateId, String imageUrl, String modelBaseUrl,
                String modelId, String modelApiKey) {
            this(null, readyTemplateId, imageUrl, modelBaseUrl, modelId, modelApiKey);
        }

        public String sandboxId() {
            return sandboxId;
        }

        public String readyTemplateId() {
            return readyTemplateId;
        }

        public String imageUrl() {
            return imageUrl;
        }

        public String modelBaseUrl() {
            return modelBaseUrl;
        }

        public String modelId() {
            return modelId;
        }

        public String modelApiKey() {
            return modelApiKey;
        }

        public String openClawModelApi() {
            return openClawModelApi;
        }

        public boolean autoPairOpenClaw() {
            return autoPairOpenClaw;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Options)) {
                return false;
            }
            Options that = (Options) other;
            return Objects.equals(sandboxId, that.sandboxId)
                    && Objects.equals(readyTemplateId, that.readyTemplateId)
                    && Objects.equals(imageUrl, that.imageUrl)
                    && Objects.equals(modelBaseUrl, that.modelBaseUrl)
                    && Objects.equals(modelId, that.modelId)
                    && Objects.equals(modelApiKey, that.modelApiKey)
                    && Objects.equals(openClawModelApi, that.openClawModelApi)
                    && autoPairOpenClaw == that.autoPairOpenClaw;
        }

        @Override
        public int hashCode() {
            int hash = Objects.hashCode(sandboxId);
            hash = 31 * hash + Objects.hashCode(readyTemplateId);
            hash = 31 * hash + Objects.hashCode(imageUrl);
            hash = 31 * hash + Objects.hashCode(modelBaseUrl);
            hash = 31 * hash + Objects.hashCode(modelId);
            hash = 31 * hash + Objects.hashCode(modelApiKey);
            hash = 31 * hash + Objects.hashCode(openClawModelApi);
            return 31 * hash + Boolean.hashCode(autoPairOpenClaw);
        }

        @Override
        public String toString() {
            return "SandboxWebUi.Options[sandboxId=" + sandboxId + ", readyTemplateId=" + readyTemplateId
                    + ", imageUrl=" + imageUrl + ", modelBaseUrl=" + modelBaseUrl
                    + ", modelId=" + modelId + ", modelApiKey=<redacted>, openClawModelApi=" + openClawModelApi
                    + ", autoPairOpenClaw=" + autoPairOpenClaw + "]";
        }
    }

    private final URI previewUrl;
    private final String sandboxId;
    private final String templateId;
    private final Resources resources;

    private SandboxWebUi(
            URI previewUrl, String sandboxId, String templateId, Resources resources) {
        this.previewUrl = previewUrl;
        this.sandboxId = sandboxId;
        this.templateId = templateId;
        this.resources = resources;
    }

    /** 浏览器一次性入口。请不要写入日志或持久化。 */
    public URI previewUrl() {
        return previewUrl;
    }

    public String sandboxId() {
        return sandboxId;
    }

    public String templateId() {
        return templateId;
    }

    @Override
    public void close() {
        resources.close();
    }

    static SandboxWebUi open(
            SandboxesClient sandboxes, PlatformHttp http, OfficialImage image, Options options) {
        Objects.requireNonNull(image, "image");
        if (image != OfficialImage.DEEPSEEK_HARNESS && image != OfficialImage.OPENCLAW) {
            throw new IllegalArgumentException("This image does not support a native Web UI preview");
        }

        Objects.requireNonNull(options, "options");
        String sandboxId = trimmed(options.sandboxId());
        String templateId = trimmed(options.readyTemplateId());
        String imageUrl = trimmed(options.imageUrl());
        boolean create = sandboxId.isEmpty();
        if (!imageUrl.isEmpty() && (!create || !templateId.isEmpty())) {
            throw new IllegalArgumentException("imageUrl can only be used when creating a template");
        }
        if (!create) {
            PlatformHttp.id(sandboxId);
        }
        if (!templateId.isEmpty()) {
            PlatformHttp.id(templateId);
        }
        String modelUrl = trimmed(options.modelBaseUrl());
        String model = trimmed(options.modelId());
        String key = trimmed(options.modelApiKey());
        String modelApi = trimmed(options.openClawModelApi());
        if (!create && (!modelUrl.isEmpty() || !model.isEmpty() || !key.isEmpty() || !modelApi.isEmpty())) {
            throw new IllegalArgumentException("Model settings can only be used when creating a Sandbox");
        }
        if (!modelApi.isEmpty() && (image != OfficialImage.OPENCLAW
                || !OpenClawWebUiBootstrap.MODEL_APIS.contains(modelApi))) {
            throw new IllegalArgumentException(
                    "openClawModelApi requires OpenClaw and must be openai-completions or anthropic-messages");
        }
        if (!model.isEmpty() && !model.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}")) {
            throw new IllegalArgumentException("modelId must be a model identifier of at most 128 characters");
        }
        if (modelUrl.isEmpty() && (!model.isEmpty() || !key.isEmpty() || !modelApi.isEmpty())) {
            throw new IllegalArgumentException("modelBaseUrl is required when configuring a model");
        }
        if (!modelUrl.isEmpty()) {
            modelUrl = PlatformHttp.httpBaseUrl(modelUrl, "modelBaseUrl");
            model = model.isEmpty() ? "qwen3.7-plus" : model;
        }

        checkNode();
        Resources resources = new Resources(new TemplatesClient(http));
        try {
            if (create) {
                if (templateId.isEmpty()) {
                    ModelConfig modelConfig = modelUrl.isEmpty() ? null : ModelConfig.builder()
                            .baseUrl(modelUrl).modelId(model).apiKey(key).build();
                    templateId = createTemplate(
                            resources, new AgentsClient(http), image, imageUrl, modelConfig);
                }
                resources.sandbox = sandboxes.create(SandboxCreateRequest.builder()
                        .templateId(templateId)
                        .secure(true)
                        .timeout(Duration.ofHours(1))
                        .metadata(Collections.singletonMap("purpose", image.imageName() + "-native-web-preview"))
                        .build());
                sandboxId = resources.sandbox.id();
            }
            SandboxHandle connected = sandboxes.connect(sandboxId);
            if (!create && !templateId.isEmpty() && !templateId.equals(connected.templateId())) {
                throw new IllegalArgumentException("Sandbox does not belong to readyTemplateId");
            }
            PreviewSandboxBootstrap.Route route = PreviewSandboxBootstrap.prepare(
                    connected.id(), connected.connection(), image, create, modelUrl, model, key, modelApi);
            URI uri = resources.startProxy(route, route.openClaw() && options.autoPairOpenClaw());
            return new SandboxWebUi(uri, connected.id(),
                    create ? templateId : connected.templateId(), resources);
        } catch (IOException | InterruptedException failure) {
            if (failure instanceof InterruptedException) {
                // 清理需要发送请求，先让清理逻辑执行，再恢复中断状态。
                Thread.interrupted();
            }
            SandboxApiException error = unavailable("Could not prepare the " + image.imageName() + " Web UI or start the local proxy");
            try {
                cleanAfterFailure(resources, error);
            } finally {
                if (failure instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
            throw error;
        } catch (RuntimeException failure) {
            cleanAfterFailure(resources, failure);
            throw failure;
        }
    }

    private static String createTemplate(
            Resources resources, AgentsClient agents, OfficialImage image, String imageUrl,
            ModelConfig modelConfig) {
        JsonNode compute = agents.templateConfig().path("default_compute");
        TemplateCreateRequest.Builder request = TemplateCreateRequest.builder()
                .name(image.imageName() + "-web-preview-" + UUID.randomUUID().toString().substring(0, 8))
                .image(image)
                .cpuCount(compute.path("cpu").asInt())
                .memoryMB(compute.path("memory_mib").asInt());
        if (!imageUrl.isEmpty()) {
            request.fromImage(imageUrl);
        }
        if (modelConfig != null) {
            // 新模板保存同一份模型配置，使管控台展示与实例实际使用的模型一致。
            request.modelConfig(modelConfig);
        }
        TemplateInfo template = resources.templates.create(request.build());
        resources.ownedTemplate = template.id();
        String build = template.buildId();
        if (build == null) {
            build = resources.templates.get(template.id()).buildId();
        }
        resources.templates.awaitReady(template.id(), build, Duration.ofMinutes(8));
        return template.id();
    }

    private static void cleanAfterFailure(Resources resources, RuntimeException failure) {
        try {
            resources.close();
        } catch (RuntimeException cleanup) {
            failure.addSuppressed(cleanup);
        }
    }

    private static void checkNode() {
        Process node = null;
        try {
            node = new ProcessBuilder("node", "--use-system-ca", "--version")
                    .redirectOutput(DISCARD_OUTPUT)
                    .redirectError(DISCARD_OUTPUT)
                    .start();
            if (node.waitFor(5, TimeUnit.SECONDS) && node.exitValue() == 0) {
                return;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // 前置检查只返回明确的本机依赖信息。
        } finally {
            if (node != null && node.isAlive()) {
                node.destroyForcibly();
            }
        }
        throw new SandboxApiException(0, "WEB_UI_NODE_UNAVAILABLE",
                "Install Node.js with --use-system-ca support and add it to PATH", null, null);
    }

    private static SandboxApiException unavailable(String message) {
        return new SandboxApiException(0, "WEB_UI_UNAVAILABLE", message, null, null);
    }

    private static String trimmed(String value) {
        return value == null ? "" : Java8.strip(value);
    }

    private static final class Resources implements AutoCloseable {
        private final TemplatesClient templates;
        private SandboxHandle sandbox;
        private String ownedTemplate;
        private Process proxy;
        private Path script;

        private Resources(TemplatesClient templates) {
            this.templates = templates;
        }

        private URI startProxy(PreviewSandboxBootstrap.Route route, boolean autoPair)
                throws IOException, InterruptedException {
            script = Files.createTempFile("sandbox-web-preview-", ".mjs");
            try (InputStream source = SandboxWebUi.class.getResourceAsStream("/sandbox/web-preview/preview.mjs")) {
                if (source == null) {
                    throw new IOException("Local preview resource is missing");
                }
                Files.copy(source, script, StandardCopyOption.REPLACE_EXISTING);
            }
            proxy = new ProcessBuilder("node", "--use-system-ca", script.toString())
                    .redirectError(DISCARD_OUTPUT)
                    .start();
            // Token 只经 stdin 传给本机代理，浏览器只获得本地的一次性入口。
            OutputStream input = proxy.getOutputStream();
            ObjectNode settings = PlatformHttp.JSON.createObjectNode()
                    .put("upstream", route.upstream().toString())
                    .put("loginToken", route.loginToken())
                    .put("openClaw", route.openClaw())
                    .put("autoPairOpenClaw", autoPair);
            settings.set("sandboxHeaders", PlatformHttp.JSON.valueToTree(route.headers()));
            input.write(PlatformHttp.JSON.writeValueAsBytes(settings));
            input.write('\n');
            input.flush();
            if (!autoPair) {
                input.close();
            }

            BufferedReader output = new BufferedReader(
                    new InputStreamReader(proxy.getInputStream(), StandardCharsets.UTF_8));
            FutureTask<String> ready = new FutureTask<>(output::readLine);
            SdkThreads.startDaemon("sandbox-preview-ready", ready);
            String address;
            try {
                address = ready.get(20, TimeUnit.SECONDS);
            } catch (TimeoutException | ExecutionException failure) {
                throw new IOException("Local preview startup did not complete");
            }
            if (address == null || !address.matches("http://127\\.0\\.0\\.1:[0-9]+/__preview/[A-Za-z0-9_-]+")) {
                throw new IOException("Local preview did not return a loopback URL");
            }
            if (autoPair) {
                // 只有本机代理确认收到当前浏览器的配对响应后才发出一次审批请求。
                SdkThreads.startDaemon("sandbox-preview-pairing",
                        () -> approvePairing(output, input, route.bootstrap()));
            } else {
                output.close();
            }
            return URI.create(address);
        }

        private static void approvePairing(
                BufferedReader proxyOutput, OutputStream proxyInput, PreviewSandboxBootstrap bootstrap) {
            try (BufferedReader output = proxyOutput; OutputStream input = proxyInput) {
                String requestId = output.readLine();
                if (requestId == null) {
                    return;
                }
                String result = "denied";
                try {
                    OpenClawWebUiBootstrap.approve(bootstrap, requestId);
                    result = "approved";
                } catch (IOException ignored) {
                    // 本机代理将原始 Gateway 拒绝响应交回页面。
                }
                input.write((result + "\n").getBytes(StandardCharsets.UTF_8));
                input.flush();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
                // 预览可能已关闭。
            }
        }

        @Override
        public synchronized void close() {
            if (proxy != null) {
                proxy.destroyForcibly();
                proxy = null;
            }
            try {
                if (sandbox != null) {
                    sandbox.release();
                    sandbox = null;
                }
                if (ownedTemplate != null) {
                    templates.delete(ownedTemplate);
                    ownedTemplate = null;
                }
            } finally {
                if (script != null) {
                    try {
                        Files.deleteIfExists(script);
                        script = null;
                    } catch (IOException ignored) {
                        // 该文件仅包含代理源码，连接凭据从未写入。
                    }
                }
            }
        }
    }
}
