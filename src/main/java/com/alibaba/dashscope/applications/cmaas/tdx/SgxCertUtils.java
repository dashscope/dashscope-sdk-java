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
import java.io.ByteArrayInputStream;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.stream.Collectors;
import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;
import org.bouncycastle.asn1.ASN1Boolean;
import org.bouncycastle.asn1.ASN1Encodable;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.ASN1OctetString;
import org.bouncycastle.asn1.ASN1Primitive;
import org.bouncycastle.asn1.ASN1Sequence;
import org.bouncycastle.asn1.DERIA5String;
import org.bouncycastle.asn1.x509.CRLDistPoint;
import org.bouncycastle.asn1.x509.DistributionPoint;
import org.bouncycastle.asn1.x509.DistributionPointName;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;

/** Port of {@code pkg/tdx/utils.go} certificate and SGX-extension helpers. */
public final class SgxCertUtils {

  private SgxCertUtils() {}

  // ------------------------------------------------------------------
  // Certificate chain parsing
  // ------------------------------------------------------------------

  public static EcdsaCertChain parseCertChain(byte[] certData) {
    EcdsaCertChain chain = new EcdsaCertChain();

    List<X509Certificate> certificates = new ArrayList<>();
    try {
      CertificateFactory factory = CertificateFactory.getInstance("X.509");
      // Handles PEM chains, a single DER certificate and PKCS#7 in one pass. Malformed input
      // fails as a whole instead of silently dropping individual blocks.
      for (Certificate cert : factory.generateCertificates(new ByteArrayInputStream(certData))) {
        certificates.add((X509Certificate) cert);
      }
    } catch (CertificateException e) {
      throw new TdxException("failed to parse certificate chain: " + CmaasErrors.message(e), e);
    }

    if (certificates.isEmpty()) {
      throw new TdxException("no certificates found in certification data");
    }
    chain.setCertificates(certificates);

    for (X509Certificate cert : certificates) {
      if (subjectString(cert).equals(issuerString(cert))) {
        chain.setRootCA(cert);
      }

      boolean isTopmost = true;
      for (X509Certificate otherCert : certificates) {
        if (!subjectString(otherCert).equals(subjectString(cert))
            && issuerString(otherCert).equals(subjectString(cert))) {
          isTopmost = false;
          break;
        }
      }
      if (isTopmost) {
        chain.setTopMostCert(cert);
      }
      if (commonName(cert).contains(TdxConstants.SGX_PCK_CN_PHRASE)) {
        chain.setPCKCert(cert);
      }
    }

    return chain;
  }

  public static X509Certificate getIntermediateCert(EcdsaCertChain chain) {
    if (chain == null || chain.getCertificates() == null) {
      return null;
    }
    for (X509Certificate cert : chain.getCertificates()) {
      if (!subjectString(cert).equals(issuerString(cert))
          && commonName(cert).contains(TdxConstants.SGX_INTERMEDIATE_CN_PHRASE)) {
        return cert;
      }
    }
    return null;
  }

  public static String subjectString(X509Certificate cert) {
    return cert.getSubjectX500Principal().getName();
  }

  public static String issuerString(X509Certificate cert) {
    return cert.getIssuerX500Principal().getName();
  }

  public static String commonName(X509Certificate cert) {
    return commonName(cert.getSubjectX500Principal().getName());
  }

  public static String commonName(String distinguishedName) {
    try {
      LdapName name = new LdapName(distinguishedName);
      for (Rdn rdn : name.getRdns()) {
        if ("CN".equalsIgnoreCase(rdn.getType())) {
          return String.valueOf(rdn.getValue());
        }
      }
    } catch (Exception ignored) {
      // fall through
    }
    return "";
  }

  // ------------------------------------------------------------------
  // Quote signed data / QE report extraction
  // ------------------------------------------------------------------

