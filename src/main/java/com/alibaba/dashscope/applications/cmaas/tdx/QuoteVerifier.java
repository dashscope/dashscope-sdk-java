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

import com.alibaba.dashscope.applications.cmaas.CmaasErrors;
import com.alibaba.dashscope.applications.cmaas.utils.CmaasHttpClientFactory;
import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.cert.CRL;
import java.security.cert.CertificateFactory;
import java.security.cert.X509CRL;
import java.security.cert.X509CRLEntry;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import okhttp3.OkHttpClient;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.ASN1Primitive;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Port of {@code pkg/tdx/verifier.go}. Verifies TDX/SGX ECDSA quotes. */
public class QuoteVerifier {

  private static final boolean DEBUG_ENABLED = "true".equals(System.getenv(TdxConstants.DEBUG_ENV));
  private static final Logger LOGGER = LoggerFactory.getLogger(QuoteVerifier.class);

  private static final Map<CollateralKey, CollateralProvider> SHARED_COLLATERAL_PROVIDERS =
      new ConcurrentHashMap<>();

  private final CollateralProviderInterface collateralProvider;

  public QuoteVerifier(String pccsUrl) {
    this(pccsUrl, null);
  }

  /**
   * Creates a verifier whose PCCS collateral is fetched over {@code baseClient} (or the SDK default
   * when {@code null}). Providers are shared per (PCCS URL, transport) pair.
   */
  public QuoteVerifier(String pccsUrl, OkHttpClient baseClient) {
    String providerURL = CollateralProvider.resolvePCCSURL(pccsUrl);
    OkHttpClient effective =
        baseClient != null ? baseClient : CmaasHttpClientFactory.getOkHttpClient();
    CollateralKey key = new CollateralKey(providerURL, effective);
    CollateralProvider provider = SHARED_COLLATERAL_PROVIDERS.get(key);
    if (provider == null) {
      CollateralProvider created = new CollateralProvider(providerURL, effective);
      CollateralProvider existing = SHARED_COLLATERAL_PROVIDERS.putIfAbsent(key, created);
      provider = existing != null ? existing : created;
    }
    this.collateralProvider = provider;
  }

  /** Cache key: collateral belongs to one PCCS URL and one transport instance. */
  private static final class CollateralKey {
    private final String providerURL;
    private final OkHttpClient client;

    CollateralKey(String providerURL, OkHttpClient client) {
      this.providerURL = providerURL;
      this.client = client;
    }

    @Override
    public boolean equals(Object o) {
      if (this == o) {
        return true;
      }
      if (!(o instanceof CollateralKey)) {
        return false;
      }
      CollateralKey other = (CollateralKey) o;
      return providerURL.equals(other.providerURL) && client == other.client;
    }

    @Override
    public int hashCode() {
      return 31 * providerURL.hashCode() + System.identityHashCode(client);
    }
  }

  // ------------------------------------------------------------------
  // Main verification entry point
  // ------------------------------------------------------------------

