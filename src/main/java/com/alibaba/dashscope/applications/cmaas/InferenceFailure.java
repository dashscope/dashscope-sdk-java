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

package com.alibaba.dashscope.applications.cmaas;

/**
 * Package-private envelope for inference failures. The cause is the user-facing error; the envelope
 * additionally carries the session attestation so transparency reports keep the proof material on
 * failure paths — mirrors Go's {@code httpCompletionForError(session, err)}, which returns an
 * attestation-bearing completion alongside the error.
 */
final class InferenceFailure extends RuntimeException {

  private final AttestationResult attestation;

  InferenceFailure(RuntimeException cause, AttestationResult attestation) {
    super(cause);
    this.attestation = attestation;
  }

  AttestationResult attestation() {
    return attestation;
  }

  RuntimeException userError() {
    return (RuntimeException) getCause();
  }
}