  public static byte[] extractQuoteSignedData(byte[] rawQuote) {
    if (rawQuote == null || rawQuote.length < 48) {
      throw new TdxException("quote too short to extract signed data");
    }

    int version = LittleEndian.uint16(rawQuote, 0);
    long teeType = LittleEndian.uint32(rawQuote, 4);

    int signedDataSize;
    if (version == TdxConstants.QUOTE_VERSION_5) {
      signedDataSize = 48 + 6;
      if (rawQuote.length < 50) {
        throw new TdxException("quote too short to read body descriptor");
      }
      int bodyType = LittleEndian.uint16(rawQuote, 48);
      switch (bodyType) {
        case TdxConstants.BODY_TD_REPORT10_TYPE:
          signedDataSize += 584;
          break;
        case TdxConstants.BODY_TD_REPORT15_TYPE:
          signedDataSize += 648;
          break;
        case TdxConstants.BODY_SGX_ENCLAVE_REPORT_TYPE:
          signedDataSize += 384;
          break;
        default:
          throw new TdxException("unsupported body type: " + bodyType);
      }
    } else {
      signedDataSize = 48;
      if (teeType == TdxConstants.TEE_TYPE_SGX) {
        signedDataSize += 384;
      } else if (teeType == TdxConstants.TEE_TYPE_TDX) {
        signedDataSize += 584;
      } else {
        throw new TdxException("unsupported TEE type: " + teeType);
      }
    }

    if (signedDataSize > rawQuote.length) {
      throw new TdxException(
          "quote too short for signed data extraction: need "
              + signedDataSize
              + " bytes, have "
              + rawQuote.length);
    }
    return Arrays.copyOfRange(rawQuote, 0, signedDataSize);
  }

  public static byte[] extractQeReportBytes(byte[] rawQuote, TdxEcdsaQuote quote) {
    if (quote == null) {
      throw new TdxException("quote is nil");
    }

    int offset = 48;
    if (quote.getHeader().getVersion() == TdxConstants.QUOTE_VERSION_5) {
      offset += 6;
    }

    Object report = quote.getReport();
    if (report instanceof EnclaveReportBody) {
      offset += 384;
    } else if (report instanceof TdReport10) {
      offset += 584;
    } else if (report instanceof TdReport15) {
      offset += 648;
    } else {
      throw new TdxException(
          "unsupported report type for QE Report extraction: "
              + (report == null ? "null" : report.getClass().getSimpleName()));
    }

    offset += 4;
    offset += 64;
    offset += 64;
    offset += 6;

    if (offset + 384 > rawQuote.length) {
      throw new TdxException(
          "quote too short to extract QE Report: need "
              + (offset + 384)
              + " bytes, have "
              + rawQuote.length);
    }
    return Arrays.copyOfRange(rawQuote, offset, offset + 384);
  }

  public static EcdsaCertChain parseCertificateChainFromQuote(TdxEcdsaQuote quote) {
    if (quote == null) {
      throw new TdxException("quote is nil");
    }
    if (quote.getQeCertificationData().getCertificationDataType()
        != TdxConstants.PCK_ID_QE_REPORT_CERTIFICATION_DATA) {
      throw new TdxException(
          "unsupported certification data type: "
              + quote.getQeCertificationData().getCertificationDataType());
    }
    Object data = quote.getQeCertificationData().getCertificationData();
    if (!(data instanceof QeReportCertificationData)) {
      throw new TdxException(
          "certification data is not QeReportCertificationData type, got "
              + (data == null ? "null" : data.getClass().getSimpleName()));
    }
    QeReportCertificationData qeReportCertData = (QeReportCertificationData) data;
    Object inner = qeReportCertData.getQeCertificationData().getCertificationData();
    if (!(inner instanceof byte[])) {
      throw new TdxException(
          "inner certification data is not byte[] type, got "
              + (inner == null ? "null" : inner.getClass().getSimpleName()));
    }
    byte[] certData = (byte[]) inner;
    if (certData.length == 0) {
      throw new TdxException("certification data is empty");
    }
    EcdsaCertChain chain = parseCertChain(certData);
    if (chain.getPCKCert() == null) {
      throw new TdxException("PCK certificate is missing from quote certificate chain");
    }
    return chain;
  }

