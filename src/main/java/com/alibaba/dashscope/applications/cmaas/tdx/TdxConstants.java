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

package com.alibaba.dashscope.applications.cmaas.tdx;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Port of {@code pkg/tdx/constants.go}. All constant names are preserved.
 *
 * <p>Go {@code uint16}/{@code uint8} constants become {@code int}, {@code uint32} become {@code
 * long}, byte slices become {@code byte[]}.
 */
public final class TdxConstants {

  private TdxConstants() {}

  // ------------------------------------------------------------------
  // TEE types aligned with Intel DCAP QVL constants
  // ------------------------------------------------------------------
  public static final int TEE_TYPE_SGX = 0x00000000;
  public static final int TEE_TYPE_TDX = 0x00000081;

  // TDX RTMR constants
  public static final int TDX_RTMR_COUNT = 4;
  public static final int TDX_RTMR_LENGTH_BY_BYTES = 48;
  public static final long TDX_RTMR1_INDEX = 2L;

  // Quote parse constants
  public static final int QUOTE_MIN_SIZE = 1020;

  public static final int BODY_SGX_ENCLAVE_REPORT_TYPE = 1;
  public static final int BODY_TD_REPORT10_TYPE = 2;
  public static final int BODY_TD_REPORT15_TYPE = 3;

  public static final int ECDSA_256_WITH_P256_CURVE = 2;
  public static final int ECDSA_384_WITH_P384_CURVE = 3;

  public static final int QUOTE_VERSION_3 = 3;
  public static final int QUOTE_VERSION_4 = 4;
  public static final int QUOTE_VERSION_5 = 5;

  // Quote verification constants
  public static final int EXPECTED_CERTIFICATE_COUNT_IN_PCK_CHAIN = 3;
  public static final int EXPECTED_CERTIFICATE_COUNT_IN_TCB_CHAIN = 2;

  /** Intel Root Public Key for non-SERVTD_ATTEST mode. */
  public static final byte[] INTEL_ROOT_PUB_KEY = {
    (byte) 0x04,
    (byte) 0x0b,
    (byte) 0xa9,
    (byte) 0xc4,
    (byte) 0xc0,
    (byte) 0xc0,
    (byte) 0xc8,
    (byte) 0x61,
    (byte) 0x93,
    (byte) 0xa3,
    (byte) 0xfe,
    (byte) 0x23,
    (byte) 0xd6,
    (byte) 0xb0,
    (byte) 0x2c,
    (byte) 0xda,
    (byte) 0x10,
    (byte) 0xa8,
    (byte) 0xbb,
    (byte) 0xd4,
    (byte) 0xe8,
    (byte) 0x8e,
    (byte) 0x48,
    (byte) 0xb4,
    (byte) 0x45,
    (byte) 0x85,
    (byte) 0x61,
    (byte) 0xa3,
    (byte) 0x6e,
    (byte) 0x70,
    (byte) 0x55,
    (byte) 0x25,
    (byte) 0xf5,
    (byte) 0x67,
    (byte) 0x91,
    (byte) 0x8e,
    (byte) 0x2e,
    (byte) 0xdc,
    (byte) 0x88,
    (byte) 0xe4,
    (byte) 0x0d,
    (byte) 0x86,
    (byte) 0x0b,
    (byte) 0xd0,
    (byte) 0xcc,
    (byte) 0x4e,
    (byte) 0xe2,
    (byte) 0x6a,
    (byte) 0xac,
    (byte) 0xc9,
    (byte) 0x88,
    (byte) 0xe5,
    (byte) 0x05,
    (byte) 0xa9,
    (byte) 0x53,
    (byte) 0x55,
    (byte) 0x8c,
    (byte) 0x45,
    (byte) 0x3f,
    (byte) 0x6b,
    (byte) 0x09,
    (byte) 0x04,
    (byte) 0xae,
    (byte) 0x73,
    (byte) 0x94,
  };

  // Collateral version constants as per DCAP QVL: sgx_qve_def.h:86-89
  public static final int QVE_COLLATERAL_VERSION1 = 0x1;
  public static final int QVE_COLLATERAL_VERSION3 = 0x3;
  public static final int QVE_COLLATERAL_VERSION31 = 0x00010003;
  public static final int QVE_COLLATERAL_VERSION4 = 0x4;

