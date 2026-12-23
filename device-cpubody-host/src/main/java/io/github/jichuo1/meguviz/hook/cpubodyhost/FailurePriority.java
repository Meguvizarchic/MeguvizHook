// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.cpubodyhost;

/** Retain the original failure unless cleanup reports a fatal VM event. */
final class FailurePriority {
    private FailurePriority() { }
    static Throwable combine(Throwable original, Throwable cleanup) {
        if (original == null) return cleanup;
        if (cleanup == original) return original;
        if (isFatal(cleanup) && !isFatal(original)) {
            cleanup.addSuppressed(original);
            return cleanup;
        }
        original.addSuppressed(cleanup);
        return original;
    }
    static boolean isFatal(Throwable value) {
        return value instanceof VirtualMachineError || value instanceof ThreadDeath;
    }
}