  // ------------------------------------------------------------------
  // ASN.1 helpers (BouncyCastle)
  // ------------------------------------------------------------------

  private static ASN1Primitive asPrimitive(byte[] data) {
    try {
      return ASN1Primitive.fromByteArray(data);
    } catch (Exception e) {
      throw new TdxException("failed to parse ASN.1: " + CmaasErrors.message(e), e);
    }
  }

  /** Unwraps the DER OCTET STRING returned by {@code X509Certificate.getExtensionValue}. */
  public static byte[] unwrapExtensionValue(byte[] encoded) {
    ASN1Primitive primitive = asPrimitive(encoded);
    if (primitive instanceof ASN1OctetString) {
      return ((ASN1OctetString) primitive).getOctets();
    }
    return encoded;
  }

  private static byte[] getExtensionValue(X509Certificate cert, int[] oid) {
    byte[] encoded = cert.getExtensionValue(oidString(oid));
    if (encoded == null) {
      return null;
    }
    return unwrapExtensionValue(encoded);
  }

  private static String oidString(int[] oid) {
    return Arrays.stream(oid).mapToObj(String::valueOf).collect(Collectors.joining("."));
  }

  private static boolean oidEquals(ASN1ObjectIdentifier oid, int[] expected) {
    return oid != null && oid.getId().equals(oidString(expected));
  }

  private static ASN1Sequence asSequence(byte[] data) {
    return ASN1Sequence.getInstance(asPrimitive(data));
  }

  // ------------------------------------------------------------------
  // SGX extension parsing
  // ------------------------------------------------------------------

  private static final class SgxEntry {
    ASN1ObjectIdentifier oid;
    ASN1Encodable value;
  }

  private static List<SgxEntry> parseSgxEntries(byte[] extData) {
    if (extData.length < 10) {
      throw new TdxException("SGX extension data too short: " + extData.length + " bytes");
    }
    ASN1Sequence outer;
    try {
      outer = asSequence(extData);
    } catch (RuntimeException e) {
      throw new TdxException("failed to parse SGX extension ASN.1: " + CmaasErrors.message(e), e);
    }
    List<SgxEntry> entries = new ArrayList<>();
    for (int i = 0; i < outer.size(); i++) {
      ASN1Encodable element = outer.getObjectAt(i);
      ASN1Sequence tuple;
      try {
        tuple = ASN1Sequence.getInstance(element);
      } catch (RuntimeException e) {
        continue;
      }
      if (tuple.size() < 2) {
        continue;
      }
      ASN1ObjectIdentifier oid = ASN1ObjectIdentifier.getInstance(tuple.getObjectAt(0));
      SgxEntry entry = new SgxEntry();
      entry.oid = oid;
      entry.value = tuple.getObjectAt(1);
      entries.add(entry);
    }
    return entries;
  }

  public static byte[][] extractSgxExtensions(X509Certificate pckCert) {
    if (pckCert == null) {
      throw new TdxException("PCK certificate is nil");
    }
    byte[] extension = getExtensionValue(pckCert, TdxConstants.OIDSGXExtension);
    if (extension == null) {
      throw new TdxException("SGX extension not found in PCK certificate");
    }
    try {
      return parseSgxExtensionData(extension);
    } catch (TdxException e) {
      throw new TdxException("failed to parse SGX extension data: " + CmaasErrors.message(e), e);
    }
  }

