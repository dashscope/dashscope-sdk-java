package com.alibaba.dashscope.agentstudio.sandbox;

import com.alibaba.dashscope.agentstudio.sandbox.agent.AgentsClient;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.alibaba.dashscope.agentstudio.sandbox.template.TemplateFilesClient;
import com.alibaba.dashscope.agentstudio.sandbox.template.TemplatesClient;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;

/** 线程安全的百炼 Sandbox SDK 入口。关闭客户端只释放本地连接。 */
public final class BailianSandboxClient implements AutoCloseable {
    private final PlatformHttp transport;
    private final AgentsClient agents;
    private final SandboxesClient sandboxes;
    private final TemplatesClient templates;
    private final TemplateFilesClient templateFiles;

    private BailianSandboxClient(Builder builder) {
        transport =
                new PlatformHttp(
                        builder.baseUrl,
                        builder.credential,
                        builder.requestTimeout,
                        builder.pollInterval);
        agents = new AgentsClient(transport);
        sandboxes = new SandboxesClient(transport);
        templates = new TemplatesClient(transport);
        templateFiles = new TemplateFilesClient(transport);
    }

    public static Builder builder() {
        return new Builder();
    }

    public AgentsClient agents() {
        return agents;
    }

    public SandboxesClient sandboxes() {
        return sandboxes;
    }

    public TemplatesClient templates() {
        return templates;
    }

    public TemplateFilesClient templateFiles() {
        return templateFiles;
    }

    @Override
    public void close() {
        transport.close();
    }

    public static final class Builder {
        private String baseUrl;
        private Supplier<String> credential = () -> null;
        private Duration requestTimeout = Duration.ofSeconds(30);
        private Duration pollInterval = Duration.ofMillis(350);

        private Builder() {}

        /** 百炼基础 URL，支持工作空间域名、兼容模式地址和代理路径。 */
        public Builder baseUrl(String value) {
            baseUrl = value;
            return this;
        }

        public Builder apiKey(String value) {
            credential = () -> value;
            return this;
        }

        public Builder credentialProvider(Supplier<String> value) {
            credential = Objects.requireNonNull(value, "credentialProvider");
            return this;
        }

        public Builder requestTimeout(Duration value) {
            requestTimeout = value;
            return this;
        }

        public Builder pollInterval(Duration value) {
            pollInterval = value;
            return this;
        }

        public BailianSandboxClient build() {
            return new BailianSandboxClient(this);
        }
    }
}