  /**
   * Verifies a TDX quote. Never returns null. Verification failures are reported through {@link
   * QuoteVerificationOutcome#getErrorType()} or the result's {@code qvResult}; this method only
   * throws for truly exceptional internal errors.
   */
  public QuoteVerificationOutcome verifyQuote(byte[] quote) {
    VerificationResult result = new VerificationResult();
    result.setCollateralExpStatus(1);
    result.setQvResult(TdxConstants.SGX_QL_QV_RESULT_UNSPECIFIED);

    TdxEcdsaQuote parsedQuote;
    try {
      parsedQuote = TdxParser.parseQuote(quote);
    } catch (Exception e) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_ERROR_INVALID_PARAMETER);
    }

    Collateral collateral;
    try {
      collateral = collateralProvider.getCollateral(parsedQuote);
    } catch (Exception e) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_UNABLE_TO_GET_COLLATERAL);
    }

    long expirationCheckDate = System.currentTimeMillis() / 1000L;
    if (quote == null
        || quote.length < TdxConstants.QUOTE_MIN_SIZE
        || collateral == null
        || expirationCheckDate <= 0) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_ERROR_INVALID_PARAMETER);
    }

    if (collateral.getVersion() != TdxConstants.QVE_COLLATERAL_VERSION1
        && collateral.getVersion() != TdxConstants.QVE_COLLATERAL_VERSION3
        && collateral.getVersion() != TdxConstants.QVE_COLLATERAL_VERSION31
        && collateral.getVersion() != TdxConstants.QVE_COLLATERAL_VERSION4) {
      return new QuoteVerificationOutcome(
          result, TdxConstants.SGX_QL_COLLATERAL_VERSION_NOT_SUPPORTED);
    }

    result.setParsedQuote(parsedQuote);

    long ret = TdxConstants.SGX_QL_ERROR_INVALID_PARAMETER;
    int collateralVerificationRes = TdxConstants.STATUS_SGX_ENCLAVE_REPORT_MRSIGNER_MISMATCH;

    EcdsaCertChain certChain;
    try {
      certChain = extractChainFromQuote(parsedQuote);
    } catch (TdxException e) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_PCK_CERT_UNSUPPORTED_FORMAT);
    }
    if (certChain == null) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_PCK_CERT_UNSUPPORTED_FORMAT);
    }

    TcbInfoWithSignature tcbInfoWithSignature;
    TcbInfo tcbInfo;
    try {
      tcbInfoWithSignature = Json.fromJson(collateral.getTcbInfo(), TcbInfoWithSignature.class);
      byte[] rawTcbInfo = JsonRawUtils.extractTopLevelField(collateral.getTcbInfo(), "tcbInfo");
      if (rawTcbInfo == null) {
        return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_TCBINFO_UNSUPPORTED_FORMAT);
      }
      tcbInfoWithSignature.setRawTcbInfo(rawTcbInfo);
      tcbInfo = Json.fromJson(rawTcbInfo, TcbInfo.class);
    } catch (Exception e) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_TCBINFO_UNSUPPORTED_FORMAT);
    }

    QeIdentityWithSignature qeIdentityWithSignature;
    QeIdentity qeIdentity;
    try {
      qeIdentityWithSignature =
          Json.fromJson(collateral.getQeIdentity(), QeIdentityWithSignature.class);
      byte[] rawEnclaveIdentity =
          JsonRawUtils.extractTopLevelField(collateral.getQeIdentity(), "enclaveIdentity");
      if (rawEnclaveIdentity == null) {
        return new QuoteVerificationOutcome(
            result, TdxConstants.SGX_QL_QEIDENTITY_UNSUPPORTED_FORMAT);
      }
      qeIdentityWithSignature.setRawEnclaveIdentity(rawEnclaveIdentity);
      qeIdentity = Json.fromJson(rawEnclaveIdentity, QeIdentity.class);
    } catch (Exception e) {
      return new QuoteVerificationOutcome(
          result, TdxConstants.SGX_QL_QEIDENTITY_UNSUPPORTED_FORMAT);
    }

    try {
      validateCertChainLength(certChain);
    } catch (TdxException e) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR);
    }

    X509CRL[] crls;
    try {
      crls = parseAndCombineCrls(collateral);
    } catch (TdxException e) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_CRL_UNSUPPORTED_FORMAT);
    }

    if (certChain.getRootCA() == null) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR);
    }

    PublicKey rootPubKeyFromCert = certChain.getRootCA().getPublicKey();
    if (rootPubKeyFromCert == null) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR);
    }
    if (rootPubKeyFromCert instanceof ECPublicKey) {
      ECPublicKey ecKey = (ECPublicKey) rootPubKeyFromCert;
      byte[] pubKeyBytes = uncompressedPublicKey(ecKey);
      if (!TdxParser.toHex(pubKeyBytes)
          .equalsIgnoreCase(TdxParser.toHex(TdxConstants.INTEL_ROOT_PUB_KEY))) {
        return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR);
      }
    } else {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR);
    }

    DatesResult datesResult = getCollateralDates(certChain, tcbInfo, qeIdentity, collateral, crls);
    if (datesResult.error != TdxConstants.SGX_QL_SUCCESS) {
      return new QuoteVerificationOutcome(result, datesResult.error);
    }
    CollateralDates collateralDates = datesResult.dates;

    long earliestExpirationDate = collateralDates.getEarliestExpirationDate();
    if (earliestExpirationDate <= expirationCheckDate) {
      result.setCollateralExpStatus(1);
    } else {
      result.setCollateralExpStatus(0);
    }

    collateralVerificationRes =
        sgxAttestationVerifyPCKCertificate(
            certChain, crls, certChain.getRootCA(), expirationCheckDate);
    if (collateralVerificationRes != TdxConstants.STATUS_OK) {
      debugf(
          "PCK certificate verification failed with status: %d (0x%04X)",
          collateralVerificationRes, collateralVerificationRes);
      if (isExpirationError(collateralVerificationRes)) {
        result.setCollateralExpStatus(1);
      } else {
        ret = statusToQuoteErr(collateralVerificationRes);
        return new QuoteVerificationOutcome(result, ret);
      }
    }

    EcdsaCertChain tcbSigningChain;
    try {
      tcbSigningChain = SgxCertUtils.parseCertChain(collateral.getTcbInfoIssuerChain());
    } catch (TdxException e) {
      debugf("TCB Info signing chain parsing failed: %s", e.getMessage());
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR);
    }
    collateralVerificationRes =
        sgxAttestationVerifyTCBInfo(
            tcbInfoWithSignature,
            tcbInfo,
            tcbSigningChain,
            crls[0],
            certChain.getRootCA(),
            expirationCheckDate);
    if (collateralVerificationRes != TdxConstants.STATUS_OK) {
      if (isExpirationError(collateralVerificationRes)) {
        result.setCollateralExpStatus(1);
      } else {
        ret = statusToQuoteErr(collateralVerificationRes);
        return new QuoteVerificationOutcome(result, ret);
      }
    }

    EcdsaCertChain qeIdentitySigningChain;
    try {
      qeIdentitySigningChain = SgxCertUtils.parseCertChain(collateral.getQeIdentityIssuerChain());
    } catch (TdxException e) {
      return new QuoteVerificationOutcome(result, TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR);
    }
    collateralVerificationRes =
        sgxAttestationVerifyEnclaveIdentity(
            qeIdentityWithSignature,
            qeIdentity,
            qeIdentitySigningChain,
            crls[0],
            certChain.getRootCA(),
            expirationCheckDate);
    if (collateralVerificationRes != TdxConstants.STATUS_OK) {
      if (isExpirationError(collateralVerificationRes)) {
        result.setCollateralExpStatus(1);
      } else {
        ret = statusToQuoteErr(collateralVerificationRes);
        return new QuoteVerificationOutcome(result, ret);
      }
    }

    collateralVerificationRes =
        sgxAttestationVerifyQuote(quote, crls[1], certChain.getPCKCert(), tcbInfo, qeIdentity);
    result.setQvResult(statusToQvResult(collateralVerificationRes));

    if (isNonTerminalError(collateralVerificationRes)) {
      ret = TdxConstants.SGX_QL_SUCCESS;
    } else {
      ret = statusToQuoteErr(collateralVerificationRes);
    }

    if (ret == TdxConstants.SGX_QL_SUCCESS) {
      try {
        SupplementalData supplementalData =
            setQuoteSupplementalData(
                tcbInfo, qeIdentity, certChain, parsedQuote, collateralDates, crls);
        result.setSupplementalData(supplementalData);
        result.setSupplementalDataBuf(packSupplementalData(supplementalData));
      } catch (RuntimeException ignored) {
        // Supplemental data is optional; matches Intel QVL behavior.
      }
    }

    if (ret != TdxConstants.SGX_QL_SUCCESS) {
      result.setQvResult(TdxConstants.SGX_QL_QV_RESULT_UNSPECIFIED);
    }

    return new QuoteVerificationOutcome(result, ret);
  }

  // ------------------------------------------------------------------
  // Certificate chain / PCK verification
  // ------------------------------------------------------------------

  private int sgxAttestationVerifyPCKCertificate(
      EcdsaCertChain certChain,
      X509CRL[] crls,
      X509Certificate rootCert,
      long expirationCheckDate) {
    if (certChain == null || rootCert == null) {
      return TdxConstants.STATUS_INVALID_PARAMETER;
    }
    if (crls == null || crls.length < 2 || crls[0] == null || crls[1] == null) {
      return TdxConstants.STATUS_UNSUPPORTED_CERT_FORMAT;
    }
    try {
      validateCertChainLength(certChain);
    } catch (TdxException e) {
      return TdxConstants.STATUS_UNSUPPORTED_CERT_FORMAT;
    }
    return verifyPCKCertificateChain(certChain, crls, rootCert, expirationCheckDate);
  }

  private int verifyPCKCertificateChain(
      EcdsaCertChain chain, X509CRL[] crls, X509Certificate rootCert, long expirationCheckDate) {
    if (chain == null || rootCert == null) {
      return TdxConstants.STATUS_INVALID_PARAMETER;
    }
    if (crls.length < 2 || crls[0] == null || crls[1] == null) {
      return TdxConstants.STATUS_UNSUPPORTED_CERT_FORMAT;
    }

    if (chain.getRootCA() == null) {
      return TdxConstants.STATUS_SGX_ROOT_CA_MISSING;
    }
    if (!SgxCertUtils.commonName(chain.getRootCA()).contains(TdxConstants.SGX_ROOT_CA_CN_PHRASE)) {
      return TdxConstants.STATUS_SGX_ROOT_CA_MISSING;
    }

    X509Certificate intermediateCA = SgxCertUtils.getIntermediateCert(chain);
    if (intermediateCA == null) {
      return TdxConstants.STATUS_SGX_INTERMEDIATE_CA_MISSING;
    }
    if (!SgxCertUtils.commonName(intermediateCA)
        .contains(TdxConstants.SGX_INTERMEDIATE_CN_PHRASE)) {
      return TdxConstants.STATUS_SGX_INTERMEDIATE_CA_MISSING;
    }

    if (verifyPckCertificateCN(chain.getPCKCert()) != TdxConstants.STATUS_OK) {
      return TdxConstants.STATUS_SGX_PCK_MISSING;
    }

    int signatureStatus = verifyCertificateSignatures(chain);
    if (signatureStatus != TdxConstants.STATUS_OK) {
      return signatureStatus;
    }

    if (!SgxCertUtils.subjectString(rootCert).equals(SgxCertUtils.issuerString(rootCert))) {
      return TdxConstants.STATUS_TRUSTED_ROOT_CA_INVALID;
    }
    if (!java.util.Arrays.equals(rootCert.getSignature(), chain.getRootCA().getSignature())) {
      return TdxConstants.STATUS_SGX_PCK_CERT_CHAIN_UNTRUSTED;
    }

    X509CRL rootCaCrl = crls[0];
    X509CRL intermediateCrl = crls[1];

    if (!crlIssuerString(rootCaCrl).equals(SgxCertUtils.subjectString(chain.getRootCA()))) {
      return TdxConstants.STATUS_SGX_CRL_UNKNOWN_ISSUER;
    }
    if (!crlSignatureValid(rootCaCrl, chain.getRootCA())) {
      return TdxConstants.STATUS_SGX_CRL_INVALID_SIGNATURE;
    }
    if (!crlIssuerString(intermediateCrl).equals(SgxCertUtils.subjectString(intermediateCA))) {
      return TdxConstants.STATUS_SGX_CRL_UNKNOWN_ISSUER;
    }
    if (!crlSignatureValid(intermediateCrl, intermediateCA)) {
      return TdxConstants.STATUS_SGX_CRL_INVALID_SIGNATURE;
    }

    if (isRevoked(rootCaCrl, intermediateCA)) {
      return TdxConstants.STATUS_SGX_INTERMEDIATE_CA_REVOKED;
    }
    if (isRevoked(intermediateCrl, chain.getPCKCert())) {
      debugf("PCK Certificate revoked by Intermediate CA CRL in verifyPCKCertificateChain");
      return TdxConstants.STATUS_SGX_PCK_REVOKED;
    }

    Date checkTime = new Date(expirationCheckDate * 1000L);
    if (checkTime.after(chain.getRootCA().getNotAfter())) {
      return TdxConstants.STATUS_SGX_PCK_CERT_CHAIN_EXPIRED;
    }
    if (checkTime.after(intermediateCA.getNotAfter())) {
      return TdxConstants.STATUS_SGX_PCK_CERT_CHAIN_EXPIRED;
    }
    if (checkTime.after(chain.getPCKCert().getNotAfter())) {
      return TdxConstants.STATUS_SGX_PCK_CERT_CHAIN_EXPIRED;
    }

    if (crlNextUpdate(rootCaCrl) == null || checkTime.after(crlNextUpdate(rootCaCrl))) {
      return TdxConstants.STATUS_SGX_CRL_EXPIRED;
    }
    if (crlNextUpdate(intermediateCrl) == null || checkTime.after(crlNextUpdate(intermediateCrl))) {
      return TdxConstants.STATUS_SGX_CRL_EXPIRED;
    }

    return TdxConstants.STATUS_OK;
  }

  private int sgxAttestationVerifyTCBInfo(
      TcbInfoWithSignature tcbInfoWithSignature,
      TcbInfo tcbInfo,
      EcdsaCertChain tcbInfoIssuerChain,
      X509CRL rootCaCrl,
      X509Certificate rootCert,
      long expirationCheckDate) {
    if (tcbInfoWithSignature == null
        || tcbInfoWithSignature.getSignature() == null
        || tcbInfoWithSignature.getSignature().isEmpty()
        || tcbInfo == null
        || tcbInfoIssuerChain == null
        || rootCaCrl == null
        || rootCert == null) {
      return TdxConstants.STATUS_UNSUPPORTED_CERT_FORMAT;
    }

    if (tcbInfoIssuerChain.getCertificates().size()
        != TdxConstants.EXPECTED_CERTIFICATE_COUNT_IN_TCB_CHAIN) {
      return TdxConstants.STATUS_UNSUPPORTED_CERT_FORMAT;
    }

    int status = verifyTCBSigningChain(tcbInfoIssuerChain, rootCaCrl, rootCert);
    if (status != TdxConstants.STATUS_OK) {
      debugf("TCB signing chain verification failed with status: %d (0x%04X)", status, status);
      return status;
    }

    status =
        verifyCollateralSignature(
            tcbInfoWithSignature.getSignature(),
            tcbInfoWithSignature.getRawTcbInfo(),
            tcbInfoIssuerChain);
    if (status != TdxConstants.STATUS_OK) {
      return status;
    }

    Date checkTime = new Date(expirationCheckDate * 1000L);
    X509Certificate rootCa = tcbInfoIssuerChain.getRootCA();
    if (checkTime.after(rootCa.getNotAfter())) {
      return TdxConstants.STATUS_SGX_SIGNING_CERT_CHAIN_EXPIRED;
    }
    X509Certificate tcbSigningCert = tcbInfoIssuerChain.getTopMostCert();
    if (checkTime.after(tcbSigningCert.getNotAfter())) {
      return TdxConstants.STATUS_SGX_SIGNING_CERT_CHAIN_EXPIRED;
    }
    if (crlNextUpdate(rootCaCrl) == null || checkTime.after(crlNextUpdate(rootCaCrl))) {
      return TdxConstants.STATUS_SGX_CRL_EXPIRED;
    }

    if (tcbInfo.getNextUpdate() == null || tcbInfo.getNextUpdate().isEmpty()) {
      return TdxConstants.STATUS_SGX_TCB_INFO_EXPIRED;
    }
    Long nextUpdate = parseRfc3339(tcbInfo.getNextUpdate());
    if (nextUpdate == null) {
      return TdxConstants.STATUS_SGX_TCB_INFO_EXPIRED;
    }
    if (checkTime.getTime() / 1000L > nextUpdate) {
      return TdxConstants.STATUS_SGX_TCB_INFO_EXPIRED;
    }

    return TdxConstants.STATUS_OK;
  }

  private int verifyTCBSigningChain(
      EcdsaCertChain chain, X509CRL rootCaCrl, X509Certificate trustedRoot) {
    if (chain == null || rootCaCrl == null || trustedRoot == null) {
      return TdxConstants.STATUS_INVALID_PARAMETER;
    }

    X509Certificate rootCert = chain.getRootCA();
    if (rootCert == null) {
      debugf("Root CA is nil in verifyTCBSigningChain");
      return TdxConstants.STATUS_SGX_ROOT_CA_MISSING;
    }
    if (!SgxCertUtils.commonName(rootCert).contains(TdxConstants.SGX_ROOT_CA_CN_PHRASE)) {
      debugf("Root CA CN does not contain required phrase: %s", SgxCertUtils.commonName(rootCert));
      return TdxConstants.STATUS_SGX_ROOT_CA_MISSING;
    }
    if (!SgxCertUtils.subjectString(rootCert).equals(SgxCertUtils.issuerString(rootCert))) {
      return TdxConstants.STATUS_SGX_ROOT_CA_INVALID_ISSUER;
    }
    if (!certSignatureValid(rootCert, rootCert)) {
      return TdxConstants.STATUS_SGX_ROOT_CA_INVALID_ISSUER;
    }

    X509Certificate tcbSigningCert = chain.getTopMostCert();
    if (tcbSigningCert == null) {
      return TdxConstants.STATUS_SGX_TCB_SIGNING_CERT_MISSING;
    }
    if (!SgxCertUtils.commonName(tcbSigningCert).contains(TdxConstants.SGX_TCB_SIGNING_CN_PHRASE)) {
      debugf("TCB Signing Cert CN: %s", SgxCertUtils.commonName(tcbSigningCert));
      return TdxConstants.STATUS_SGX_TCB_SIGNING_CERT_MISSING;
    }
    if (!SgxCertUtils.issuerString(tcbSigningCert).equals(SgxCertUtils.subjectString(rootCert))) {
      return TdxConstants.STATUS_SGX_TCB_SIGNING_CERT_INVALID_ISSUER;
    }
    if (!certSignatureValid(tcbSigningCert, rootCert)) {
      return TdxConstants.STATUS_SGX_TCB_SIGNING_CERT_INVALID_ISSUER;
    }

    if (!crlIssuerString(rootCaCrl).equals(SgxCertUtils.subjectString(rootCert))) {
      return TdxConstants.STATUS_SGX_CRL_UNKNOWN_ISSUER;
    }
    if (!crlSignatureValid(rootCaCrl, rootCert)) {
      return TdxConstants.STATUS_SGX_CRL_INVALID_SIGNATURE;
    }

    if (isRevoked(rootCaCrl, tcbSigningCert)) {
      debugf("TCB Signing Certificate revoked in verifyTCBSigningChain");
      return TdxConstants.STATUS_SGX_TCB_SIGNING_CERT_REVOKED;
    }

    if (!SgxCertUtils.subjectString(trustedRoot).equals(SgxCertUtils.issuerString(trustedRoot))) {
      return TdxConstants.STATUS_TRUSTED_ROOT_CA_INVALID;
    }
    if (!java.util.Arrays.equals(trustedRoot.getSignature(), rootCert.getSignature())) {
      return TdxConstants.STATUS_SGX_TCB_SIGNING_CERT_CHAIN_UNTRUSTED;
    }

    return TdxConstants.STATUS_OK;
  }

  private int verifyCollateralSignature(
      String signature, byte[] infoBody, EcdsaCertChain certChain) {
    if (certChain == null) {
      return TdxConstants.STATUS_INVALID_PARAMETER;
    }
    byte[] signatureBytes;
    try {
      signatureBytes = hexDecode(signature);
    } catch (RuntimeException e) {
      return TdxConstants.STATUS_TCB_INFO_INVALID_SIGNATURE;
    }

    X509Certificate tcbSigningCert = certChain.getTopMostCert();
    if (tcbSigningCert == null) {
      debugf("TCB signing certificate is nil in verifyCollateralSignature");
      return TdxConstants.STATUS_TCB_INFO_INVALID_SIGNATURE;
    }
    PublicKey publicKey = tcbSigningCert.getPublicKey();
    if (!(publicKey instanceof ECPublicKey)) {
      return TdxConstants.STATUS_TCB_INFO_INVALID_SIGNATURE;
    }
    if (!EcdsaVerifier.verifyEcdsaSignature((ECPublicKey) publicKey, infoBody, signatureBytes)) {
      return TdxConstants.STATUS_TCB_INFO_INVALID_SIGNATURE;
    }
    return TdxConstants.STATUS_OK;
  }

  private int sgxAttestationVerifyEnclaveIdentity(
      QeIdentityWithSignature qeIdentityWithSignature,
      QeIdentity qeIdentity,
      EcdsaCertChain qeIdentitySigningChain,
      X509CRL rootCaCrl,
      X509Certificate rootCert,
      long expirationCheckDate) {
    if (qeIdentityWithSignature == null
        || qeIdentityWithSignature.getSignature() == null
        || qeIdentityWithSignature.getSignature().isEmpty()
        || qeIdentity == null
        || qeIdentitySigningChain == null
        || rootCaCrl == null
        || rootCert == null) {
      return TdxConstants.STATUS_UNSUPPORTED_CERT_FORMAT;
    }

    if (qeIdentitySigningChain.getCertificates().size()
        != TdxConstants.EXPECTED_CERTIFICATE_COUNT_IN_TCB_CHAIN) {
      return TdxConstants.STATUS_UNSUPPORTED_CERT_FORMAT;
    }

    int status = verifyTCBSigningChain(qeIdentitySigningChain, rootCaCrl, rootCert);
    if (status != TdxConstants.STATUS_OK) {
      return status;
    }

    status =
        verifyCollateralSignature(
            qeIdentityWithSignature.getSignature(),
            qeIdentityWithSignature.getRawEnclaveIdentity(),
            qeIdentitySigningChain);
    if (status != TdxConstants.STATUS_OK) {
      return status;
    }

    Date checkTime = new Date(expirationCheckDate * 1000L);
    X509Certificate rootCa = qeIdentitySigningChain.getRootCA();
    if (checkTime.after(rootCa.getNotAfter())) {
      return TdxConstants.STATUS_SGX_SIGNING_CERT_CHAIN_EXPIRED;
    }
    X509Certificate tcbSigningCert = qeIdentitySigningChain.getTopMostCert();
    if (checkTime.after(tcbSigningCert.getNotAfter())) {
      return TdxConstants.STATUS_SGX_SIGNING_CERT_CHAIN_EXPIRED;
    }
    if (crlNextUpdate(rootCaCrl) == null || checkTime.after(crlNextUpdate(rootCaCrl))) {
      return TdxConstants.STATUS_SGX_CRL_EXPIRED;
    }

    if (qeIdentity.getNextUpdate() == null || qeIdentity.getNextUpdate().isEmpty()) {
      return TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_EXPIRED;
    }
    Long nextUpdate = parseRfc3339(qeIdentity.getNextUpdate());
    if (nextUpdate == null) {
      return TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_EXPIRED;
    }
    if (checkTime.getTime() / 1000L > nextUpdate) {
      return TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_EXPIRED;
    }

    return TdxConstants.STATUS_OK;
  }

  // ------------------------------------------------------------------
  // Quote verification
  // ------------------------------------------------------------------

  private int sgxAttestationVerifyQuote(
      byte[] quote,
      X509CRL pckCrl,
      X509Certificate pckCert,
      TcbInfo tcbInfo,
      QeIdentity qeIdentity) {
    if (quote == null || pckCrl == null || pckCert == null || tcbInfo == null) {
      return TdxConstants.STATUS_MISSING_PARAMETERS;
    }

    TdxEcdsaQuote parsedQuote;
    try {
      parsedQuote = TdxParser.parseQuote(quote);
    } catch (TdxException e) {
      return TdxConstants.STATUS_UNSUPPORTED_QUOTE_FORMAT;
    }
    if (!validate(parsedQuote)) {
      return TdxConstants.STATUS_UNSUPPORTED_QUOTE_FORMAT;
    }

    int status = verifyPckCertificateCN(pckCert);
    if (status != TdxConstants.STATUS_OK) {
      return status;
    }
    status = verifyPckCrlIssuer(pckCrl, pckCert);
    if (status != TdxConstants.STATUS_OK) {
      return status;
    }
    status = checkPckCertificateRevocation(pckCrl, pckCert);
    if (status != TdxConstants.STATUS_OK) {
      return status;
    }

    if (tcbInfo.getVersion() != 2 && tcbInfo.getVersion() != 3) {
      return TdxConstants.STATUS_UNSUPPORTED_TCB_INFO_FORMAT;
    }
    if (tcbInfo.getVersion() == 3
        && !"TDX".equals(tcbInfo.getID())
        && !"SGX".equals(tcbInfo.getID())) {
      return TdxConstants.STATUS_UNSUPPORTED_TCB_INFO_FORMAT;
    }

    if (qeIdentity != null) {
      if (qeIdentity.getVersion() != 2) {
        return TdxConstants.STATUS_UNSUPPORTED_QE_IDENTITY_FORMAT;
      }
      if (!"QE".equals(qeIdentity.getID())
          && !"QVE".equals(qeIdentity.getID())
          && !"TD_QE".equals(qeIdentity.getID())) {
        return TdxConstants.STATUS_UNSUPPORTED_QE_IDENTITY_FORMAT;
      }
      if (len(qeIdentity.getMiscSelect()) != 8
          || len(qeIdentity.getMiscSelectMask()) != 8
          || len(qeIdentity.getAttributes()) != 32
          || len(qeIdentity.getAttributesMask()) != 32
          || len(qeIdentity.getMrSigner()) != 64
          || qeIdentity.getTcbLevels() == null
          || qeIdentity.getTcbLevels().isEmpty()) {
        return TdxConstants.STATUS_UNSUPPORTED_QE_IDENTITY_FORMAT;
      }
    }

    if (tcbInfo.getVersion() >= 3) {
      if ("TDX".equals(tcbInfo.getID())) {
        if (parsedQuote.getHeader().getTeeType() != TdxConstants.TEE_TYPE_TDX) {
          return TdxConstants.STATUS_TCB_INFO_MISMATCH;
        }
      } else if ("SGX".equals(tcbInfo.getID())) {
        if (parsedQuote.getHeader().getTeeType() != TdxConstants.TEE_TYPE_SGX) {
          return TdxConstants.STATUS_TCB_INFO_MISMATCH;
        }
      } else {
        return TdxConstants.STATUS_TCB_INFO_MISMATCH;
      }
    } else {
      if (parsedQuote.getHeader().getTeeType() == TdxConstants.TEE_TYPE_TDX) {
        return TdxConstants.STATUS_TCB_INFO_MISMATCH;
      }
    }

    byte[] fmspcFromCert;
    byte[] pceIdFromCert;
    try {
      byte[][] extensions = SgxCertUtils.extractSgxExtensions(pckCert);
      fmspcFromCert = extensions[0];
      pceIdFromCert = extensions[1];
    } catch (TdxException e) {
      return TdxConstants.STATUS_INVALID_PCK_CERT;
    }

    byte[] fmspcFromTcb;
    byte[] pceIdFromTcb;
    try {
      fmspcFromTcb = hexDecode(tcbInfo.getFmspc());
    } catch (RuntimeException e) {
      return TdxConstants.STATUS_UNSUPPORTED_TCB_INFO_FORMAT;
    }
    try {
      pceIdFromTcb = hexDecode(tcbInfo.getPceId());
    } catch (RuntimeException e) {
      return TdxConstants.STATUS_UNSUPPORTED_TCB_INFO_FORMAT;
    }

    if (!java.util.Arrays.equals(fmspcFromTcb, fmspcFromCert)) {
      return TdxConstants.STATUS_TCB_INFO_MISMATCH;
    }
    if (!java.util.Arrays.equals(pceIdFromTcb, pceIdFromCert)) {
      return TdxConstants.STATUS_TCB_INFO_MISMATCH;
    }

    if (pckCert.getPublicKey() == null) {
      return TdxConstants.STATUS_INVALID_PCK_CERT;
    }
    if (!(pckCert.getPublicKey() instanceof ECPublicKey)) {
      return TdxConstants.STATUS_INVALID_PCK_CERT;
    }

    TcbInfo.TdxModuleIdentity tdxModuleIdentity = null;
    if (tcbInfo.getVersion() >= 3 && "TDX".equals(tcbInfo.getID())) {
      TcbInfo.TdxModule tdxModule = tcbInfo.getTdxModule();
      if (tdxModule == null) {
        tdxModule = new TcbInfo.TdxModule();
      }
      byte[] quoteMrSignerSeam;
      byte[] quoteSeamAttributes;

      Object report = parsedQuote.getReport();
      if (report instanceof TdReport10) {
        quoteMrSignerSeam = ((TdReport10) report).getMrSignerSeam();
        quoteSeamAttributes = ((TdReport10) report).getSeamAttributes();
      } else if (report instanceof TdReport15) {
        quoteMrSignerSeam = ((TdReport15) report).getMrSignerSeam();
        quoteSeamAttributes = ((TdReport15) report).getSeamAttributes();
      } else {
        return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
      }

      byte[] teeTcbSvn;
      try {
        teeTcbSvn = extractTeeTcbSvn(parsedQuote);
      } catch (TdxException e) {
        return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
      }
      if (teeTcbSvn.length < 2) {
        return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
      }
      int tdxModuleVersion = teeTcbSvn[1] & 0xff;

      byte[] tdxModuleMrSigner;
      byte[] tdxModuleAttributes;
      try {
        tdxModuleMrSigner = hexDecode(tdxModule.getMrSigner());
      } catch (RuntimeException e) {
        return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
      }
      try {
        tdxModuleAttributes = hexDecode(tdxModule.getAttributes());
      } catch (RuntimeException e) {
        return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
      }
      try {
        hexDecode(tdxModule.getAttributesMask());
      } catch (RuntimeException e) {
        return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
      }

      if (parsedQuote.getHeader().getVersion() > TdxConstants.QUOTE_VERSION_3
          && tdxModuleVersion > 0) {
        tdxModuleIdentity =
            findTdxModuleIdentity(tcbInfo.getTdxModuleIdentities(), tdxModuleVersion);
        if (tdxModuleIdentity == null) {
          debugf("TDX Module Identity not found for version %d", tdxModuleVersion);
          return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
        }
        try {
          tdxModuleMrSigner = hexDecode(tdxModuleIdentity.getMrSigner());
          tdxModuleAttributes = hexDecode(tdxModuleIdentity.getAttributes());
          hexDecode(tdxModuleIdentity.getAttributesMask());
        } catch (RuntimeException e) {
          return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
        }
      }

      if (quoteMrSignerSeam.length != tdxModuleMrSigner.length) {
        return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
      }
      if (!java.util.Arrays.equals(quoteMrSignerSeam, tdxModuleMrSigner)) {
        return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
      }

      if (tdxModuleAttributes.length != quoteSeamAttributes.length) {
        return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
      }
      for (int i = 0; i < quoteSeamAttributes.length; i++) {
        if (quoteSeamAttributes[i] != 0 || quoteSeamAttributes[i] != tdxModuleAttributes[i]) {
          return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
        }
      }
    }

    status = verifyQeReportSignature(pckCert, parsedQuote, quote);
    if (status != TdxConstants.STATUS_OK) {
      return status;
    }

    status = verifyQeReportData(parsedQuote);
    if (status != TdxConstants.STATUS_OK) {
      return status;
    }

    int qeIdentityStatus = TdxConstants.STATUS_OK;
    if (qeIdentity != null) {
      status = verifyQeIdentity(qeIdentity, parsedQuote);
      if (status != TdxConstants.STATUS_OK) {
        return status;
      }

      qeIdentityStatus = verifyQeIdentityReport(qeIdentity, parsedQuote);
      switch (qeIdentityStatus) {
        case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_UNSUPPORTED_FORMAT:
          return TdxConstants.STATUS_UNSUPPORTED_QUOTE_FORMAT;
        case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_UNSUPPORTED_FORMAT:
        case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_INVALID:
        case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_UNSUPPORTED_VERSION:
          return TdxConstants.STATUS_UNSUPPORTED_QE_IDENTITY_FORMAT;
        case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_MISCSELECT_MISMATCH:
        case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ATTRIBUTES_MISMATCH:
        case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_MRSIGNER_MISMATCH:
        case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVPRODID_MISMATCH:
          return TdxConstants.STATUS_QE_IDENTITY_MISMATCH;
        case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_OUT_OF_DATE:
        case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_REVOKED:
        default:
          break;
      }
    }

    status = verifyQuoteSignature(parsedQuote, quote);
    if (status != TdxConstants.STATUS_OK) {
      return status;
    }

    return checkTcbLevel(tcbInfo, pckCert, parsedQuote, qeIdentityStatus, tdxModuleIdentity);
  }

  private boolean validate(TdxEcdsaQuote quote) {
    if (quote.getHeader().getVersion() != TdxConstants.QUOTE_VERSION_3
        && quote.getHeader().getVersion() != TdxConstants.QUOTE_VERSION_4
        && quote.getHeader().getVersion() != TdxConstants.QUOTE_VERSION_5) {
      return false;
    }
    if (quote.getHeader().getAttestationKeyType() != TdxConstants.ECDSA_256_WITH_P256_CURVE) {
      return false;
    }
    if (quote.getHeader().getTeeType() != TdxConstants.TEE_TYPE_SGX
        && quote.getHeader().getTeeType() != TdxConstants.TEE_TYPE_TDX) {
      return false;
    }
    if (!java.util.Arrays.equals(
        quote.getHeader().getQeVendorId(), TdxConstants.INTEL_QE_VENDOR_ID)) {
      return false;
    }

    if (quote.getHeader().getVersion() == TdxConstants.QUOTE_VERSION_3) {
      if (quote.getHeader().getTeeType() != TdxConstants.TEE_TYPE_SGX) {
        return false;
      }
      if (quote.getQeCertificationData().getCertificationDataType() < 1
          || quote.getQeCertificationData().getCertificationDataType() > 5) {
        return false;
      }
    }

    if (quote.getHeader().getVersion() == TdxConstants.QUOTE_VERSION_4
        || quote.getHeader().getVersion() == TdxConstants.QUOTE_VERSION_5) {
      if (quote.getQeCertificationData().getCertificationDataType()
          != TdxConstants.PCK_ID_QE_REPORT_CERTIFICATION_DATA) {
        return false;
      }

      if (quote.getHeader().getTeeType() == TdxConstants.TEE_TYPE_TDX) {
        if (!(quote.getQeCertificationData().getCertificationData()
            instanceof QeReportCertificationData)) {
          return false;
        }
        QeReportCertificationData qeReportCertData =
            (QeReportCertificationData) quote.getQeCertificationData().getCertificationData();
        if (qeReportCertData.getQeCertificationData().getCertificationDataType() < 1
            || qeReportCertData.getQeCertificationData().getCertificationDataType() > 5) {
          return false;
        }
      }

      if (quote.getHeader().getVersion() == TdxConstants.QUOTE_VERSION_5) {
        if (quote.getBodyDescriptor() == null) {
          return false;
        }
        if (quote.getBodyDescriptor().getTdQuoteBodyType()
                != TdxConstants.BODY_SGX_ENCLAVE_REPORT_TYPE
            && quote.getBodyDescriptor().getTdQuoteBodyType() != TdxConstants.BODY_TD_REPORT10_TYPE
            && quote.getBodyDescriptor().getTdQuoteBodyType()
                != TdxConstants.BODY_TD_REPORT15_TYPE) {
          return false;
        }
        if (quote.getHeader().getTeeType() == TdxConstants.TEE_TYPE_SGX
            && quote.getBodyDescriptor().getTdQuoteBodyType()
                != TdxConstants.BODY_SGX_ENCLAVE_REPORT_TYPE) {
          return false;
        }
        if (quote.getHeader().getTeeType() != TdxConstants.TEE_TYPE_SGX
            && quote.getBodyDescriptor().getTdQuoteBodyType()
                == TdxConstants.BODY_SGX_ENCLAVE_REPORT_TYPE) {
          return false;
        }
      }
    }

    return true;
  }

  // ------------------------------------------------------------------
  // Signature verification helpers
  // ------------------------------------------------------------------

  private int verifyCertificateSignatures(EcdsaCertChain chain) {
    if (chain == null) {
      return TdxConstants.STATUS_INVALID_PARAMETER;
    }
    if (chain.getRootCA() == null) {
      return TdxConstants.STATUS_SGX_ROOT_CA_MISSING;
    }
    if (!SgxCertUtils.subjectString(chain.getRootCA())
        .equals(SgxCertUtils.issuerString(chain.getRootCA()))) {
      return TdxConstants.STATUS_SGX_ROOT_CA_INVALID_ISSUER;
    }
    if (!certSignatureValid(chain.getRootCA(), chain.getRootCA())) {
      return TdxConstants.STATUS_SGX_ROOT_CA_INVALID_ISSUER;
    }

    X509Certificate intermediateCA = SgxCertUtils.getIntermediateCert(chain);
    if (intermediateCA == null) {
      return TdxConstants.STATUS_SGX_INTERMEDIATE_CA_MISSING;
    }
    if (!SgxCertUtils.issuerString(intermediateCA)
        .equals(SgxCertUtils.subjectString(chain.getRootCA()))) {
      return TdxConstants.STATUS_SGX_INTERMEDIATE_CA_INVALID_ISSUER;
    }
    if (!certSignatureValid(intermediateCA, chain.getRootCA())) {
      return TdxConstants.STATUS_SGX_INTERMEDIATE_CA_INVALID_ISSUER;
    }

    if (chain.getPCKCert() == null) {
      return TdxConstants.STATUS_SGX_PCK_MISSING;
    }
    if (!SgxCertUtils.issuerString(chain.getPCKCert())
        .equals(SgxCertUtils.subjectString(intermediateCA))) {
      return TdxConstants.STATUS_SGX_PCK_INVALID_ISSUER;
    }
    if (!certSignatureValid(chain.getPCKCert(), intermediateCA)) {
      return TdxConstants.STATUS_SGX_PCK_INVALID_ISSUER;
    }

    return TdxConstants.STATUS_OK;
  }

  private int verifyPckCertificateCN(X509Certificate pckCert) {
    if (pckCert == null) {
      return TdxConstants.STATUS_INVALID_PCK_CERT;
    }
    if (!SgxCertUtils.commonName(pckCert).contains(TdxConstants.SGX_PCK_CN_PHRASE)) {
      return TdxConstants.STATUS_INVALID_PCK_CERT;
    }
    return TdxConstants.STATUS_OK;
  }

  private int verifyPckCrlIssuer(X509CRL crl, X509Certificate pckCert) {
    if (crl == null) {
      return TdxConstants.STATUS_INVALID_PCK_CRL;
    }
    if (pckCert == null) {
      return TdxConstants.STATUS_SGX_PCK_MISSING;
    }
    String crlIssuerCN = SgxCertUtils.commonName(crlIssuerString(crl));
    if (!crlIssuerCN.contains(TdxConstants.SGX_INTERMEDIATE_CN_PHRASE)) {
      return TdxConstants.STATUS_INVALID_PCK_CRL;
    }
    if (!crlIssuerString(crl).equals(SgxCertUtils.issuerString(pckCert))) {
      return TdxConstants.STATUS_INVALID_PCK_CRL;
    }
    return TdxConstants.STATUS_OK;
  }

  private int checkPckCertificateRevocation(X509CRL crl, X509Certificate pckCert) {
    if (crl == null) {
      return TdxConstants.STATUS_INVALID_PCK_CRL;
    }
    if (pckCert == null) {
      return TdxConstants.STATUS_SGX_PCK_MISSING;
    }
    if (isRevoked(crl, pckCert)) {
      debugf("PCK Certificate revoked by CRL in checkPckCertificateRevocation");
      return TdxConstants.STATUS_SGX_PCK_REVOKED;
    }
    return TdxConstants.STATUS_OK;
  }

  // ------------------------------------------------------------------
  // TDX module identity / QE identity
  // ------------------------------------------------------------------

  private TcbInfo.TdxModuleIdentity findTdxModuleIdentity(
      List<TcbInfo.TdxModuleIdentity> identities, int tdxModuleVersion) {
    String tdxModuleIdentityId = String.format("TDX_%02X", tdxModuleVersion);
    if (identities == null) {
      return null;
    }
    for (TcbInfo.TdxModuleIdentity identity : identities) {
      String id = identity.getID() == null ? "" : identity.getID().toUpperCase();
      if (id.equals(tdxModuleIdentityId.toUpperCase())) {
        return identity;
      }
    }
    return null;
  }

  private int checkTdxModuleTcbStatus(
      TcbInfo tcbInfo, TdxEcdsaQuote quote, TcbInfo.TdxModuleIdentity tdxModuleIdentity) {
    byte[] teeTcbSvn;
    try {
      teeTcbSvn = extractTeeTcbSvn(quote);
    } catch (TdxException e) {
      return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
    }
    int tdxModuleVersion = teeTcbSvn[1] & 0xff;
    int tdxModuleIsvSvn = teeTcbSvn[0] & 0xff;

    if (quote.getHeader().getVersion() > 3 && tdxModuleVersion == 0) {
      return TdxConstants.STATUS_OK;
    }

    if (tdxModuleIdentity == null) {
      tdxModuleIdentity = findTdxModuleIdentity(tcbInfo.getTdxModuleIdentities(), tdxModuleVersion);
      if (tdxModuleIdentity == null) {
        return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
      }
    }

    TcbInfo.TdxModuleTcbLevel tdxModuleTcbLevel = null;
    if (tdxModuleIdentity.getTcbLevels() != null) {
      for (TcbInfo.TdxModuleTcbLevel level : tdxModuleIdentity.getTcbLevels()) {
        if (level.getTcb() != null && tdxModuleIsvSvn >= level.getTcb().getIsvSvn()) {
          tdxModuleTcbLevel = level;
          break;
        }
      }
    }

    if (tdxModuleTcbLevel == null) {
      return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
    }
    return stringToTcbStatus(tdxModuleTcbLevel.getTcbStatus(), TdxConstants.ValidModuleTCBStatuses);
  }

  private int verifyQeReportSignature(
      X509Certificate pckCert, TdxEcdsaQuote quote, byte[] rawQuote) {
    PublicKey pckPublicKey = pckCert.getPublicKey();
    if (pckPublicKey == null) {
      return TdxConstants.STATUS_INVALID_PCK_CERT;
    }

    byte[] qeReportBytes;
    try {
      qeReportBytes = SgxCertUtils.extractQeReportBytes(rawQuote, quote);
    } catch (TdxException e) {
      return TdxConstants.STATUS_INVALID_QE_REPORT_SIGNATURE;
    }

    byte[] qeReportSignature;
    if (quote.getQeCertificationData().getCertificationData()
        instanceof QeReportCertificationData) {
      qeReportSignature =
          ((QeReportCertificationData) quote.getQeCertificationData().getCertificationData())
              .getQeReportSignature();
    } else {
      return TdxConstants.STATUS_INVALID_QE_REPORT_SIGNATURE;
    }

    if (!(pckPublicKey instanceof ECPublicKey)) {
      return TdxConstants.STATUS_INVALID_PCK_CERT;
    }
    if (!EcdsaVerifier.verifyEcdsaSignature(
        (ECPublicKey) pckPublicKey, qeReportBytes, qeReportSignature)) {
      return TdxConstants.STATUS_INVALID_QE_REPORT_SIGNATURE;
    }
    return TdxConstants.STATUS_OK;
  }

  private int verifyQeReportData(TdxEcdsaQuote quote) {
    byte[] attestKeyData = quote.getEcdsaAttestationKey();
    byte[] qeAuthData;
    byte[] qeReportData;

    if (quote.getQeCertificationData().getCertificationData()
        instanceof QeReportCertificationData) {
      QeReportCertificationData qeReportCertData =
          (QeReportCertificationData) quote.getQeCertificationData().getCertificationData();
      qeAuthData = qeReportCertData.getQeAuthenticationData();
      qeReportData = qeReportCertData.getQeReport().getReportData();
    } else {
      return TdxConstants.STATUS_INVALID_QE_REPORT_DATA;
    }

    byte[] concatenatedData = new byte[attestKeyData.length + qeAuthData.length];
    System.arraycopy(attestKeyData, 0, concatenatedData, 0, attestKeyData.length);
    System.arraycopy(qeAuthData, 0, concatenatedData, attestKeyData.length, qeAuthData.length);

    byte[] hash = EcdsaVerifier.sha256(concatenatedData);
    if (hash.length != 32) {
      return TdxConstants.STATUS_INVALID_QE_REPORT_DATA;
    }
    if (qeReportData.length < 32) {
      return TdxConstants.STATUS_INVALID_QE_REPORT_DATA;
    }
    for (int i = 0; i < 32; i++) {
      if (hash[i] != qeReportData[i]) {
        return TdxConstants.STATUS_INVALID_QE_REPORT_DATA;
      }
    }
    return TdxConstants.STATUS_OK;
  }

  private int verifyQeIdentity(QeIdentity qeIdentity, TdxEcdsaQuote quote) {
    long teeType = quote.getHeader().getTeeType();
    if (teeType == TdxConstants.TEE_TYPE_TDX) {
      if (qeIdentity.getVersion() == 1) {
        return TdxConstants.STATUS_QE_IDENTITY_MISMATCH;
      } else if (qeIdentity.getVersion() == 2) {
        if (!TdxConstants.EnclaveIDTDQE.equals(qeIdentity.getID())) {
          return TdxConstants.STATUS_QE_IDENTITY_MISMATCH;
        }
      }
    } else if (teeType == TdxConstants.TEE_TYPE_SGX) {
      if (!TdxConstants.EnclaveIDQE.equals(qeIdentity.getID())) {
        return TdxConstants.STATUS_QE_IDENTITY_MISMATCH;
      }
    } else {
      return TdxConstants.STATUS_QE_IDENTITY_MISMATCH;
    }
    return TdxConstants.STATUS_OK;
  }

  private int verifyQeIdentityReport(QeIdentity qeIdentity, TdxEcdsaQuote quote) {
    EnclaveReportBody qeReport;
    if (quote.getQeCertificationData().getCertificationData()
        instanceof QeReportCertificationData) {
      qeReport =
          ((QeReportCertificationData) quote.getQeCertificationData().getCertificationData())
              .getQeReport();
    } else {
      return TdxConstants.STATUS_UNSUPPORTED_QE_CERTIFICATION;
    }

    byte[] miscSelectBytes;
    byte[] miscSelectMaskBytes;
    try {
      miscSelectBytes = hexDecode(qeIdentity.getMiscSelect());
    } catch (RuntimeException e) {
      return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_MISCSELECT_MISMATCH;
    }
    try {
      miscSelectMaskBytes = hexDecode(qeIdentity.getMiscSelectMask());
    } catch (RuntimeException e) {
      return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_MISCSELECT_MISMATCH;
    }

    if (miscSelectBytes.length >= 4 && miscSelectMaskBytes.length >= 4) {
      long expectedMiscSelect = SgxCertUtils.bytesToUint32(miscSelectBytes);
      long miscSelectMask = SgxCertUtils.bytesToUint32(miscSelectMaskBytes);
      if ((qeReport.getMiscSelect() & miscSelectMask) != expectedMiscSelect) {
        return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_MISCSELECT_MISMATCH;
      }
    }

    byte[] attributesBytes;
    byte[] attributesMaskBytes;
    try {
      attributesBytes = hexDecode(qeIdentity.getAttributes());
    } catch (RuntimeException e) {
      return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ATTRIBUTES_MISMATCH;
    }
    try {
      attributesMaskBytes = hexDecode(qeIdentity.getAttributesMask());
    } catch (RuntimeException e) {
      return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ATTRIBUTES_MISMATCH;
    }

    if (attributesBytes.length == 16 && attributesMaskBytes.length == 16) {
      byte[] maskedAttributes =
          SgxCertUtils.applyMask(qeReport.getAttributes(), attributesMaskBytes);
      if (!java.util.Arrays.equals(maskedAttributes, attributesBytes)) {
        return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ATTRIBUTES_MISMATCH;
      }
    }

    if (qeIdentity.getMrSigner() != null && !qeIdentity.getMrSigner().isEmpty()) {
      byte[] mrSignerBytes;
      try {
        mrSignerBytes = hexDecode(qeIdentity.getMrSigner());
      } catch (RuntimeException e) {
        return TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_INVALID;
      }
      if (mrSignerBytes.length == 32
          && !java.util.Arrays.equals(qeReport.getMrSigner(), mrSignerBytes)) {
        return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_MRSIGNER_MISMATCH;
      }
    }

    if (qeReport.getIsvProdID() != (qeIdentity.getIsvProdId() & 0xffff)) {
      return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVPRODID_MISMATCH;
    }

    String tcbStatus;
    try {
      tcbStatus = getTcbStatusForIsvSvn(qeIdentity, qeReport.getIsvSvn());
    } catch (TdxException e) {
      return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_NOT_SUPPORTED;
    }

    if (TdxConstants.TCB_STATUS_REVOKED.equals(tcbStatus)) {
      return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_REVOKED;
    }
    if (TdxConstants.TCB_STATUS_OUT_OF_DATE.equals(tcbStatus)) {
      return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_OUT_OF_DATE;
    }
    if (TdxConstants.TCB_STATUS_UP_TO_DATE.equals(tcbStatus)) {
      return TdxConstants.STATUS_OK;
    }
    return TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_NOT_SUPPORTED;
  }

  private String getTcbStatusForIsvSvn(QeIdentity qeIdentity, int isvSvn) {
    if (qeIdentity.getTcbLevels() != null) {
      for (QeIdentity.QeIdentityTcbLevel tcbLevel : qeIdentity.getTcbLevels()) {
        if (tcbLevel.getTcb() != null && tcbLevel.getTcb().getIsvSvn() <= isvSvn) {
          return tcbLevel.getTcbStatus();
        }
      }
    }
    throw new TdxException("no matching TCB level found for ISV SVN " + isvSvn);
  }

  private int verifyQuoteSignature(TdxEcdsaQuote quote, byte[] rawQuote) {
    ECPublicKey publicKey;
    try {
      publicKey = EcdsaVerifier.parseEcdsaPublicKey(quote.getEcdsaAttestationKey());
    } catch (TdxException e) {
      return TdxConstants.STATUS_INVALID_QUOTE_SIGNATURE;
    }

    byte[] signedData;
    try {
      signedData = SgxCertUtils.extractQuoteSignedData(rawQuote);
    } catch (TdxException e) {
      return TdxConstants.STATUS_INVALID_QUOTE_SIGNATURE;
    }

    if (!EcdsaVerifier.verifyEcdsaSignature(publicKey, signedData, quote.getQuoteSignature())) {
      return TdxConstants.STATUS_INVALID_QUOTE_SIGNATURE;
    }
    return TdxConstants.STATUS_OK;
  }

  // ------------------------------------------------------------------
  // TCB level checks
  // ------------------------------------------------------------------

  private int checkTcbLevel(
      TcbInfo tcbInfo,
      X509Certificate pckCert,
      TdxEcdsaQuote quote,
      int qeIdentityStatus,
      TcbInfo.TdxModuleIdentity tdxModuleIdentity) {
    if (tcbInfo == null) {
      return TdxConstants.STATUS_UNSUPPORTED_TCB_INFO_FORMAT;
    }

    boolean isTdx =
        tcbInfo.getVersion() >= 3
            && "TDX".equals(tcbInfo.getID())
            && quote.getHeader().getTeeType() == TdxConstants.TEE_TYPE_TDX;

    PckTcb pckTcb;
    try {
      pckTcb = extractPckTcbFromCertificate(pckCert);
    } catch (TdxException e) {
      return TdxConstants.STATUS_INVALID_PCK_CERT;
    }

    byte[] teeTcbSvn = null;
    if (isTdx) {
      try {
        teeTcbSvn = extractTeeTcbSvn(quote);
      } catch (TdxException e) {
        return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
      }
    }

    MatchResult match;
    try {
      match = matchTcbLevels(tcbInfo, pckTcb, teeTcbSvn);
    } catch (TdxException e) {
      return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
    }

    if (match.sgxTcbLevel == null) {
      return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
    }

    int sgxTcbStatus =
        stringToTcbStatus(match.sgxTcbLevel.getTcbStatus(), TdxConstants.ValidTCBInfoStatuses);
    if (!isTdx) {
      if (qeIdentityStatus != TdxConstants.STATUS_OK) {
        return convergeTcbStatusWithQeTcbStatus(sgxTcbStatus, qeIdentityStatus);
      }
      return sgxTcbStatus;
    }

    if (match.tdxTcbLevel == null) {
      return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
    }

    int tdxModuleTcbStatus = checkTdxModuleTcbStatus(tcbInfo, quote, tdxModuleIdentity);
    if (tdxModuleTcbStatus == TdxConstants.STATUS_TCB_NOT_SUPPORTED
        || tdxModuleTcbStatus == TdxConstants.STATUS_TDX_MODULE_MISMATCH) {
      return tdxModuleTcbStatus;
    }

    int tdxTcbStatus =
        convergeTcbStatusWithTdxModuleStatus(
            stringToTcbStatus(match.tdxTcbLevel.getTcbStatus(), TdxConstants.ValidTCBInfoStatuses),
            tdxModuleTcbStatus);
    if (tdxTcbStatus == TdxConstants.STATUS_TCB_REVOKED) {
      return tdxTcbStatus;
    }

    Object report = quote.getReport();
    if (report instanceof TdReport15) {
      tdxTcbStatus =
          checkForRelaunch(
              ((TdReport15) report).getTeeTcbSvn2(),
              tcbInfo,
              sgxTcbStatus,
              tdxTcbStatus,
              tdxModuleTcbStatus,
              qeIdentityStatus);
    }

    if (qeIdentityStatus != TdxConstants.STATUS_OK) {
      return convergeTcbStatusWithQeTcbStatus(tdxTcbStatus, qeIdentityStatus);
    }
    return tdxTcbStatus;
  }

  private int checkForRelaunch(
      byte[] teeTcbSvn2,
      TcbInfo tcbInfo,
      int sgxTcbStatus,
      int tdxTcbStatus,
      int tdxModuleTcbStatus,
      int qeTcbStatus) {
    if (qeTcbStatus != TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_OUT_OF_DATE
        && qeTcbStatus != TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_REVOKED
        && qeTcbStatus != TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_NOT_SUPPORTED) {
      if (sgxTcbStatus == TdxConstants.STATUS_OK
          || sgxTcbStatus == TdxConstants.STATUS_TCB_SW_HARDENING_NEEDED
          || sgxTcbStatus == TdxConstants.STATUS_TCB_CONFIGURATION_NEEDED
          || sgxTcbStatus == TdxConstants.STATUS_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED) {
        if (tdxTcbStatus == TdxConstants.STATUS_TCB_OUT_OF_DATE
            || tdxTcbStatus == TdxConstants.STATUS_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED) {
          if (tdxModuleTcbStatus == TdxConstants.STATUS_TCB_OUT_OF_DATE) {
            if (tcbInfo.getTcbLevels() == null || tcbInfo.getTcbLevels().isEmpty()) {
              return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
            }
            TcbInfo.TcbLevel latestTcbLevel = tcbInfo.getTcbLevels().get(0);

            if (teeTcbSvn2[1] == 0) {
              int[] tdxComponents = tdxComponents(latestTcbLevel, 0, 2);
              if (tdxComponents == null) {
                return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
              }
              if ((teeTcbSvn2[0] & 0xff) >= tdxComponents[0]
                  && (teeTcbSvn2[2] & 0xff) >= tdxComponents[1]) {
                if (isConfigurationNeeded(sgxTcbStatus) || isConfigurationNeeded(tdxTcbStatus)) {
                  return TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED_CONFIGURATION_NEEDED;
                }
                return TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED;
              }
            } else {
              TcbInfo.TdxModuleIdentity tdxModuleIdentity2 =
                  findTdxModuleIdentity(tcbInfo.getTdxModuleIdentities(), teeTcbSvn2[1] & 0xff);
              if (tdxModuleIdentity2 == null) {
                return TdxConstants.STATUS_TDX_MODULE_MISMATCH;
              }
              if (tdxModuleIdentity2.getTcbLevels() == null
                  || tdxModuleIdentity2.getTcbLevels().isEmpty()) {
                return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
              }
              TcbInfo.TdxModuleTcbLevel latestModuleLevel =
                  tdxModuleIdentity2.getTcbLevels().get(0);
              int[] tdxComponents = tdxComponents(latestTcbLevel, 2);
              if (tdxComponents == null) {
                return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
              }
              if (latestModuleLevel.getTcb() != null
                  && (teeTcbSvn2[0] & 0xff) >= latestModuleLevel.getTcb().getIsvSvn()
                  && (teeTcbSvn2[2] & 0xff) >= tdxComponents[0]) {
                if (isConfigurationNeeded(sgxTcbStatus) || isConfigurationNeeded(tdxTcbStatus)) {
                  return TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED_CONFIGURATION_NEEDED;
                }
                return TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED;
              }
            }
          }
        }
      }
    }
    return tdxTcbStatus;
  }

  private int[] tdxComponents(TcbInfo.TcbLevel level, int... indexes) {
    if (level.getTcb() == null || level.getTcb().getTdxTcbComponents() == null) {
      return null;
    }
    List<TcbInfo.TcbComponentSvn> components = level.getTcb().getTdxTcbComponents();
    int[] values = new int[indexes.length];
    for (int i = 0; i < indexes.length; i++) {
      if (indexes[i] >= components.size()) {
        return null;
      }
      values[i] = components.get(indexes[i]).getSvn();
    }
    return values;
  }

  private PckTcb extractPckTcbFromCertificate(X509Certificate cert) {
    byte[] fmspc;
    try {
      fmspc = SgxCertUtils.extractSgxExtensions(cert)[0];
    } catch (TdxException e) {
      throw new TdxException("failed to extract SGX extensions: " + CmaasErrors.message(e), e);
    }
    byte[] cpuSvn;
    try {
      cpuSvn = SgxCertUtils.extractCpuSvnFromSgxExtensions(cert);
    } catch (TdxException e) {
      throw new TdxException(
          "failed to extract CPU SVN from certificate: " + CmaasErrors.message(e), e);
    }
    int pceSvn;
    try {
      pceSvn = SgxCertUtils.extractPceSvnFromSgxExtensions(cert);
    } catch (TdxException e) {
      throw new TdxException(
          "failed to extract PCE SVN from certificate: " + CmaasErrors.message(e), e);
    }
    PckTcb pckTcb = new PckTcb();
    pckTcb.setCpuSvn(cpuSvn);
    pckTcb.setPceSvn(pceSvn);
    pckTcb.setFmspc(fmspc);
    return pckTcb;
  }

  private byte[] extractTeeTcbSvn(TdxEcdsaQuote quote) {
    Object report = quote.getReport();
    if (report instanceof TdReport10) {
      return ((TdReport10) report).getTeeTcbSvn();
    }
    if (report instanceof TdReport15) {
      return ((TdReport15) report).getTeeTcbSvn();
    }
    throw new TdxException("unsupported report type for TEE TCB SVN extraction");
  }

  private static final class MatchResult {
    TcbInfo.TcbLevel sgxTcbLevel;
    TcbInfo.TcbLevel tdxTcbLevel;
  }

  private MatchResult matchTcbLevels(TcbInfo tcbInfo, PckTcb pckTcb, byte[] teeTcbSvn) {
    MatchResult result = new MatchResult();
    if (tcbInfo.getTcbLevels() == null) {
      return result;
    }

    for (TcbInfo.TcbLevel tcbLevel : tcbInfo.getTcbLevels()) {
      boolean cpuSvnMatch =
          isCpuSvnHigherOrEqual(
              pckTcb.getCpuSvn(),
              tcbLevel.getTcb() == null ? null : tcbLevel.getTcb().getSgxTcbComponents());
      boolean pceSvnMatch =
          tcbLevel.getTcb() != null && pckTcb.getPceSvn() >= tcbLevel.getTcb().getPceSvn();

      if (cpuSvnMatch && pceSvnMatch) {
        if (result.sgxTcbLevel == null) {
          result.sgxTcbLevel = tcbLevel;
        }
        if (teeTcbSvn != null && teeTcbSvn.length > 0) {
          if (isTdxTcbHigherOrEqual(
              teeTcbSvn,
              tcbLevel.getTcb() == null ? null : tcbLevel.getTcb().getTdxTcbComponents())) {
            result.tdxTcbLevel = tcbLevel;
            break;
          }
        } else {
          break;
        }
      }
    }
    return result;
  }

  private int convergeTcbStatusWithQeTcbStatus(int tcbStatus, int qeTcbStatus) {
    if (qeTcbStatus == TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_OUT_OF_DATE) {
      if (tcbStatus == TdxConstants.STATUS_OK
          || tcbStatus == TdxConstants.STATUS_TCB_SW_HARDENING_NEEDED) {
        return TdxConstants.STATUS_TCB_OUT_OF_DATE;
      }
      if (tcbStatus == TdxConstants.STATUS_TCB_CONFIGURATION_NEEDED
          || tcbStatus == TdxConstants.STATUS_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED) {
        return TdxConstants.STATUS_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED;
      }
    }
    if (qeTcbStatus == TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_REVOKED) {
      return TdxConstants.STATUS_TCB_REVOKED;
    }
    if (qeTcbStatus == TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_NOT_SUPPORTED) {
      return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
    }
    return tcbStatus;
  }

  private int convergeTcbStatusWithTdxModuleStatus(int tcbStatus, int tdxModuleStatus) {
    if (tdxModuleStatus == TdxConstants.STATUS_TCB_OUT_OF_DATE) {
      if (tcbStatus == TdxConstants.STATUS_OK
          || tcbStatus == TdxConstants.STATUS_TCB_SW_HARDENING_NEEDED) {
        return TdxConstants.STATUS_TCB_OUT_OF_DATE;
      }
      if (tcbStatus == TdxConstants.STATUS_TCB_CONFIGURATION_NEEDED
          || tcbStatus == TdxConstants.STATUS_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED) {
        return TdxConstants.STATUS_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED;
      }
    }
    if (tdxModuleStatus == TdxConstants.STATUS_TCB_REVOKED) {
      return TdxConstants.STATUS_TCB_REVOKED;
    }
    switch (tcbStatus) {
      case TdxConstants.STATUS_TCB_OUT_OF_DATE:
      case TdxConstants.STATUS_TCB_REVOKED:
      case TdxConstants.STATUS_TCB_CONFIGURATION_NEEDED:
      case TdxConstants.STATUS_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED:
      case TdxConstants.STATUS_TCB_SW_HARDENING_NEEDED:
      case TdxConstants.STATUS_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED:
      case TdxConstants.STATUS_OK:
        return tcbStatus;
      default:
        return TdxConstants.STATUS_TCB_NOT_SUPPORTED;
    }
  }

  private boolean isCpuSvnHigherOrEqual(
      byte[] pckCpuSvn, List<TcbInfo.TcbComponentSvn> tcbComponents) {
    if (pckCpuSvn == null || pckCpuSvn.length != 16) {
      return false;
    }
    if (tcbComponents == null || tcbComponents.size() != 16) {
      return false;
    }
    for (int i = 0; i < 16; i++) {
      if ((pckCpuSvn[i] & 0xff) < tcbComponents.get(i).getSvn()) {
        return false;
      }
    }
    return true;
  }

  private boolean isTdxTcbHigherOrEqual(
      byte[] teeTcbSvn, List<TcbInfo.TcbComponentSvn> tdxComponents) {
    if (teeTcbSvn == null || teeTcbSvn.length != 16) {
      return false;
    }
    if (tdxComponents == null || tdxComponents.size() != 16) {
      return false;
    }
    for (int i = 0; i < 16; i++) {
      if ((teeTcbSvn[i] & 0xff) < tdxComponents.get(i).getSvn()) {
        return false;
      }
    }
    return true;
  }

  private void validateCertChainLength(EcdsaCertChain certChain) {
    if (certChain == null) {
      throw new TdxException("certificate chain is nil");
    }
    if (certChain.getCertificates() == null
        || certChain.getCertificates().size()
            != TdxConstants.EXPECTED_CERTIFICATE_COUNT_IN_PCK_CHAIN) {
      throw new TdxException("invalid certificate chain length");
    }
    if (certChain.getRootCA() == null) {
      throw new TdxException("root CA certificate is missing");
    }
    if (SgxCertUtils.getIntermediateCert(certChain) == null) {
      throw new TdxException("intermediate CA certificate is missing");
    }
    if (certChain.getPCKCert() == null) {
      throw new TdxException("PCK certificate is missing");
    }
  }

  // ------------------------------------------------------------------
  // CRLs
  // ------------------------------------------------------------------

  private X509CRL[] parseAndCombineCrls(Collateral collateral) {
    if (collateral == null) {
      throw new TdxException("collateral is nil");
    }
    X509CRL[] crls = new X509CRL[2];
    if (collateral.getRootCaCrl() != null && collateral.getRootCaCrl().length > 0) {
      crls[0] = parseCrlBytes(collateral.getRootCaCrl());
    }
    if (collateral.getPckCrl() != null && collateral.getPckCrl().length > 0) {
      crls[1] = parseCrlBytes(collateral.getPckCrl());
    }
    return crls;
  }

  private X509CRL parseCrlBytes(byte[] crlBytes) {
    if (crlBytes == null || crlBytes.length == 0) {
      throw new TdxException("empty CRL data");
    }
    String crlStr = new String(crlBytes, StandardCharsets.UTF_8);

    if (crlStr.startsWith("-----BEGIN X509 CRL-----")) {
      try {
        return generateCrl(crlBytes);
      } catch (Exception e) {
        throw new TdxException("invalid PEM CRL format");
      }
    }

    if (!crlStr.isEmpty() && crlStr.charAt(crlStr.length() - 1) == 0) {
      crlStr = crlStr.substring(0, crlStr.length() - 1);
    }

    try {
      byte[] hexBytes = hexDecode(crlStr);
      return generateCrl(hexBytes);
    } catch (RuntimeException ignored) {
      // Not hex; fall through to DER parsing.
    } catch (Exception ignored) {
      // Not a valid CRL; fall through to DER parsing.
    }

    try {
      return generateCrl(crlBytes);
    } catch (Exception e) {
      throw new TdxException("unsupported CRL format");
    }
  }

  private static X509CRL generateCrl(byte[] data) throws Exception {
    CertificateFactory factory = CertificateFactory.getInstance("X.509");
    Collection<? extends CRL> crls = factory.generateCRLs(new ByteArrayInputStream(data));
    if (crls.isEmpty()) {
      throw new TdxException("no CRL found in data");
    }
    return (X509CRL) crls.iterator().next();
  }

  // ------------------------------------------------------------------
  // Collateral dates
  // ------------------------------------------------------------------

  private static final class DatesResult {
    CollateralDates dates;
    long error;
  }

  private DatesResult getCollateralDates(
      EcdsaCertChain certChain,
      TcbInfo tcbInfo,
      QeIdentity qeIdentity,
      Collateral collateral,
      X509CRL[] crls) {
    DatesResult result = new DatesResult();
    if (certChain == null || tcbInfo == null || qeIdentity == null || collateral == null) {
      result.error = TdxConstants.SGX_QL_ERROR_INVALID_PARAMETER;
      return result;
    }
    if (crls == null || crls.length < 2 || crls[0] == null || crls[1] == null) {
      result.error = TdxConstants.SGX_QL_ERROR_INVALID_PARAMETER;
      return result;
    }

    EcdsaCertChain qeIdentityIssuerChain = null;
    if (collateral.getQeIdentityIssuerChain() != null
        && collateral.getQeIdentityIssuerChain().length > 0) {
      try {
        qeIdentityIssuerChain = SgxCertUtils.parseCertChain(collateral.getQeIdentityIssuerChain());
      } catch (TdxException e) {
        result.error = TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR;
        return result;
      }
    }
    if (qeIdentityIssuerChain == null) {
      result.error = TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR;
      return result;
    }

    EcdsaCertChain tcbInfoIssuerChain = null;
    if (collateral.getTcbInfoIssuerChain() != null
        && collateral.getTcbInfoIssuerChain().length > 0) {
      try {
        tcbInfoIssuerChain = SgxCertUtils.parseCertChain(collateral.getTcbInfoIssuerChain());
      } catch (TdxException e) {
        result.error = TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR;
        return result;
      }
    }
    if (tcbInfoIssuerChain == null) {
      result.error = TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR;
      return result;
    }

    int version = qeIdentity.getVersion();
    if (version != 2 && version != 3) {
      result.error = TdxConstants.SGX_QL_QEIDENTITY_UNSUPPORTED_FORMAT;
      return result;
    }
    version = tcbInfo.getVersion();
    if (version != 2 && version != 3) {
      result.error = TdxConstants.SGX_QL_TCBINFO_UNSUPPORTED_FORMAT;
      return result;
    }

    X509CRL rootCaCrl = crls[0];
    X509CRL pckCrl = crls[1];

    EcdsaCertChain pckCrlIssuerChain = null;
    if (collateral.getPckCrlIssuerChain() != null && collateral.getPckCrlIssuerChain().length > 0) {
      try {
        pckCrlIssuerChain = SgxCertUtils.parseCertChain(collateral.getPckCrlIssuerChain());
      } catch (TdxException e) {
        result.error = TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR;
        return result;
      }
    }
    if (pckCrlIssuerChain == null) {
      result.error = TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR;
      return result;
    }

    long[] earliestIssue = new long[8];
    long[] earliestExpiration = new long[8];
    long[] latestIssue = new long[8];
    long[] latestExpiration = new long[8];

    earliestIssue[0] = crlThisUpdate(rootCaCrl);
    earliestExpiration[0] = crlNextUpdateEpoch(rootCaCrl);
    latestIssue[0] = crlThisUpdate(rootCaCrl);
    latestExpiration[0] = crlNextUpdateEpoch(rootCaCrl);

    earliestIssue[1] = crlThisUpdate(pckCrl);
    earliestExpiration[1] = crlNextUpdateEpoch(pckCrl);
    latestIssue[1] = crlThisUpdate(pckCrl);
    latestExpiration[1] = crlNextUpdateEpoch(pckCrl);

    long[] dates = SgxCertUtils.getCertChainDates(pckCrlIssuerChain);
    earliestIssue[2] = dates[0];
    earliestExpiration[2] = dates[1];
    latestIssue[2] = dates[2];
    latestExpiration[2] = dates[3];

    dates = SgxCertUtils.getCertChainDates(certChain);
    earliestIssue[3] = dates[0];
    earliestExpiration[3] = dates[1];
    latestIssue[3] = dates[2];
    latestExpiration[3] = dates[3];

    dates = SgxCertUtils.getCertChainDates(tcbInfoIssuerChain);
    earliestIssue[4] = dates[0];
    earliestExpiration[4] = dates[1];
    latestIssue[4] = dates[2];
    latestExpiration[4] = dates[3];

    dates = SgxCertUtils.getCertChainDates(qeIdentityIssuerChain);
    earliestIssue[5] = dates[0];
    earliestExpiration[5] = dates[1];
    latestIssue[5] = dates[2];
    latestExpiration[5] = dates[3];

    long qeIdenEarliestIssueDate = dates[0];
    long qeIdenLatestIssueDate = dates[2];
    long qeIdenEarliestExpirationDate = dates[1];

    Long issueDate = parseRfc3339(tcbInfo.getIssueDate());
    if (issueDate != null) {
      earliestIssue[6] = issueDate;
      latestIssue[6] = issueDate;
    }
    Long nextUpdate = parseRfc3339(tcbInfo.getNextUpdate());
    if (nextUpdate != null) {
      earliestExpiration[6] = nextUpdate;
      latestExpiration[6] = nextUpdate;
    }

    issueDate = parseRfc3339(qeIdentity.getIssueDate());
    if (issueDate != null) {
      earliestIssue[7] = issueDate;
      latestIssue[7] = issueDate;
    }
    nextUpdate = parseRfc3339(qeIdentity.getNextUpdate());
    if (nextUpdate != null) {
      earliestExpiration[7] = nextUpdate;
      latestExpiration[7] = nextUpdate;
    }

    long earliestIssueDate = SgxCertUtils.minElement(earliestIssue);
    long earliestExpirationDate = SgxCertUtils.minElement(earliestExpiration);
    long latestIssueDate = SgxCertUtils.maxElement(latestIssue);
    long latestExpirationDate = SgxCertUtils.maxElement(latestExpiration);

    if (earliestIssueDate == 0
        || earliestExpirationDate == 0
        || latestIssueDate == 0
        || latestExpirationDate == 0
        || qeIdenEarliestIssueDate == 0
        || qeIdenLatestIssueDate == 0
        || qeIdenEarliestExpirationDate == 0) {
      result.error = TdxConstants.SGX_QL_ERROR_UNEXPECTED;
      return result;
    }

    CollateralDates collateralDates = new CollateralDates();
    collateralDates.setEarliestIssueDate(earliestIssueDate);
    collateralDates.setEarliestExpirationDate(earliestExpirationDate);
    collateralDates.setLatestIssueDate(latestIssueDate);
    collateralDates.setLatestExpirationDate(latestExpirationDate);
    collateralDates.setQeIdenEarliestIssueDate(qeIdenEarliestIssueDate);
    collateralDates.setQeIdenLatestIssueDate(qeIdenLatestIssueDate);
    collateralDates.setQeIdenEarliestExpirationDate(qeIdenEarliestExpirationDate);
    result.dates = collateralDates;
    result.error = TdxConstants.SGX_QL_SUCCESS;
    return result;
  }

  // ------------------------------------------------------------------
  // Supplemental data
  // ------------------------------------------------------------------

  private SupplementalData setQuoteSupplementalData(
      TcbInfo tcbInfo,
      QeIdentity qeIdentity,
      EcdsaCertChain certChain,
      TdxEcdsaQuote quote,
      CollateralDates collateralDates,
      X509CRL[] crls) {
    if (tcbInfo == null
        || certChain == null
        || certChain.getPCKCert() == null
        || quote == null
        || collateralDates == null) {
      throw new TdxException("missing required supplemental data input");
    }

    SupplementalData supplementalData = new SupplementalData();
    supplementalData.setVersion(0x00030003L);
    supplementalData.setTeeType(quote.getHeader().getTeeType());

    supplementalData.setEarliestIssueDate(collateralDates.getEarliestIssueDate());
    supplementalData.setLatestIssueDate(collateralDates.getLatestIssueDate());
    supplementalData.setEarliestExpirationDate(collateralDates.getEarliestExpirationDate());
    if (collateralDates.getQeIdenEarliestIssueDate() > 0) {
      supplementalData.setQeIdentEarliestIssueDate(collateralDates.getQeIdenEarliestIssueDate());
    }
    if (collateralDates.getQeIdenLatestIssueDate() > 0) {
      supplementalData.setQeIdentLatestIssueDate(collateralDates.getQeIdenLatestIssueDate());
    }
    if (collateralDates.getQeIdenEarliestExpirationDate() > 0) {
      supplementalData.setQeIdentEarliestExpDate(collateralDates.getQeIdenEarliestExpirationDate());
    }

    if (crls != null && crls.length >= 2) {
      if (crls[1] != null) {
        supplementalData.setPckCrlNum(crlNumber(crls[1]));
      }
      if (crls[0] != null) {
        supplementalData.setRootCaCrlNum(crlNumber(crls[0]));
      }
    }

    if (qeIdentity != null) {
      int status = verifyQeIdentity(qeIdentity, quote);
      if (status != TdxConstants.STATUS_OK) {
        supplementalData.setQeIdentStatus(status);
      } else {
        supplementalData.setQeIdentStatus(verifyQeIdentityReport(qeIdentity, quote));
      }
    } else {
      supplementalData.setQeIdentStatus(TdxConstants.STATUS_OK);
    }

    byte[] pceId;
    try {
      pceId = SgxCertUtils.extractSgxExtensions(certChain.getPCKCert())[1];
    } catch (TdxException e) {
      throw new TdxException("failed to extract SGX extensions: " + CmaasErrors.message(e), e);
    }
    if (pceId.length >= 2) {
      supplementalData.setPceId(SgxCertUtils.bytesToUint16(pceId));
    }

    byte[] cpuSvn;
    try {
      cpuSvn = SgxCertUtils.extractCpuSvnFromSgxExtensions(certChain.getPCKCert());
    } catch (TdxException e) {
      throw new TdxException(
          "failed to extract CPU SVN from PCK certificate: " + CmaasErrors.message(e), e);
    }
    supplementalData.setTcbCpusvn(new byte[16]);
    if (cpuSvn.length >= 16) {
      System.arraycopy(cpuSvn, 0, supplementalData.getTcbCpusvn(), 0, 16);
    }
    try {
      supplementalData.setTcbPceIsvsvn(
          SgxCertUtils.extractPceSvnFromSgxExtensions(certChain.getPCKCert()));
    } catch (TdxException ignored) {
      // keep default
    }

    supplementalData.setTcbEvalRefNum(tcbInfo.getTcbEvaluationDataNumber());

    try {
      PckTcb pckTcb = extractPckTcbFromCertificate(certChain.getPCKCert());
      byte[] teeTcbSvn = null;
      boolean isTdx =
          quote.getHeader().getTeeType() == TdxConstants.TEE_TYPE_TDX
              && tcbInfo.getVersion() >= 3
              && ("TDX".equals(tcbInfo.getID()) || "SGX".equals(tcbInfo.getID()));
      if (isTdx) {
        try {
          teeTcbSvn = extractTeeTcbSvn(quote);
        } catch (TdxException ignored) {
          // keep null
        }
      }
      MatchResult match = matchTcbLevels(tcbInfo, pckTcb, teeTcbSvn);
      String dateStr = null;
      if (isTdx && match.tdxTcbLevel != null) {
        dateStr = match.tdxTcbLevel.getTcbDate();
      } else if (match.sgxTcbLevel != null) {
        dateStr = match.sgxTcbLevel.getTcbDate();
      }
      if (dateStr != null && !dateStr.isEmpty()) {
        Long timestamp = parseRfc3339(dateStr);
        if (timestamp != null) {
          supplementalData.setTcbLevelDateTag(timestamp);
        }
      }
    } catch (TdxException ignored) {
      // optional
    }

    if (qeIdentity != null
        && qeIdentity.getTcbLevels() != null
        && !qeIdentity.getTcbLevels().isEmpty()) {
      Long timestamp = parseRfc3339(qeIdentity.getTcbLevels().get(0).getTcbDate());
      if (timestamp != null) {
        supplementalData.setQeIdentTcbLevelDateTag(timestamp);
      }
      supplementalData.setQeIdentTcbEvalRefNum(qeIdentity.getTcbEvaluationDataNumber());
    }

    try {
      byte[] pid = SgxCertUtils.extractPlatformInstanceIdFromCert(certChain.getPCKCert());
      supplementalData.setPlatformInstanceId(new byte[16]);
      if (pid.length == 16) {
        System.arraycopy(pid, 0, supplementalData.getPlatformInstanceId(), 0, 16);
      }
    } catch (TdxException e) {
      supplementalData.setPlatformInstanceId(new byte[16]);
    }

    if (quote.getHeader().getTeeType() == TdxConstants.TEE_TYPE_SGX) {
      supplementalData.setSgxType(1);
    } else {
      supplementalData.setSgxType(2);
    }

    try {
      PCKCertificateFlags flags = SgxCertUtils.extractPckCertificateFlags(certChain.getPCKCert());
      supplementalData.setDynamicPlatform(flags.getDynamicPlatform());
      supplementalData.setCachedKeys(flags.getCachedKeys());
      supplementalData.setSmtEnabled(flags.getSmtEnabled());
    } catch (TdxException e) {
      supplementalData.setDynamicPlatform(0);
      supplementalData.setCachedKeys(0);
      supplementalData.setSmtEnabled(0);
    }

    List<String> allAdvisories = new ArrayList<>();
    if (tcbInfo.getTcbLevels() != null) {
      for (TcbInfo.TcbLevel level : tcbInfo.getTcbLevels()) {
        if (level.getAdvisoryIDs() != null) {
          allAdvisories.addAll(level.getAdvisoryIDs());
        }
      }
    }
    if (tcbInfo.getTdxModuleIdentities() != null) {
      for (TcbInfo.TdxModuleIdentity identity : tcbInfo.getTdxModuleIdentities()) {
        if (identity.getTcbLevels() != null) {
          for (TcbInfo.TdxModuleTcbLevel level : identity.getTcbLevels()) {
            if (level.getAdvisoryIDs() != null) {
              allAdvisories.addAll(level.getAdvisoryIDs());
            }
          }
        }
      }
    }
    if (qeIdentity != null && qeIdentity.getTcbLevels() != null) {
      for (QeIdentity.QeIdentityTcbLevel level : qeIdentity.getTcbLevels()) {
        if (level.getAdvisoryIDs() != null) {
          allAdvisories.addAll(level.getAdvisoryIDs());
        }
      }
    }
    if (!allAdvisories.isEmpty()) {
      Set<String> unique = new LinkedHashSet<>();
      for (String advisory : allAdvisories) {
        if (advisory != null && !advisory.isEmpty()) {
          unique.add(advisory);
        }
      }
      if (!unique.isEmpty()) {
        supplementalData.setSecurityAdvisories(String.join(",", unique));
      }
    }

    return supplementalData;
  }

  private byte[] packSupplementalData(SupplementalData s) {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();

    writeU32(buffer, s.getVersion());
    writeI64(buffer, s.getEarliestIssueDate());
    writeI64(buffer, s.getLatestIssueDate());
    writeI64(buffer, s.getEarliestExpirationDate());
    writeI64(buffer, s.getTcbLevelDateTag());
    writeU32(buffer, s.getPckCrlNum());
    writeU32(buffer, s.getRootCaCrlNum());
    writeU32(buffer, s.getTcbEvalRefNum());
    writeFixed(buffer, s.getRootKeyId(), 48);
    writeFixed(buffer, s.getPckPpid(), 16);
    writeFixed(buffer, s.getTcbCpusvn(), 16);
    writeU16(buffer, s.getTcbPceIsvsvn());
    writeU16(buffer, s.getPceId());
    writeU32(buffer, s.getTeeType());
    writeU8(buffer, s.getSgxType());
    writeFixed(buffer, s.getPlatformInstanceId(), 16);
    writeU8(buffer, s.getDynamicPlatform());
    writeU8(buffer, s.getCachedKeys());
    writeU8(buffer, s.getSmtEnabled());

    byte[] advisories =
        s.getSecurityAdvisories() == null
            ? new byte[0]
            : s.getSecurityAdvisories().getBytes(StandardCharsets.UTF_8);
    if (advisories.length > 320) {
      advisories = Arrays.copyOfRange(advisories, 0, 320);
    }
    byte[] padded = new byte[320];
    System.arraycopy(advisories, 0, padded, 0, advisories.length);
    buffer.write(padded, 0, padded.length);

    writeI64(buffer, s.getQeIdentEarliestIssueDate());
    writeI64(buffer, s.getQeIdentLatestIssueDate());
    writeI64(buffer, s.getQeIdentEarliestExpDate());
    writeI64(buffer, s.getQeIdentTcbLevelDateTag());
    writeU32(buffer, s.getQeIdentTcbEvalRefNum());
    writeU32(buffer, s.getQeIdentStatus());

    return buffer.toByteArray();
  }

  private static void writeU8(ByteArrayOutputStream buffer, long value) {
    buffer.write((int) (value & 0xff));
  }

  private static void writeU16(ByteArrayOutputStream buffer, long value) {
    buffer.write((int) (value & 0xff));
    buffer.write((int) ((value >> 8) & 0xff));
  }

  private static void writeU32(ByteArrayOutputStream buffer, long value) {
    buffer.write((int) (value & 0xff));
    buffer.write((int) ((value >> 8) & 0xff));
    buffer.write((int) ((value >> 16) & 0xff));
    buffer.write((int) ((value >> 24) & 0xff));
  }

  private static void writeI64(ByteArrayOutputStream buffer, long value) {
    for (int i = 0; i < 8; i++) {
      buffer.write((int) ((value >> (8 * i)) & 0xff));
    }
  }

  private static void writeFixed(ByteArrayOutputStream buffer, byte[] value, int length) {
    if (value == null) {
      value = new byte[0];
    }
    for (int i = 0; i < length; i++) {
      buffer.write(i < value.length ? (value[i] & 0xff) : 0);
    }
  }

  // ------------------------------------------------------------------
  // Static helpers and status mapping
  // ------------------------------------------------------------------

  private static EcdsaCertChain extractChainFromQuote(TdxEcdsaQuote quote) {
    if (quote == null) {
      throw new TdxException("quote is nil");
    }
    if (!(quote.getQeCertificationData().getCertificationData()
        instanceof QeReportCertificationData)) {
      throw new TdxException("certification data is not QeReportCertificationData");
    }
    QeReportCertificationData qeReportCertData =
        (QeReportCertificationData) quote.getQeCertificationData().getCertificationData();

    if (qeReportCertData.getQeCertificationData().getCertificationDataType()
        != TdxConstants.PCK_ID_PCK_CERT_CHAIN) {
      throw new TdxException("unsupported PCK cert chain format");
    }
    if (!(qeReportCertData.getQeCertificationData().getCertificationData() instanceof byte[])) {
      throw new TdxException("invalid PCK cert chain data");
    }
    byte[] certDataBytes =
        (byte[]) qeReportCertData.getQeCertificationData().getCertificationData();
    if (certDataBytes.length == 0) {
      throw new TdxException("empty PCK cert chain");
    }
    return SgxCertUtils.parseCertChain(certDataBytes);
  }

  private static int stringToTcbStatus(String tcbStatus, Set<String> validStatuses) {
    if (!validStatuses.contains(tcbStatus)) {
      return TdxConstants.STATUS_TCB_UNRECOGNIZED_STATUS;
    }
    Integer status = TdxConstants.TCB_STATUS_MAP.get(tcbStatus);
    if (status != null) {
      return status;
    }
    return TdxConstants.STATUS_TCB_UNRECOGNIZED_STATUS;
  }

  private static long statusToQuoteErr(int s) {
    switch (s) {
      case TdxConstants.STATUS_OK:
      case TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED:
      case TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED_CONFIGURATION_NEEDED:
        return TdxConstants.SGX_QL_SUCCESS;
      case TdxConstants.STATUS_MISSING_PARAMETERS:
        return TdxConstants.SGX_QL_ERROR_INVALID_PARAMETER;
      case TdxConstants.STATUS_UNSUPPORTED_QUOTE_FORMAT:
        return TdxConstants.SGX_QL_QUOTE_FORMAT_UNSUPPORTED;
      case TdxConstants.STATUS_INVALID_QE_REPORT_SIGNATURE:
        return TdxConstants.SGX_QL_QE_REPORT_INVALID_SIGNATURE;
      case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_UNSUPPORTED_FORMAT:
        return TdxConstants.SGX_QL_QE_REPORT_UNSUPPORTED_FORMAT;
      case TdxConstants.STATUS_UNSUPPORTED_PCK_CERT_FORMAT:
      case TdxConstants.STATUS_UNSUPPORTED_CERT_FORMAT:
        return TdxConstants.SGX_QL_PCK_CERT_UNSUPPORTED_FORMAT;
      case TdxConstants.STATUS_INVALID_PCK_CERT:
      case TdxConstants.STATUS_SGX_PCK_CERT_CHAIN_UNTRUSTED:
      case TdxConstants.STATUS_SGX_ROOT_CA_UNTRUSTED:
        return TdxConstants.SGX_QL_PCK_CERT_CHAIN_ERROR;
      case TdxConstants.STATUS_UNSUPPORTED_TCB_INFO_FORMAT:
      case TdxConstants.STATUS_SGX_TCB_INFO_UNSUPPORTED_FORMAT:
      case TdxConstants.STATUS_SGX_TCB_INFO_INVALID:
        return TdxConstants.SGX_QL_TCBINFO_UNSUPPORTED_FORMAT;
      case TdxConstants.STATUS_TCB_NOT_SUPPORTED:
        return TdxConstants.SGX_QL_TCB_NOT_SUPPORTED;
      case TdxConstants.STATUS_TCB_INFO_MISMATCH:
        return TdxConstants.SGX_QL_TCBINFO_MISMATCH;
      case TdxConstants.STATUS_SGX_QE_IDENTITY_UNSUPPORTED_FORMAT:
        return TdxConstants.SGX_QL_QEIDENTITY_UNSUPPORTED_FORMAT;
      case TdxConstants.STATUS_SGX_QE_IDENTITY_INVALID:
      case TdxConstants.STATUS_QE_IDENTITY_MISMATCH:
      case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_MISCSELECT_MISMATCH:
      case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ATTRIBUTES_MISMATCH:
      case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_MRENCLAVE_MISMATCH:
      case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_MRSIGNER_MISMATCH:
      case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVPRODID_MISMATCH:
        return TdxConstants.SGX_QL_QEIDENTITY_MISMATCH;
      case TdxConstants.STATUS_TCB_OUT_OF_DATE:
        return TdxConstants.SGX_QL_TCB_OUT_OF_DATE;
      case TdxConstants.STATUS_TCB_CONFIGURATION_NEEDED:
        return TdxConstants.SGX_QL_TCB_CONFIGURATION_NEEDED;
      case TdxConstants.STATUS_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED:
        return TdxConstants.SGX_QL_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED;
      case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_OUT_OF_DATE:
        return TdxConstants.SGX_QL_SGX_ENCLAVE_IDENTITY_OUT_OF_DATE;
      case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_OUT_OF_DATE:
        return TdxConstants.SGX_QL_SGX_ENCLAVE_REPORT_ISVSVN_OUT_OF_DATE;
      case TdxConstants.STATUS_QE_IDENTITY_OUT_OF_DATE:
        return TdxConstants.SGX_QL_QE_IDENTITY_OUT_OF_DATE;
      case TdxConstants.STATUS_SGX_TCB_INFO_EXPIRED:
        return TdxConstants.SGX_QL_SGX_TCB_INFO_EXPIRED;
      case TdxConstants.STATUS_SGX_PCK_CERT_CHAIN_EXPIRED:
        return TdxConstants.SGX_QL_SGX_PCK_CERT_CHAIN_EXPIRED;
      case TdxConstants.STATUS_SGX_CRL_EXPIRED:
        return TdxConstants.SGX_QL_SGX_CRL_EXPIRED;
      case TdxConstants.STATUS_SGX_SIGNING_CERT_CHAIN_EXPIRED:
        return TdxConstants.SGX_QL_SGX_SIGNING_CERT_CHAIN_EXPIRED;
      case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_EXPIRED:
        return TdxConstants.SGX_QL_SGX_ENCLAVE_IDENTITY_EXPIRED;
      case TdxConstants.STATUS_PCK_REVOKED:
      case TdxConstants.STATUS_SGX_PCK_REVOKED:
      case TdxConstants.STATUS_SGX_INTERMEDIATE_CA_REVOKED:
      case TdxConstants.STATUS_SGX_TCB_SIGNING_CERT_REVOKED:
        return TdxConstants.SGX_QL_PCK_REVOKED;
      case TdxConstants.STATUS_TCB_REVOKED:
      case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_REVOKED:
        return TdxConstants.SGX_QL_TCB_REVOKED;
      case TdxConstants.STATUS_UNSUPPORTED_QE_CERTIFICATION:
      case TdxConstants.STATUS_UNSUPPORTED_QE_CERTIFICATION_DATA_TYPE:
        return TdxConstants.SGX_QL_QUOTE_CERTIFICATION_DATA_UNSUPPORTED;
      case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_UNSUPPORTED_FORMAT:
      case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_UNSUPPORTED_VERSION:
      case TdxConstants.STATUS_UNSUPPORTED_QE_IDENTITY_FORMAT:
      case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_INVALID_SIGNATURE:
        return TdxConstants.SGX_QL_QEIDENTITY_CHAIN_ERROR;
      case TdxConstants.STATUS_TCB_INFO_INVALID_SIGNATURE:
      case TdxConstants.STATUS_SGX_TCB_SIGNING_CERT_CHAIN_UNTRUSTED:
        return TdxConstants.SGX_QL_TCBINFO_CHAIN_ERROR;
      case TdxConstants.STATUS_TCB_SW_HARDENING_NEEDED:
        return TdxConstants.SGX_QL_TCB_SW_HARDENING_NEEDED;
      case TdxConstants.STATUS_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED:
        return TdxConstants.SGX_QL_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED;
      case TdxConstants.STATUS_TDX_MODULE_MISMATCH:
        return TdxConstants.SGX_QL_TDX_MODULE_MISMATCH;
      case TdxConstants.STATUS_INVALID_QUOTE_SIGNATURE:
      case TdxConstants.STATUS_SGX_CRL_INVALID_SIGNATURE:
      case TdxConstants.STATUS_SGX_QE_IDENTITY_INVALID_SIGNATURE:
        return TdxConstants.SGX_QL_RESULT_INVALID_SIGNATURE;
      default:
        return TdxConstants.SGX_QL_ERROR_UNEXPECTED;
    }
  }

  private static long statusToQvResult(int s) {
    switch (s) {
      case TdxConstants.STATUS_OK:
        return TdxConstants.SGX_QL_QV_RESULT_OK;
      case TdxConstants.STATUS_INVALID_QUOTE_SIGNATURE:
      case TdxConstants.STATUS_INVALID_QE_REPORT_SIGNATURE:
      case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_INVALID_SIGNATURE:
      case TdxConstants.STATUS_SGX_QE_IDENTITY_INVALID_SIGNATURE:
      case TdxConstants.STATUS_SGX_CRL_INVALID_SIGNATURE:
      case TdxConstants.STATUS_TCB_INFO_INVALID_SIGNATURE:
        return TdxConstants.SGX_QL_QV_RESULT_INVALID_SIGNATURE;
      case TdxConstants.STATUS_PCK_REVOKED:
      case TdxConstants.STATUS_TCB_REVOKED:
      case TdxConstants.STATUS_SGX_TCB_SIGNING_CERT_REVOKED:
      case TdxConstants.STATUS_SGX_PCK_REVOKED:
      case TdxConstants.STATUS_SGX_INTERMEDIATE_CA_REVOKED:
        return TdxConstants.SGX_QL_QV_RESULT_REVOKED;
      case TdxConstants.STATUS_TCB_CONFIGURATION_NEEDED:
        return TdxConstants.SGX_QL_QV_RESULT_CONFIG_NEEDED;
      case TdxConstants.STATUS_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED:
        return TdxConstants.SGX_QL_QV_RESULT_OUT_OF_DATE_CONFIG_NEEDED;
      case TdxConstants.STATUS_TCB_OUT_OF_DATE:
      case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_OUT_OF_DATE:
      case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_OUT_OF_DATE:
      case TdxConstants.STATUS_QE_IDENTITY_OUT_OF_DATE:
        return TdxConstants.SGX_QL_QV_RESULT_OUT_OF_DATE;
      case TdxConstants.STATUS_TCB_SW_HARDENING_NEEDED:
        return TdxConstants.SGX_QL_QV_RESULT_SW_HARDENING_NEEDED;
      case TdxConstants.STATUS_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED:
        return TdxConstants.SGX_QL_QV_RESULT_CONFIG_AND_SW_HARDENING_NEEDED;
      case TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED:
        return TdxConstants.TEE_QV_RESULT_TD_RELAUNCH_ADVISED;
      case TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED_CONFIGURATION_NEEDED:
        return TdxConstants.TEE_QV_RESULT_TD_RELAUNCH_ADVISED_CONFIG_NEEDED;
      default:
        return TdxConstants.SGX_QL_QV_RESULT_UNSPECIFIED;
    }
  }

  private static boolean isConfigurationNeeded(int status) {
    return status == TdxConstants.STATUS_TCB_CONFIGURATION_NEEDED
        || status == TdxConstants.STATUS_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED
        || status == TdxConstants.STATUS_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED
        || status == TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED_CONFIGURATION_NEEDED;
  }

  private static boolean isNonTerminalError(int status) {
    switch (status) {
      case TdxConstants.STATUS_TCB_OUT_OF_DATE:
      case TdxConstants.STATUS_TCB_OUT_OF_DATE_CONFIGURATION_NEEDED:
      case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_OUT_OF_DATE:
      case TdxConstants.STATUS_SGX_ENCLAVE_REPORT_ISVSVN_OUT_OF_DATE:
      case TdxConstants.STATUS_QE_IDENTITY_OUT_OF_DATE:
      case TdxConstants.STATUS_SGX_TCB_INFO_EXPIRED:
      case TdxConstants.STATUS_SGX_PCK_CERT_CHAIN_EXPIRED:
      case TdxConstants.STATUS_SGX_CRL_EXPIRED:
      case TdxConstants.STATUS_SGX_SIGNING_CERT_CHAIN_EXPIRED:
      case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_EXPIRED:
      case TdxConstants.STATUS_TCB_CONFIGURATION_NEEDED:
      case TdxConstants.STATUS_TCB_SW_HARDENING_NEEDED:
      case TdxConstants.STATUS_TCB_CONFIGURATION_AND_SW_HARDENING_NEEDED:
      case TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED:
      case TdxConstants.STATUS_TCB_TD_RELAUNCH_ADVISED_CONFIGURATION_NEEDED:
        return true;
      default:
        return false;
    }
  }

  private static boolean isExpirationError(int status) {
    switch (status) {
      case TdxConstants.STATUS_SGX_TCB_INFO_EXPIRED:
      case TdxConstants.STATUS_SGX_PCK_CERT_CHAIN_EXPIRED:
      case TdxConstants.STATUS_SGX_CRL_EXPIRED:
      case TdxConstants.STATUS_SGX_SIGNING_CERT_CHAIN_EXPIRED:
      case TdxConstants.STATUS_SGX_ENCLAVE_IDENTITY_EXPIRED:
        return true;
      default:
        return false;
    }
  }

  // ------------------------------------------------------------------
  // Low-level helpers
  // ------------------------------------------------------------------

  private static byte[] uncompressedPublicKey(ECPublicKey key) {
    byte[] x = unsignedBytes(key.getW().getAffineX());
    byte[] y = unsignedBytes(key.getW().getAffineY());
    byte[] out = new byte[1 + x.length + y.length];
    out[0] = 0x04;
    System.arraycopy(x, 0, out, 1, x.length);
    System.arraycopy(y, 0, out, 1 + x.length, y.length);
    return out;
  }

  private static byte[] unsignedBytes(BigInteger value) {
    byte[] bytes = value.toByteArray();
    if (bytes.length > 1 && bytes[0] == 0) {
      return Arrays.copyOfRange(bytes, 1, bytes.length);
    }
    return bytes;
  }

  private static boolean certSignatureValid(X509Certificate cert, X509Certificate issuer) {
    try {
      cert.verify(issuer.getPublicKey());
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  private static boolean crlSignatureValid(X509CRL crl, X509Certificate issuer) {
    try {
      crl.verify(issuer.getPublicKey());
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  private static String crlIssuerString(X509CRL crl) {
    return crl.getIssuerX500Principal().getName();
  }

  private static boolean isRevoked(X509CRL crl, X509Certificate cert) {
    Set<? extends X509CRLEntry> entries = crl.getRevokedCertificates();
    if (entries == null) {
      return false;
    }
    for (X509CRLEntry entry : entries) {
      if (entry.getSerialNumber().equals(cert.getSerialNumber())) {
        return true;
      }
    }
    return false;
  }

  private static Date crlNextUpdate(X509CRL crl) {
    return crl.getNextUpdate();
  }

  private static long crlNextUpdateEpoch(X509CRL crl) {
    Date date = crl.getNextUpdate();
    return date == null ? 0 : date.getTime() / 1000L;
  }

  private static long crlThisUpdate(X509CRL crl) {
    Date date = crl.getThisUpdate();
    return date == null ? 0 : date.getTime() / 1000L;
  }

  private static long crlNumber(X509CRL crl) {
    byte[] encoded = crl.getExtensionValue("2.5.29.20");
    if (encoded == null) {
      return 0;
    }
    try {
      byte[] value = SgxCertUtils.unwrapExtensionValue(encoded);
      ASN1Integer integer = ASN1Integer.getInstance(ASN1Primitive.fromByteArray(value));
      return integer.getValue().longValue();
    } catch (Exception ignored) {
      // fall through
    }
    return 0;
  }

  private static Long parseRfc3339(String value) {
    if (value == null || value.isEmpty()) {
      return null;
    }
    try {
      return OffsetDateTime.parse(value).toEpochSecond();
    } catch (Exception e) {
      return null;
    }
  }

  private static byte[] hexDecode(String hex) {
    if (hex == null) {
      throw new TdxException("hex string is null");
    }
    return CryptoUtils.fromHex(hex);
  }

  private static int len(String value) {
    return value == null ? 0 : value.length();
  }

  private static void debugf(String format, Object... args) {
    if (DEBUG_ENABLED) {
      LOGGER.debug("[DEBUG][TDX] " + String.format(format, args));
    }
  }
}