  public static byte[][] parseSgxExtensionData(byte[] extData) {
    List<SgxEntry> entries = parseSgxEntries(extData);

    byte[] fmspc = null;
    byte[] pceid = null;
    for (SgxEntry entry : entries) {
      if (oidEquals(entry.oid, TdxConstants.OIDSGXFmspc)) {
        if (entry.value instanceof ASN1OctetString) {
          fmspc = ((ASN1OctetString) entry.value).getOctets();
        }
      } else if (oidEquals(entry.oid, TdxConstants.OIDSGXPceid)) {
        if (entry.value instanceof ASN1OctetString) {
          pceid = ((ASN1OctetString) entry.value).getOctets();
        }
      }
    }

    if (fmspc == null || fmspc.length == 0) {
      throw new TdxException("FMSPC not found in SGX extension");
    }
    if (pceid == null || pceid.length == 0) {
      throw new TdxException("PCEID not found in SGX extension");
    }
    if (fmspc.length != 6) {
      throw new TdxException("invalid FMSPC length: expected 6 bytes, got " + fmspc.length);
    }
    if (pceid.length != 2) {
      throw new TdxException("invalid PCEID length: expected 2 bytes, got " + pceid.length);
    }
    return new byte[][] {fmspc, pceid};
  }

  public static PCKCertificateFlags extractPckCertificateFlags(X509Certificate pckCert) {
    if (pckCert == null) {
      throw new TdxException("PCK certificate is nil");
    }
    PCKCertificateFlags flags = new PCKCertificateFlags();
    byte[] extension = getExtensionValue(pckCert, TdxConstants.OIDSGXExtension);
    if (extension == null) {
      return flags;
    }
    parsePckConfigurationFlags(extension, flags);
    return flags;
  }

  private static void parsePckConfigurationFlags(byte[] extData, PCKCertificateFlags flags) {
    if (extData.length < 10) {
      throw new TdxException("SGX extension data too short: " + extData.length + " bytes");
    }
    for (SgxEntry entry : parseSgxEntries(extData)) {
      if (oidEquals(entry.oid, TdxConstants.OIDSGXDynamicPlatform)) {
        flags.setDynamicPlatform(booleanFlag(entry.value));
      } else if (oidEquals(entry.oid, TdxConstants.OIDSGXCachedKeys)) {
        flags.setCachedKeys(booleanFlag(entry.value));
      } else if (oidEquals(entry.oid, TdxConstants.OIDSGXSmtEnabled)) {
        flags.setSmtEnabled(booleanFlag(entry.value));
      }
    }
  }

  private static int booleanFlag(ASN1Encodable value) {
    if (value instanceof ASN1Boolean) {
      return ((ASN1Boolean) value).isTrue() ? 2 : 1;
    }
    return 0;
  }

  public static byte[] extractCpuSvnFromSgxExtensions(X509Certificate pckCert) {
    if (pckCert == null) {
      throw new TdxException("PCK certificate is nil");
    }
    byte[] extension = getExtensionValue(pckCert, TdxConstants.OIDSGXExtension);
    if (extension == null) {
      throw new TdxException("SGX extension not found in PCK certificate");
    }
    try {
      return parseCpuSvnFromTcbInSgxExtension(extension);
    } catch (TdxException e) {
      throw new TdxException(
          "failed to parse CPU SVN from SGX extension: " + CmaasErrors.message(e), e);
    }
  }

  public static byte[] parseCpuSvnFromTcbInSgxExtension(byte[] extensionData) {
    ASN1Sequence sequence;
    try {
      sequence = asSequence(extensionData);
    } catch (RuntimeException e) {
      throw new TdxException("failed to parse SGX extension ASN.1: " + CmaasErrors.message(e), e);
    }
    for (int i = 0; i < sequence.size(); i++) {
      ASN1Sequence tuple;
      try {
        tuple = ASN1Sequence.getInstance(sequence.getObjectAt(i));
      } catch (RuntimeException e) {
        continue;
      }
      if (tuple.size() < 2) {
        continue;
      }
      ASN1ObjectIdentifier oid = ASN1ObjectIdentifier.getInstance(tuple.getObjectAt(0));
      if (oidEquals(oid, TdxConstants.OIDSGXTcb)) {
        try {
          return cpuSvnFromTcbSequence(ASN1Sequence.getInstance(tuple.getObjectAt(1)));
        } catch (RuntimeException ignored) {
          // keep looking
        }
      }
    }
    throw new TdxException("TCB extension not found in SGX extension");
  }

