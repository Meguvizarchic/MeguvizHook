// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dex.example;

import io.github.jichuo1.dexmeguviz.NativeEngine;
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.dex.DexRefHookBridge;

/** Complete Java 17 example: caller owns the Snapshot, selection, freshness and registration. */
public final class BatchLocateExample {
    private BatchLocateExample() { }

    public static DexRefHookBridge.QueryBatch locate(NativeEngine.Snapshot borrowed,
                                                      byte[][] existingDexRules, ClassLoader hostLoader) {
        return DexRefHookBridge.queryAndBindBatch(borrowed, existingDexRules, hostLoader, 128);
    }

    /** Call only after the caller validates the selected occurrence, origin and current context. */
    public static RegistrationReceipt installSelected(HookEnvironment environment,
                                                        DexRefHookBridge.CandidateBinding selected,
                                                        Object constantResult) {
        return environment.install(selected.hook("feature.id", "module.owner")
                .replaceConstant(constantResult).build());
    }
}