  // ------------------------------------------------------------------
  // Status enum (Intel DCAP QVL QuoteVerification.h:66-172)
  // ------------------------------------------------------------------
  public static final int STATUS_OK = 0;
  public static final int STATUS_UNSUPPORTED_CERT_FORMAT = 1;
  public static final int STATUS_SGX_ROOT_CA_MISSING = 2;
  public static final int STATUS_SGX_ROOT_CA_INVALID = 3;
  public static final int STATUS_SGX_ROOT_CA_INVALID_EXTENSIONS = 4;
  public static final int STATUS_SGX_ROOT_CA_INVALID_ISSUER = 5;
  public static final int STATUS_SGX_ROOT_CA_UNTRUSTED = 6;
  public static final int STATUS_SGX_INTERMEDIATE_CA_MISSING = 7;
  public static final int STATUS_SGX_INTERMEDIATE_CA_INVALID = 8;
  public static final int STATUS_SGX_INTERMEDIATE_CA_INVALID_EXTENSIONS = 9;
  public static final int STATUS_SGX_INTERMEDIATE_CA_INVALID_ISSUER = 10;
  public static final int STATUS_SGX_INTERMEDIATE_CA_REVOKED = 11;
  public static final int STATUS_SGX_PCK_MISSING = 12;
  public static final int STATUS_SGX_PCK_INVALID = 13;
  public static final int STATUS_SGX_PCK_INVALID_EXTENSIONS = 14;
  public static final int STATUS_SGX_PCK_INVALID_ISSUER = 15;
  public static final int STATUS_SGX_PCK_REVOKED = 16;
  public static final int STATUS_TRUSTED_ROOT_CA_INVALID = 17;
  public static final int STATUS_SGX_PCK_CERT_CHAIN_UNTRUSTED = 18;
  public static final int STATUS_SGX_TCB_INFO_UNSUPPORTED_FORMAT = 19;
  public static final int STATUS_SGX_TCB_INFO_INVALID = 20;
  public static final int STATUS_TCB_INFO_INVALID_SIGNATURE = 21;
  public static final int STATUS_SGX_TCB_SIGNING_CERT_MISSING = 22;
  public static final int STATUS_SGX_TCB_SIGNING_CERT_INVALID = 23;
  public static final int STATUS_SGX_TCB_SIGNING_CERT_INVALID_EXTENSIONS = 24;
  public static final int STATUS_SGX_TCB_SIGNING_CERT_INVALID_ISSUER = 25;
  public static final int STATUS_SGX_TCB_SIGNING_CERT_CHAIN_UNTRUSTED = 26;
  public static final int STATUS_SGX_TCB_SIGNING_CERT_REVOKED = 27;
  public static final int STATUS_SGX_CRL_UNSUPPORTED_FORMAT = 28;
  public static final int STATUS_SGX_CRL_UNKNOWN_ISSUER = 29;
  public static final int STATUS_SGX_CRL_INVALID = 30;
  public static final int STATUS_SGX_CRL_INVALID_EXTENSIONS = 31;
  public static final int STATUS_SGX_CRL_INVALID_SIGNATURE = 32;
  public static final int STATUS_SGX_CA_CERT_UNSUPPORTED_FORMAT = 33;
  public static final int STATUS_SGX_CA_CERT_INVALID = 34;
  public static final int STATUS_TRUSTED_ROOT_CA_UNSUPPORTED_FORMAT = 35;
  public static final int STATUS_MISSING_PARAMETERS = 36;
  public static final int STATUS_UNSUPPORTED_QUOTE_FORMAT = 37;
  public static final int STATUS_UNSUPPORTED_PCK_CERT_FORMAT = 38;
  public static final int STATUS_INVALID_PCK_CERT = 39;
  public static final int STATUS_UNSUPPORTED_PCK_RL_FORMAT = 40;
  public static final int STATUS_INVALID_PCK_CRL = 41;
  public static final int STATUS_UNSUPPORTED_TCB_INFO_FORMAT = 42;
  public static final int STATUS_PCK_REVOKED = 43;
  public static final int STATUS_TCB_INFO_MISMATCH = 44;
  public static final int STATUS_TCB_OUT_OF_DATE = 45;
  public static final int STATUS_TCB_REVOKED = 46;
  public static final int STATUS_TCB_CONFIGURATION_NEEDED = 47;
  public static final int STATUS_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED = 48;
  public static final int STATUS_TCB_NOT_SUPPORTED = 49;
  public static final int STATUS_TCB_UNRECOGNIZED_STATUS = 50;
  public static final int STATUS_UNSUPPORTED_QE_CERTIFICATION = 51;
  public static final int STATUS_INVALID_QE_CERTIFICATION_DATA_SIZE = 52;
  public static final int STATUS_UNSUPPORTED_QE_CERTIFICATION_DATA_TYPE = 53;
  public static final int STATUS_PCK_CERT_MISMATCH = 54;
  public static final int STATUS_INVALID_QE_REPORT_SIGNATURE = 55;
  public static final int STATUS_INVALID_QE_REPORT_DATA = 56;
  public static final int STATUS_INVALID_QUOTE_SIGNATURE = 57;
  public static final int STATUS_SGX_QE_IDENTITY_UNSUPPORTED_FORMAT = 58;
  public static final int STATUS_SGX_QE_IDENTITY_INVALID = 59;
  public static final int STATUS_SGX_QE_IDENTITY_INVALID_SIGNATURE = 60;
  public static final int STATUS_SGX_ENCLAVE_REPORT_UNSUPPORTED_FORMAT = 61;
  public static final int STATUS_SGX_ENCLAVE_IDENTITY_UNSUPPORTED_FORMAT = 62;
  public static final int STATUS_SGX_ENCLAVE_IDENTITY_INVALID = 63;
  public static final int STATUS_SGX_ENCLAVE_IDENTITY_UNSUPPORTED_VERSION = 64;
  public static final int STATUS_SGX_ENCLAVE_IDENTITY_OUT_OF_DATE = 65;
  public static final int STATUS_SGX_ENCLAVE_REPORT_MISCSELECT_MISMATCH = 66;
  public static final int STATUS_SGX_ENCLAVE_REPORT_ATTRIBUTES_MISMATCH = 67;
  public static final int STATUS_SGX_ENCLAVE_REPORT_MRENCLAVE_MISMATCH = 68;
  public static final int STATUS_SGX_ENCLAVE_REPORT_MRSIGNER_MISMATCH = 69;
  public static final int STATUS_SGX_ENCLAVE_REPORT_ISVPRODID_MISMATCH = 70;
  public static final int STATUS_SGX_ENCLAVE_REPORT_ISVSVN_OUT_OF_DATE = 71;
  public static final int STATUS_UNSUPPORTED_QE_IDENTITY_FORMAT = 72;
  public static final int STATUS_QE_IDENTITY_OUT_OF_DATE = 73;
  public static final int STATUS_QE_IDENTITY_MISMATCH = 74;
  public static final int STATUS_SGX_TCB_INFO_EXPIRED = 75;
  public static final int STATUS_SGX_ENCLAVE_IDENTITY_INVALID_SIGNATURE = 76;
  public static final int STATUS_INVALID_PARAMETER = 77;
  public static final int STATUS_SGX_PCK_CERT_CHAIN_EXPIRED = 78;
  public static final int STATUS_SGX_CRL_EXPIRED = 79;
  public static final int STATUS_SGX_SIGNING_CERT_CHAIN_EXPIRED = 80;
  public static final int STATUS_SGX_ENCLAVE_IDENTITY_EXPIRED = 81;
  public static final int STATUS_TCB_SW_HARDENING_NEEDED = 82;
  public static final int STATUS_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED = 83;
  public static final int STATUS_SGX_ENCLAVE_REPORT_ISVSVN_REVOKED = 84;
  public static final int STATUS_TDX_MODULE_MISMATCH = 85;
  public static final int STATUS_SGX_ENCLAVE_REPORT_ISVSVN_NOT_SUPPORTED = 86;
  public static final int STATUS_TCB_TD_RELAUNCH_ADVISED = 87;
  public static final int STATUS_TCB_TD_RELAUNCH_ADVISED_CONFIGURATION_NEEDED = 88;