  private static byte[] cpuSvnFromTcbSequence(ASN1Sequence tcbSequence) {
    for (int i = 0; i < tcbSequence.size(); i++) {
      ASN1Sequence component;
      try {
        component = ASN1Sequence.getInstance(tcbSequence.getObjectAt(i));
      } catch (RuntimeException e) {
        continue;
      }
      if (component.size() < 2) {
        continue;
      }
      ASN1ObjectIdentifier oid = ASN1ObjectIdentifier.getInstance(component.getObjectAt(0));
      if (oidEquals(oid, TdxConstants.OIDSGXCpuSvn)) {
        ASN1Encodable value = component.getObjectAt(1);
        if (value instanceof ASN1OctetString) {
          return ((ASN1OctetString) value).getOctets();
        }
      }
    }
    throw new TdxException("CPU SVN not found in TCB extension");
  }

  public static int extractPceSvnFromSgxExtensions(X509Certificate pckCert) {
    if (pckCert == null) {
      throw new TdxException("PCK certificate is nil");
    }
    byte[] extension = getExtensionValue(pckCert, TdxConstants.OIDSGXExtension);
    if (extension == null) {
      throw new TdxException("SGX extension not found in certificate");
    }
    return parsePceSvnFromTcbInSgxExtension(extension);
  }

  public static int parsePceSvnFromTcbInSgxExtension(byte[] extensionData) {
    ASN1Sequence sequence;
    try {
      sequence = asSequence(extensionData);
    } catch (RuntimeException e) {
      throw new TdxException("failed to parse SGX extension ASN.1: " + CmaasErrors.message(e), e);
    }
    for (int i = 0; i < sequence.size(); i++) {
      ASN1Sequence tuple;
      try {
        tuple = ASN1Sequence.getInstance(sequence.getObjectAt(i));
      } catch (RuntimeException e) {
        continue;
      }
      if (tuple.size() < 2) {
        continue;
      }
      ASN1ObjectIdentifier oid = ASN1ObjectIdentifier.getInstance(tuple.getObjectAt(0));
      if (oidEquals(oid, TdxConstants.OIDSGXTcb)) {
        try {
          return pceSvnFromTcbSequence(ASN1Sequence.getInstance(tuple.getObjectAt(1)));
        } catch (RuntimeException ignored) {
          // keep looking
        }
      }
      if (oidEquals(oid, TdxConstants.OIDSGXPceSvn)) {
        ASN1Encodable value = tuple.getObjectAt(1);
        if (value instanceof ASN1Integer) {
          return ((ASN1Integer) value).getValue().intValue() & 0xffff;
        }
      }
    }
    throw new TdxException("TCB extension not found in SGX extension");
  }

  private static int pceSvnFromTcbSequence(ASN1Sequence tcbSequence) {
    for (int i = 0; i < tcbSequence.size(); i++) {
      ASN1Sequence component;
      try {
        component = ASN1Sequence.getInstance(tcbSequence.getObjectAt(i));
      } catch (RuntimeException e) {
        continue;
      }
      if (component.size() < 2) {
        continue;
      }
      ASN1ObjectIdentifier oid = ASN1ObjectIdentifier.getInstance(component.getObjectAt(0));
      if (oidEquals(oid, TdxConstants.OIDSGXPceSvn)) {
        ASN1Encodable value = component.getObjectAt(1);
        if (value instanceof ASN1Integer) {
          return ((ASN1Integer) value).getValue().intValue() & 0xffff;
        }
      }
    }
    throw new TdxException("PCE SVN not found in TCB extension");
  }

