// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.cpubodyhost;

/** Explicit bridge; absent module means the diagnostic does not run. */
public final class ProbeControl {
    private ProbeControl() { }
    public static boolean configure(String runId, String backend, String workload, String control,
                                    int warmup, int samples) { return false; }
    public static boolean finish(String runId) { return false; }
}