  // ------------------------------------------------------------------
  // QvResultType (uint32 -> long)
  // ------------------------------------------------------------------
  public static final long SGX_QL_QV_RESULT_OK = 0x0000L;
  public static final long TEE_QV_RESULT_OK = 0x0000L;
  public static final long SGX_QL_QV_RESULT_MIN = 0xA001L;
  public static final long TEE_QV_RESULT_MIN = 0xA001L;
  public static final long SGX_QL_QV_RESULT_CONFIG_NEEDED = 0xA001L;
  public static final long TEE_QV_RESULT_CONFIG_NEEDED = 0xA001L;
  public static final long SGX_QL_QV_RESULT_OUT_OF_DATE = 0xA002L;
  public static final long TEE_QV_RESULT_OUT_OF_DATE = 0xA002L;
  public static final long SGX_QL_QV_RESULT_OUT_OF_DATE_CONFIG_NEEDED = 0xA003L;
  public static final long TEE_QV_RESULT_OUT_OF_DATE_CONFIG_NEEDED = 0xA003L;
  public static final long SGX_QL_QV_RESULT_INVALID_SIGNATURE = 0xA004L;
  public static final long TEE_QV_RESULT_INVALID_SIGNATURE = 0xA004L;
  public static final long SGX_QL_QV_RESULT_REVOKED = 0xA005L;
  public static final long TEE_QV_RESULT_REVOKED = 0xA005L;
  public static final long SGX_QL_QV_RESULT_UNSPECIFIED = 0xA006L;
  public static final long TEE_QV_RESULT_UNSPECIFIED = 0xA006L;
  public static final long SGX_QL_QV_RESULT_SW_HARDENING_NEEDED = 0xA007L;
  public static final long TEE_QV_RESULT_SW_HARDENING_NEEDED = 0xA007L;
  public static final long SGX_QL_QV_RESULT_CONFIG_AND_SW_HARDENING_NEEDED = 0xA008L;
  public static final long TEE_QV_RESULT_CONFIG_AND_SW_HARDENING_NEEDED = 0xA008L;
  public static final long SGX_QL_QV_RESULT_TD_RELAUNCH_ADVISED = 0xA009L;
  public static final long TEE_QV_RESULT_TD_RELAUNCH_ADVISED = 0xA009L;
  public static final long SGX_QL_QV_RESULT_TD_RELAUNCH_ADVISED_CONFIG_NEEDED = 0xA00AL;
  public static final long TEE_QV_RESULT_TD_RELAUNCH_ADVISED_CONFIG_NEEDED = 0xA00AL;
  public static final long SGX_QL_QV_RESULT_MAX = 0xA0FFL;
  public static final long TEE_QV_RESULT_MAX = 0xA0FFL;