  public static byte[] extractPlatformInstanceIdFromCert(X509Certificate pckCert) {
    if (pckCert == null) {
      throw new TdxException("PCK certificate is nil");
    }
    byte[] extension = getExtensionValue(pckCert, TdxConstants.OIDSGXPlatformInstanceID);
    if (extension == null) {
      throw new TdxException("PlatformInstanceID extension not found");
    }
    ASN1OctetString value = ASN1OctetString.getInstance(asPrimitive(extension));
    byte[] bytes = value.getOctets();
    if (bytes.length != 16) {
      throw new TdxException("PlatformInstanceID length invalid: " + bytes.length);
    }
    return bytes.clone();
  }

  /** Extracts the first CRL distribution point URI (for Intel's root CRL lookup). */
  public static String firstCrlDistributionPoint(X509Certificate cert) {
    byte[] encoded = cert.getExtensionValue("2.5.29.31");
    if (encoded == null) {
      return null;
    }
    byte[] value = unwrapExtensionValue(encoded);
    try {
      CRLDistPoint distPoint = CRLDistPoint.getInstance(asPrimitive(value));
      DistributionPoint[] points = distPoint.getDistributionPoints();
      if (points == null) {
        return null;
      }
      for (DistributionPoint point : points) {
        DistributionPointName name = point.getDistributionPoint();
        if (name == null || name.getType() != DistributionPointName.FULL_NAME) {
          continue;
        }
        GeneralNames generalNames = GeneralNames.getInstance(name.getName());
        for (GeneralName generalName : generalNames.getNames()) {
          if (generalName.getTagNo() == GeneralName.uniformResourceIdentifier) {
            return DERIA5String.getInstance(generalName.getName()).getString();
          }
        }
      }
    } catch (RuntimeException ignored) {
      // fall through
    }
    return null;
  }

  // ------------------------------------------------------------------
  // Dates and misc helpers
  // ------------------------------------------------------------------

  /**
   * @return {earliestIssue, earliestExpiration, latestIssue, latestExpiration}.
   */
  public static long[] getCertChainDates(EcdsaCertChain certChain) {
    if (certChain == null) {
      return new long[4];
    }
    List<X509Certificate> certs = new ArrayList<>();
    if (certChain.getRootCA() != null) {
      certs.add(certChain.getRootCA());
    }
    X509Certificate intermediateCA = getIntermediateCert(certChain);
    if (intermediateCA != null) {
      certs.add(intermediateCA);
    }
    if (certChain.getPCKCert() != null) {
      certs.add(certChain.getPCKCert());
    }
    if (certs.isEmpty()) {
      return new long[4];
    }
    LongSummaryStatistics issues =
        certs.stream()
            .mapToLong(cert -> cert.getNotBefore().toInstant().getEpochSecond())
            .summaryStatistics();
    LongSummaryStatistics expirations =
        certs.stream()
            .mapToLong(cert -> cert.getNotAfter().toInstant().getEpochSecond())
            .summaryStatistics();
    return new long[] {
      issues.getMin(), expirations.getMin(), issues.getMax(), expirations.getMax()
    };
  }

  public static long minElement(long[] slice) {
    return Arrays.stream(slice).filter(value -> value != 0).min().orElse(0);
  }

  public static long maxElement(long[] slice) {
    return Arrays.stream(slice).max().orElse(0);
  }

  public static int bytesToUint16(byte[] bytes) {
    if (bytes.length < 2) {
      return 0;
    }
    return LittleEndian.uint16(bytes, 0);
  }

  public static long bytesToUint32(byte[] bytes) {
    if (bytes.length < 4) {
      return 0;
    }
    return LittleEndian.uint32(bytes, 0);
  }

  public static byte[] applyMask(byte[] data, byte[] mask) {
    byte[] result = new byte[data.length];
    for (int i = 0; i < data.length && i < mask.length; i++) {
      result[i] = (byte) (data[i] & mask[i]);
    }
    return result;
  }
}
