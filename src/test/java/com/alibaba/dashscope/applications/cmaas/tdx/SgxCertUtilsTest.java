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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.cert.X509Certificate;
import java.util.Date;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.Test;

public class SgxCertUtilsTest {

  @Test
  public void preservesEpochZeroIssueDate() throws Exception {
    EcdsaCertChain chain = new EcdsaCertChain();
    chain.setRootCA(certificate(0, 2_100_000_000L));
    chain.setPCKCert(certificate(1_000_000_000L, 2_000_000_000L));
    assertArrayEquals(
        new long[] {0, 2_000_000_000L, 1_000_000_000L, 2_100_000_000L},
        SgxCertUtils.getCertChainDates(chain));
  }

  @Test
  public void preservesEpochZeroExpirationDate() throws Exception {
    EcdsaCertChain chain = new EcdsaCertChain();
    chain.setRootCA(certificate(-2000, 2_100_000_000L));
    chain.setPCKCert(certificate(-1000, 0));
    assertArrayEquals(
        new long[] {-2000, 0, -1000, 2_100_000_000L}, SgxCertUtils.getCertChainDates(chain));
  }

  @Test
  public void emptyChainHasNoDates() {
    assertArrayEquals(new long[4], SgxCertUtils.getCertChainDates(null));
    assertArrayEquals(new long[4], SgxCertUtils.getCertChainDates(new EcdsaCertChain()));
  }

  private static X509Certificate certificate(long issue, long expiration) throws Exception {
    KeyPair keyPair = CryptoUtils.generateP256KeyPair();
    X500Name name = new X500Name("CN=Date Test");
    JcaX509v3CertificateBuilder builder =
        new JcaX509v3CertificateBuilder(
            name,
            BigInteger.ONE,
            new Date(issue * 1000L),
            new Date(expiration * 1000L),
            name,
            keyPair.getPublic());
    return new JcaX509CertificateConverter()
        .getCertificate(
            builder.build(
                new JcaContentSignerBuilder("SHA256withECDSA").build(keyPair.getPrivate())));
  }
}