  // ------------------------------------------------------------------
  // QuoteErrType (uint32 -> long)
  // ------------------------------------------------------------------
  public static final long SGX_QL_SUCCESS = 0x00000000L;
  public static final long SGX_QL_ERROR_UNEXPECTED = 0x0000E001L;
  public static final long SGX_QL_ERROR_INVALID_PARAMETER = 0x0000E002L;
  public static final long SGX_QL_QUOTE_CERTIFICATION_DATA_UNSUPPORTED = 0x0000E01CL;
  public static final long SGX_QL_QUOTE_FORMAT_UNSUPPORTED = 0x0000E01DL;
  public static final long SGX_QL_QE_REPORT_INVALID_SIGNATURE = 0x0000E01FL;
  public static final long SGX_QL_QE_REPORT_UNSUPPORTED_FORMAT = 0x0000E020L;
  public static final long SGX_QL_PCK_CERT_UNSUPPORTED_FORMAT = 0x0000E021L;
  public static final long SGX_QL_PCK_CERT_CHAIN_ERROR = 0x0000E022L;
  public static final long SGX_QL_TCBINFO_UNSUPPORTED_FORMAT = 0x0000E023L;
  public static final long SGX_QL_TCBINFO_MISMATCH = 0x0000E024L;
  public static final long SGX_QL_QEIDENTITY_UNSUPPORTED_FORMAT = 0x0000E025L;
  public static final long SGX_QL_QEIDENTITY_MISMATCH = 0x0000E026L;
  public static final long SGX_QL_TCB_OUT_OF_DATE = 0x0000E027L;
  public static final long SGX_QL_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED = 0x0000E028L;
  public static final long SGX_QL_SGX_ENCLAVE_IDENTITY_OUT_OF_DATE = 0x0000E029L;
  public static final long SGX_QL_SGX_ENCLAVE_REPORT_ISVSVN_OUT_OF_DATE = 0x0000E02AL;
  public static final long SGX_QL_QE_IDENTITY_OUT_OF_DATE = 0x0000E02BL;
  public static final long SGX_QL_SGX_TCB_INFO_EXPIRED = 0x0000E02CL;
  public static final long SGX_QL_SGX_PCK_CERT_CHAIN_EXPIRED = 0x0000E02DL;
  public static final long SGX_QL_SGX_CRL_EXPIRED = 0x0000E02EL;
  public static final long SGX_QL_SGX_SIGNING_CERT_CHAIN_EXPIRED = 0x0000E02FL;
  public static final long SGX_QL_SGX_ENCLAVE_IDENTITY_EXPIRED = 0x0000E030L;
  public static final long SGX_QL_PCK_REVOKED = 0x0000E031L;
  public static final long SGX_QL_TCB_REVOKED = 0x0000E032L;
  public static final long SGX_QL_TCB_CONFIGURATION_NEEDED = 0x0000E033L;
  public static final long SGX_QL_UNABLE_TO_GET_COLLATERAL = 0x0000E034L;
  public static final long SGX_QL_CRL_UNSUPPORTED_FORMAT = 0x0000E038L;
  public static final long SGX_QL_QEIDENTITY_CHAIN_ERROR = 0x0000E039L;
  public static final long SGX_QL_TCBINFO_CHAIN_ERROR = 0x0000E03AL;
  public static final long SGX_QL_TCB_SW_HARDENING_NEEDED = 0x0000E03CL;
  public static final long SGX_QL_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED = 0x0000E03DL;
  public static final long SGX_QL_COLLATERAL_VERSION_NOT_SUPPORTED = 0x0000E053L;
  public static final long SGX_QL_TDX_MODULE_MISMATCH = 0x0000E060L;
  public static final long SGX_QL_TCB_NOT_SUPPORTED = 0x0000E066L;
  public static final long SGX_QL_RESULT_INVALID_SIGNATURE = 0x0000E068L;

