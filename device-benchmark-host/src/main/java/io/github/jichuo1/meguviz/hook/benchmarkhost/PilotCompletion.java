// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.benchmarkhost;

/** Preserve the first operation failure and report cleanup without hiding a fatal event. */
final class PilotCompletion {
    private PilotCompletion() { }

    static String cleanupFailure(String firstDetail, boolean completed, String cleanupDetail) {
        return completed ? cleanupDetail : firstDetail + ";" + cleanupDetail;
    }

    static Error errorToRethrow(Error first, Throwable cleanup) {
        if (!(cleanup instanceof Error)) return first;
        if (first == null || (isFatal(cleanup) && !isFatal(first))) return (Error) cleanup;
        return first;
    }

    @SuppressWarnings("removal")
    private static boolean isFatal(Throwable failure) {
        return failure instanceof VirtualMachineError || failure instanceof ThreadDeath;
    }
}
