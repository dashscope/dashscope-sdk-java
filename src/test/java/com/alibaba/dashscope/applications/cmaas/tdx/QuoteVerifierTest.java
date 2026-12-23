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

import static com.alibaba.dashscope.applications.cmaas.tdx.TdxQuoteParseTest.load;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;

public class QuoteVerifierTest {

  @Test
  public void invalidQuoteNeverFetchesCollateral() throws Exception {
    AtomicBoolean fetched = new AtomicBoolean();
    QuoteVerifier verifier =
        withCollateral(
            quote -> {
              fetched.set(true);
              return null;
            });

    QuoteVerificationOutcome outcome = verifier.verifyQuote(new byte[0]);

    assertEquals(TdxConstants.SGX_QL_ERROR_INVALID_PARAMETER, outcome.getErrorType());
    assertFalse(fetched.get(), "collateral must not be fetched for an unparsable quote");
  }

  @Test
  public void unknownCollateralVersionIsRejected() throws Exception {
    Collateral collateral = new Collateral();
    collateral.setVersion(0x99);
    QuoteVerifier verifier = withCollateral(quote -> collateral);

    QuoteVerificationOutcome outcome =
        verifier.verifyQuote(load("/cmaas/tdx/quote/tdx_quote_pai.dat"));

    assertEquals(TdxConstants.SGX_QL_COLLATERAL_VERSION_NOT_SUPPORTED, outcome.getErrorType());
  }

  @Test
  public void providerFailureMapsToUnableToGetCollateral() throws Exception {
    QuoteVerifier verifier =
        withCollateral(
            quote -> {
              throw new TdxException("pccs unavailable");
            });

    QuoteVerificationOutcome outcome =
        verifier.verifyQuote(load("/cmaas/tdx/quote/tdx_quote_pai.dat"));

    assertEquals(TdxConstants.SGX_QL_UNABLE_TO_GET_COLLATERAL, outcome.getErrorType());
  }

  @Test
  public void nullCollateralMapsToInvalidParameter() throws Exception {
    QuoteVerifier verifier = withCollateral(quote -> null);

    QuoteVerificationOutcome outcome =
        verifier.verifyQuote(load("/cmaas/tdx/quote/tdx_quote_pai.dat"));

    assertEquals(TdxConstants.SGX_QL_ERROR_INVALID_PARAMETER, outcome.getErrorType());
  }

  @Test
  public void malformedTcbInfoIsReportedWithoutThrowing() throws Exception {
    Collateral collateral = new Collateral();
    collateral.setVersion(TdxConstants.QVE_COLLATERAL_VERSION4);
    QuoteVerifier verifier = withCollateral(quote -> collateral);

    QuoteVerificationOutcome outcome =
        verifier.verifyQuote(load("/cmaas/tdx/quote/tdx_quote_pai.dat"));

    assertEquals(TdxConstants.SGX_QL_TCBINFO_UNSUPPORTED_FORMAT, outcome.getErrorType());
    assertTrue(outcome.getResult() != null);
  }

  @Test
  public void collateralRequestsUseTheInjectedTransport() throws Exception {
    AtomicInteger firstHits = new AtomicInteger();
    AtomicInteger secondHits = new AtomicInteger();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          exchange.sendResponseHeaders(404, -1);
          exchange.close();
        });
    server.start();
    try {
      String pccsUrl =
          "http://127.0.0.1:" + server.getAddress().getPort() + "/sgx/certification/v4/";
      QuoteVerifier first = new QuoteVerifier(pccsUrl, countingClient(firstHits));
      QuoteVerifier second = new QuoteVerifier(pccsUrl, countingClient(secondHits));
      byte[] quote = load("/cmaas/tdx/quote/tdx_quote_pai.dat");

      first.verifyQuote(quote);
      assertTrue(firstHits.get() > 0, "first verifier must fetch collateral over its transport");
      assertEquals(0, secondHits.get(), "second transport must stay untouched");
      int firstHitsBefore = firstHits.get();

      second.verifyQuote(quote);
      assertTrue(secondHits.get() > 0, "second verifier must fetch collateral over its transport");
      assertEquals(firstHitsBefore, firstHits.get(), "first transport must not be reused");
    } finally {
      server.stop(0);
    }
  }

  private static OkHttpClient countingClient(AtomicInteger hits) {
    return new OkHttpClient.Builder()
        .addInterceptor(
            chain -> {
              hits.incrementAndGet();
              return chain.proceed(chain.request());
            })
        .build();
  }

  private static QuoteVerifier withCollateral(CollateralProviderInterface provider)
      throws Exception {
    QuoteVerifier verifier = new QuoteVerifier("https://pccs.example.invalid/");
    Field field = QuoteVerifier.class.getDeclaredField("collateralProvider");
    field.setAccessible(true);
    field.set(verifier, provider);
    return verifier;
  }
}