  // ------------------------------------------------------------------
  // TCBStatus (Go: TCBStatusOK, TCBStatusUpToDate, ...)
  // ------------------------------------------------------------------
  public static final int TCBStatusOK = 0;
  public static final int TCBStatusUpToDate = 1;
  public static final int TCBStatusSWHardeningNeeded = 2;
  public static final int TCBStatusConfigurationNeeded = 3;
  public static final int TCBStatusConfigurationAndSWHardeningNeeded = 4;
  public static final int TCBStatusOutOfDate = 5;
  public static final int TCBStatusOutOfDateConfigurationNeeded = 6;
  public static final int TCBStatusRevoked = 7;
  public static final int TCBStatusInvalid = 8;

  // TCB Status string constants as per Intel DCAP QVL: TcbStatus.h:52-78
  public static final String TCB_STATUS_UP_TO_DATE = "UpToDate";
  public static final String TCB_STATUS_CONFIGURATION_NEEDED = "ConfigurationNeeded";
  public static final String TCB_STATUS_OUT_OF_DATE = "OutOfDate";
  public static final String TCB_STATUS_OUT_OF_DATE_CONFIGURATION_NEEDED =
      "OutOfDateConfigurationNeeded";
  public static final String TCB_STATUS_REVOKED = "Revoked";
  public static final String TCB_STATUS_SW_HARDENING_NEEDED = "SWHardeningNeeded";
  public static final String TCB_STATUS_CONFIGURATION_AND_SW_HARDENING_NEEDED =
      "ConfigurationAndSWHardeningNeeded";

  // Error message constants for verification failures.
  public static final String ERROR_INVALID_QUOTE_FORMAT = "invalid quote format";
  public static final String ERROR_UNSUPPORTED_QUOTE_VERSION = "unsupported quote version";
  public static final String ERROR_UNSUPPORTED_TEE_TYPE = "unsupported TEE type";
  public static final String ERROR_INVALID_SIGNATURE = "invalid quote signature";
  public static final String ERROR_CERTIFICATE_CHAIN_VALIDATION =
      "certificate chain validation failed";
  public static final String ERROR_CERTIFICATE_REVOKED = "certificate is revoked";
  public static final String ERROR_CERTIFICATE_EXPIRED = "certificate is expired";
  public static final String ERROR_INVALID_TCB_LEVEL = "invalid TCB level";
  public static final String ERROR_NETWORK_ERROR = "network error during verification";
  public static final String ERROR_INTERNAL_ERROR = "internal error during verification";

  // Certificate type identifiers based on Common Name patterns
  public static final String SGX_ROOT_CA_CN_PHRASE = "SGX Root CA";
  public static final String SGX_INTERMEDIATE_CN_PHRASE = "CA";
  public static final String SGX_PCK_CN_PHRASE = "SGX PCK Certificate";
  public static final String SGX_TCB_SIGNING_CN_PHRASE = "SGX TCB Signing";

  // Certification data types
  public static final int PCK_ID_PLAIN_PPID = 1;
  public static final int PCK_ID_ENCRYPTED_PPID_2048 = 2;
  public static final int PCK_ID_ENCRYPTED_PPID_3072 = 3;
  public static final int PCK_ID_PCK_CERTIFICATE = 4;
  public static final int PCK_ID_PCK_CERT_CHAIN = 5;
  public static final int PCK_ID_QE_REPORT_CERTIFICATION_DATA = 6;

