// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.oss;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Public OSS upload helper ({@code client.oss()}): the same two-step flow the multimodal services
 * use internally — fetch a short-lived policy certificate, multipart the file to the upload host,
 * receive an {@code oss://} reference consumable by video/image/multimodal parameters. Pure
 * delegation to {@link OssUploader}; no new upload logic.
 */
public final class OssService {
  private final OssUploader uploader;

  public OssService(HttpTransport transport) {
    this.uploader = new OssUploader(transport);
  }

  /**
   * Fetch the policy certificate; reuse it across several uploads for one request (validity is
   * governed server-side; the SDK does not cache).
   */
  public OssUploader.Certificate certificate(String model) {
    return certificate(model, RequestOptions.NONE);
  }

  public OssUploader.Certificate certificate(String model, RequestOptions options) {
    requireModel(model);
    return uploader.certificate(model, options);
  }

  /** Upload one local file with a fresh certificate; returns the {@code oss://} reference. */
  public String upload(String model, Path file) {
    return upload(model, file, RequestOptions.NONE);
  }

  public String upload(String model, Path file, RequestOptions options) {
    requireModel(model);
    requireFile(file);
    return uploader.upload(model, file, options);
  }

  public String upload(String model, String file) {
    return upload(model, file, RequestOptions.NONE);
  }

  public String upload(String model, String file, RequestOptions options) {
    requireModel(model);
    if (file == null) {
      throw new IllegalArgumentException("file must not be null");
    }
    return upload(model, Paths.get(file), options);
  }

  /** Upload with a previously fetched certificate (no gateway round-trip for the policy). */
  public String uploadWithCertificate(OssUploader.Certificate cert, Path file) {
    requireCertificate(cert);
    requireFile(file);
    return uploader.uploadWithCertificate(cert, file);
  }

  public String uploadWithCertificate(OssUploader.Certificate cert, String file) {
    requireCertificate(cert);
    if (file == null) {
      throw new IllegalArgumentException("file must not be null");
    }
    return uploadWithCertificate(cert, Paths.get(file));
  }

  private static void requireModel(String model) {
    if (model == null || model.trim().isEmpty()) {
      throw new IllegalArgumentException("model must not be blank");
    }
  }

  private static void requireFile(Path file) {
    if (file == null) {
      throw new IllegalArgumentException("file must not be null");
    }
    if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
      throw new IllegalArgumentException("file does not exist or is not readable: " + file);
    }
  }

  private static void requireCertificate(OssUploader.Certificate cert) {
    if (cert == null) {
      throw new IllegalArgumentException("certificate must not be null");
    }
  }
}
