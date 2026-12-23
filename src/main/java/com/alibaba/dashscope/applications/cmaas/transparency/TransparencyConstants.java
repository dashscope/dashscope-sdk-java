/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas.transparency;

/** Constants shared by the transparency log implementation (port of {@code transparency.go}). */
public final class TransparencyConstants {

  public static final String RELEASE_MANIFEST_SCHEMA_VERSION = "1.0.0";
  public static final String DSSE_PAYLOAD_TYPE =
      "application/vnd.alibabacloud.confidential-computing.release+json";

  public static final String MEASUREMENT_TYPE_TD_SHIM = "tdx.td-shim";
  public static final String MEASUREMENT_TYPE_TD_KERNEL = "tdx.kernel";
  public static final String MEASUREMENT_TYPE_CMAAS_RUNTIME = "container.image.cmaas-runtime";

  public static final String VERIFICATION_MATERIAL_TYPE_PUBLIC_KEY = "public_key";

  public static final String LOG_TYPE_REKOR_V1 = "rekor-v1";
  public static final String SIGSTORE_REKOR_V1_LOG_URL = "https://rekor.sigstore.dev";
  public static final String OPENANOLIS_REKOR_V1_LOG_URL = "https://rekor.openanolis.cn";

  /** PEM-encoded public key of the Sigstore Rekor v1 instance. */
  public static final String SIGSTORE_REKOR_V1_PUB_KEY_PEM =
      "-----BEGIN PUBLIC KEY-----\n"
          + "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE2G2Y+2tabdTV5BcGiBIx0a9fAFwr\n"
          + "kBbmLSGtks4L3qX6yYY0zufBnhC8Ur/iy55GhWP/9A/bY2LhC30M9+RYtw==\n"
          + "-----END PUBLIC KEY-----\n";

  /** PEM-encoded public key of the OpenAnolis Rekor v1 instance. */
  public static final String OPENANOLIS_REKOR_V1_PUB_KEY_PEM =
      "-----BEGIN PUBLIC KEY-----\n"
          + "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEXQ2ngaAbWq3XILAb3ZlIpZ/AIdUj\n"
          + "kcjkZNjAeQmDGY9qqbNmT/eQZ1nBJw6vd6S0Rq5F9rb3oYLTNejEEhCd0A==\n"
          + "-----END PUBLIC KEY-----\n";

  /** PEM-encoded public key used for DSSE envelope signature verification. */
  public static final String LOG_ENTRY_PUB_KEY_PEM =
      "-----BEGIN PUBLIC KEY-----\n"
          + "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEsGjh0eIF22/JwEkRvU5KROvNsL/F\n"
          + "K6qP/kbKO0CoelOqRKJQuC9z0ruwyx12S94/m69+iaan0SKR1IJjIbbfHw==\n"
          + "-----END PUBLIC KEY-----\n";

  private TransparencyConstants() {}
}