  // ------------------------------------------------------------------
  // Event log constants
  // ------------------------------------------------------------------
  public static final long EV_PREBOOT_CERT = 0;
  public static final long EV_POST_CODE = 1;
  public static final long EV_UNUSED = 2;
  public static final long EV_NO_ACTION = 3;
  public static final long EV_SEPARATOR = 4;
  public static final long EV_ACTION = 5;
  public static final long EV_EVENT_TAG = 6;
  public static final long EV_S_CRTM_CONTENTS = 7;
  public static final long EV_S_CRTM_VERSION = 8;
  public static final long EV_CPU_MICROCODE = 9;
  public static final long EV_PLATFORM_CONFIG_FLAGS = 10;
  public static final long EV_TABLE_OF_DEVICES = 11;
  public static final long EV_COMPACT_HASH = 12;
  public static final long EV_IPL = 13;
  public static final long EV_IPL_PARTITION_DATA = 14;
  public static final long EV_NONHOST_CODE = 15;
  public static final long EV_NONHOST_CONFIG = 16;
  public static final long EV_NONHOST_INFO = 17;
  public static final long EV_OMIT_BOOT_DEVICE_EVENTS = 18;

  public static final long EV_EFI_EVENT_BASE = 0x80000000L;
  public static final long EV_EFI_VARIABLE_DRIVER_CONFIG = 0x80000001L;
  public static final long EV_EFI_VARIABLE_BOOT = 0x80000002L;
  public static final long EV_EFI_BOOT_SERVICES_APPLICATION = 0x80000003L;
  public static final long EV_EFI_BOOT_SERVICES_DRIVER = 0x80000004L;
  public static final long EV_EFI_RUNTIME_SERVICES_DRIVER = 0x80000005L;
  public static final long EV_EFI_GPT_EVENT = 0x80000006L;
  public static final long EV_EFI_ACTION = 0x80000007L;
  public static final long EV_EFI_PLATFORM_FIRMWARE_BLOB = 0x80000008L;
  public static final long EV_EFI_HANDOFF_TABLES = 0x80000009L;
  public static final long EV_EFI_PLATFORM_FIRMWARE_BLOB2 = 0x8000000AL;
  public static final long EV_EFI_HANDOFF_TABLES2 = 0x8000000BL;
  public static final long EV_EFI_HCRTM_EVENT = 0x8000000CL;
  public static final long EV_EFI_VARIABLE_AUTHORITY = 0x800000E0L;
  public static final long EV_EFI_SPDM_FIRMWARE_BLOB = 0x800000E1L;
  public static final long EV_EFI_SPDM_FIRMWARE_CONFIG = 0x800000E2L;
  public static final long EV_EFI_SPDM_DEVICE_BLOB = 0x800000E1L;
  public static final long EV_EFI_SPDM_DEVICE_CONFIG = 0x800000E2L;

  public static final int AAEL_TAG_ID = 0x4141454C;
  public static final int AAEL_TAGGED_EVENT_HEADER_SIZE = 8;

  public static final String AAEL_KANGAROO_DOMAIN = "alibabacloud.com";
  public static final String AAEL_GPU_ATTESTATION_OPERATION = "gpu/attestation";
  public static final String AAEL_KANGAROO_PULL_IMAGE_OPERATION = "kangaroo/pull-image";

  // ------------------------------------------------------------------
  // SHA384 digest constants for special cases
  // ------------------------------------------------------------------
  public static final byte[] SHA384_DIGEST_ONE = {
    (byte) 141, (byte) 44, (byte) 232, (byte) 125, (byte) 134, (byte) 245, (byte) 95, (byte) 207,
    (byte) 171, (byte) 119, (byte) 10, (byte) 4, (byte) 123, (byte) 9, (byte) 13, (byte) 162,
    (byte) 50, (byte) 112, (byte) 250, (byte) 32, (byte) 104, (byte) 50, (byte) 223, (byte) 234,
    (byte) 126, (byte) 12, (byte) 148, (byte) 111, (byte) 255, (byte) 69, (byte) 31, (byte) 129,
    (byte) 154, (byte) 221, (byte) 36, (byte) 35, (byte) 116, (byte) 190, (byte) 85, (byte) 27,
    (byte) 13, (byte) 99, (byte) 24, (byte) 237, (byte) 108, (byte) 125, (byte) 65, (byte) 216
  };
  public static final byte[] SHA384_DIGEST_ZERO = {
    (byte) 190, (byte) 192, (byte) 33, (byte) 180, (byte) 243, (byte) 104, (byte) 227, (byte) 6,
    (byte) 145, (byte) 52, (byte) 224, (byte) 18, (byte) 194, (byte) 180, (byte) 48, (byte) 112,
    (byte) 131, (byte) 211, (byte) 169, (byte) 189, (byte) 210, (byte) 6, (byte) 226, (byte) 78,
    (byte) 95, (byte) 13, (byte) 134, (byte) 225, (byte) 61, (byte) 102, (byte) 54, (byte) 101,
    (byte) 89, (byte) 51, (byte) 236, (byte) 43, (byte) 65, (byte) 52, (byte) 101, (byte) 150,
    (byte) 104, (byte) 23, (byte) 169, (byte) 194, (byte) 8, (byte) 161, (byte) 23, (byte) 23
  };

