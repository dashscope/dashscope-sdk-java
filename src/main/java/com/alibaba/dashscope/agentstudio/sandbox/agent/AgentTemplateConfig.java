package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Official catalog and supported CPU/memory pairs for creating a personal template. */
public final class AgentTemplateConfig {
    private final List<Image> images;
    private final List<Compute> resourceConfigs;
    private final Compute defaultCompute;

    @JsonCreator
    public AgentTemplateConfig(
            @JsonProperty("images") List<Image> images,
            @JsonProperty("resourceConfigs") List<Compute> resourceConfigs,
            @JsonProperty("defaultCompute") Compute defaultCompute) {
        this.images = Java8.immutableList(images);
        this.resourceConfigs = Java8.immutableList(resourceConfigs);
        this.defaultCompute = defaultCompute;
    }

    @JsonProperty("images")
    public List<Image> images() {
        return images;
    }

    @JsonProperty("resourceConfigs")
    public List<Compute> resourceConfigs() {
        return resourceConfigs;
    }

    @JsonProperty("defaultCompute")
    public Compute defaultCompute() {
        return defaultCompute;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AgentTemplateConfig)) {
            return false;
        }
        AgentTemplateConfig that = (AgentTemplateConfig) other;
        return Objects.equals(images, that.images)
                && Objects.equals(resourceConfigs, that.resourceConfigs)
                && Objects.equals(defaultCompute, that.defaultCompute);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(images);
        hash = 31 * hash + Objects.hashCode(resourceConfigs);
        hash = 31 * hash + Objects.hashCode(defaultCompute);
        return hash;
    }

    @Override
    public String toString() {
        return "AgentTemplateConfig[images=" + images
                + ", resourceConfigs=" + resourceConfigs
                + ", defaultCompute=" + defaultCompute
                + ']';
    }

    public static final class Image {
        private final String name;
        private final String imageUrl;
        private final String harnessType;

        @JsonCreator
        public Image(
                @JsonProperty("name") String name,
                @JsonProperty("imageUrl") String imageUrl,
                @JsonProperty("harnessType") String harnessType) {
            this.name = name;
            this.imageUrl = imageUrl;
            this.harnessType = harnessType;
        }

        @JsonProperty("name")
        public String name() {
            return name;
        }

        @JsonProperty("imageUrl")
        public String imageUrl() {
            return imageUrl;
        }

        @JsonProperty("harnessType")
        public String harnessType() {
            return harnessType;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Image)) {
                return false;
            }
            Image that = (Image) other;
            return Objects.equals(name, that.name)
                    && Objects.equals(imageUrl, that.imageUrl)
                    && Objects.equals(harnessType, that.harnessType);
        }

        @Override
        public int hashCode() {
            int hash = Objects.hashCode(name);
            hash = 31 * hash + Objects.hashCode(imageUrl);
            hash = 31 * hash + Objects.hashCode(harnessType);
            return hash;
        }

        @Override
        public String toString() {
            return "Image[name=" + name
                    + ", imageUrl=" + imageUrl
                    + ", harnessType=" + harnessType
                    + ']';
        }
    }

    public static final class Compute {
        private final int cpu;
        private final int memoryMiB;

        @JsonCreator
        public Compute(
                @JsonProperty("cpu") int cpu,
                @JsonProperty("memoryMiB") int memoryMiB) {
            this.cpu = cpu;
            this.memoryMiB = memoryMiB;
        }

        @JsonProperty("cpu")
        public int cpu() {
            return cpu;
        }

        @JsonProperty("memoryMiB")
        public int memoryMiB() {
            return memoryMiB;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Compute)) {
                return false;
            }
            Compute that = (Compute) other;
            return cpu == that.cpu
                    && memoryMiB == that.memoryMiB;
        }

        @Override
        public int hashCode() {
            int hash = Integer.hashCode(cpu);
            hash = 31 * hash + Integer.hashCode(memoryMiB);
            return hash;
        }

        @Override
        public String toString() {
            return "Compute[cpu=" + cpu
                    + ", memoryMiB=" + memoryMiB
                    + ']';
        }

        static Compute from(JsonNode data) {
            if (data.isMissingNode() || data.isNull()) {
                return null;
            }
            if (!data.path("cpu").isIntegralNumber()
                    || !data.path("cpu").canConvertToInt()
                    || !data.path("memory_mib").isIntegralNumber()
                    || !data.path("memory_mib").canConvertToInt()
                    || data.path("cpu").intValue() <= 0
                    || data.path("memory_mib").intValue() <= 0) {
                throw PlatformHttp.invalid("Invalid response compute configuration");
            }
            return new Compute(data.path("cpu").intValue(), data.path("memory_mib").intValue());
        }
    }

    static AgentTemplateConfig from(JsonNode data) {
        JsonNode images = data.path("images");
        JsonNode resourceConfigs = data.path("resource_configs");
        if (!images.isArray() || !resourceConfigs.isArray()) {
            throw PlatformHttp.invalid("Missing template images or resource configurations");
        }
        ArrayList<Image> catalog = new ArrayList<>(images.size());
        for (JsonNode image : images) {
            catalog.add(new Image(
                    PlatformHttp.string(image, "name"),
                    PlatformHttp.string(image, "image_url"),
                    PlatformHttp.string(image, "harness_type")));
        }
        ArrayList<Compute> pairs = new ArrayList<>(resourceConfigs.size());
        for (JsonNode compute : resourceConfigs) {
            if (!compute.isObject()) {
                throw PlatformHttp.invalid("Invalid response resource configuration");
            }
            pairs.add(Compute.from(compute));
        }
        return new AgentTemplateConfig(catalog, pairs, Compute.from(data.path("default_compute")));
    }
}