  // IPL keyword constants for event log parsing
  public static final byte[] IPL_KEYWORD_MOK_LIST_TRUSTED_BYES =
      new byte[] {'M', 'o', 'k', 'L', 'i', 's', 't', 'T', 'r', 'u', 's', 't', 'e', 'd', 0};
  public static final byte[] IPL_KEYWORD_KERNEL_CMDLINE =
      new byte[] {'k', 'e', 'r', 'n', 'e', 'l', '_', 'c', 'm', 'd', 'l', 'i', 'n', 'e'};
  public static final byte[] IPL_KEYWORD_MODULE_CMDLINE =
      new byte[] {'m', 'o', 'd', 'u', 'l', 'e', '_', 'c', 'm', 'd', 'l', 'i', 'n', 'e'};
  public static final byte[] IPL_KEYWORD_GRUB_CMDLINE =
      new byte[] {'g', 'r', 'u', 'b', '_', 'c', 'm', 'd'};
  public static final byte[] IPL_KEYWORD_GRUB_LINUXEFI =
      new byte[] {'g', 'r', 'u', 'b', '_', 'l', 'i', 'n', 'u', 'x', 'e', 'f', 'i'};
  public static final byte[] IPL_KEYWORD_GRUB_KERNEL_CMDLINE =
      new byte[] {
        'g', 'r', 'u', 'b', '_', 'k', 'e', 'r', 'n', 'e', 'l', '_', 'c', 'm', 'd', 'l', 'i', 'n',
        'e'
      };
  public static final byte[] IPL_KEYWORD_MOK_LIST =
      new byte[] {'M', 'o', 'k', 'L', 'i', 's', 't', 0};
  public static final byte[] IPL_KEYWORD_MOK_LISTX =
      new byte[] {'M', 'o', 'k', 'L', 'i', 's', 't', 'X', 0};

  // Intel QE Vendor ID: 939A7233-F79C-4CA9-940A-0DB3957F0607
  public static final byte[] INTEL_QE_VENDOR_ID = {
    (byte) 0x93, (byte) 0x9A, (byte) 0x72, (byte) 0x33, (byte) 0xF7, (byte) 0x9C, (byte) 0x4C,
        (byte) 0xA9,
    (byte) 0x94, (byte) 0x0A, (byte) 0x0D, (byte) 0xB3, (byte) 0x95, (byte) 0x7F, (byte) 0x06,
        (byte) 0x07
  };

  // EnclaveID
  public static final String EnclaveIDQE = "QE";
  public static final String EnclaveIDTDQE = "TD_QE";

  // ------------------------------------------------------------------
  // Intel SGX extension OIDs (represented as int[])
  // ------------------------------------------------------------------
  public static final int[] OIDSGXExtension = {1, 2, 840, 113741, 1, 13, 1};
  public static final int[] OIDSGXPlatformInstanceID = {1, 2, 840, 113741, 1, 13, 1, 6};
  public static final int[] OIDSGXFmspc = {1, 2, 840, 113741, 1, 13, 1, 4};
  public static final int[] OIDSGXPceid = {1, 2, 840, 113741, 1, 13, 1, 3};
  public static final int[] OIDSGXTcb = {1, 2, 840, 113741, 1, 13, 1, 2};
  public static final int[] OIDSGXCpuSvn = {1, 2, 840, 113741, 1, 13, 1, 2, 18};
  public static final int[] OIDSGXPceSvn = {1, 2, 840, 113741, 1, 13, 1, 2, 17};
  public static final int[] OIDSGXConfiguration = {1, 2, 840, 113741, 1, 13, 1, 7};
  public static final int[] OIDSGXDynamicPlatform = {1, 2, 840, 113741, 1, 13, 1, 7, 1};
  public static final int[] OIDSGXCachedKeys = {1, 2, 840, 113741, 1, 13, 1, 7, 2};
  public static final int[] OIDSGXSmtEnabled = {1, 2, 840, 113741, 1, 13, 1, 7, 3};

  public static final int[] OIDSGXTcbComp01 = {1, 2, 840, 113741, 1, 13, 1, 2, 1};
  public static final int[] OIDSGXTcbComp02 = {1, 2, 840, 113741, 1, 13, 1, 2, 2};
  public static final int[] OIDSGXTcbComp03 = {1, 2, 840, 113741, 1, 13, 1, 2, 3};
  public static final int[] OIDSGXTcbComp04 = {1, 2, 840, 113741, 1, 13, 1, 2, 4};
  public static final int[] OIDSGXTcbComp05 = {1, 2, 840, 113741, 1, 13, 1, 2, 5};
  public static final int[] OIDSGXTcbComp06 = {1, 2, 840, 113741, 1, 13, 1, 2, 6};
  public static final int[] OIDSGXTcbComp07 = {1, 2, 840, 113741, 1, 13, 1, 2, 7};
  public static final int[] OIDSGXTcbComp08 = {1, 2, 840, 113741, 1, 13, 1, 2, 8};
  public static final int[] OIDSGXTcbComp09 = {1, 2, 840, 113741, 1, 13, 1, 2, 9};
  public static final int[] OIDSGXTcbComp10 = {1, 2, 840, 113741, 1, 13, 1, 2, 10};
  public static final int[] OIDSGXTcbComp11 = {1, 2, 840, 113741, 1, 13, 1, 2, 11};
  public static final int[] OIDSGXTcbComp12 = {1, 2, 840, 113741, 1, 13, 1, 2, 12};
  public static final int[] OIDSGXTcbComp13 = {1, 2, 840, 113741, 1, 13, 1, 2, 13};
  public static final int[] OIDSGXTcbComp14 = {1, 2, 840, 113741, 1, 13, 1, 2, 14};
  public static final int[] OIDSGXTcbComp15 = {1, 2, 840, 113741, 1, 13, 1, 2, 15};
  public static final int[] OIDSGXTcbComp16 = {1, 2, 840, 113741, 1, 13, 1, 2, 16};

  // ------------------------------------------------------------------
  // TCB status maps
  // ------------------------------------------------------------------
  public static final Map<String, Integer> TCB_STATUS_MAP;

  static {
    Map<String, Integer> map = new HashMap<>();
    map.put(TCB_STATUS_UP_TO_DATE, STATUS_OK);
    map.put(TCB_STATUS_REVOKED, STATUS_TCB_REVOKED);
    map.put(TCB_STATUS_CONFIGURATION_NEEDED, STATUS_TCB_CONFIGURATION_NEEDED);
    map.put(TCB_STATUS_OUT_OF_DATE, STATUS_TCB_OUT_OF_DATE);
    map.put(
        TCB_STATUS_OUT_OF_DATE_CONFIGURATION_NEEDED, STATUS_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED);
    map.put(TCB_STATUS_SW_HARDENING_NEEDED, STATUS_TCB_SW_HARDENING_NEEDED);
    map.put(
        TCB_STATUS_CONFIGURATION_AND_SW_HARDENING_NEEDED,
        STATUS_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED);
    TCB_STATUS_MAP = Collections.unmodifiableMap(map);
  }

  public static final Set<String> ValidTCBInfoStatuses;

  static {
    Set<String> set = new HashSet<>();
    set.add(TCB_STATUS_UP_TO_DATE);
    set.add(TCB_STATUS_OUT_OF_DATE);
    set.add(TCB_STATUS_CONFIGURATION_NEEDED);
    set.add(TCB_STATUS_REVOKED);
    set.add(TCB_STATUS_OUT_OF_DATE_CONFIGURATION_NEEDED);
    set.add(TCB_STATUS_SW_HARDENING_NEEDED);
    set.add(TCB_STATUS_CONFIGURATION_AND_SW_HARDENING_NEEDED);
    ValidTCBInfoStatuses = Collections.unmodifiableSet(set);
  }

  public static final Set<String> ValidModuleTCBStatuses;

  static {
    Set<String> set = new HashSet<>();
    set.add(TCB_STATUS_UP_TO_DATE);
    set.add(TCB_STATUS_OUT_OF_DATE);
    set.add(TCB_STATUS_REVOKED);
    ValidModuleTCBStatuses = Collections.unmodifiableSet(set);
  }

  // Debug environment variable
  public static final String DEBUG_ENV = "CMAAS_DEBUG";
}
