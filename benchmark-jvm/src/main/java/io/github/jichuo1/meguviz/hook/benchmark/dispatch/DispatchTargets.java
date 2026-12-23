// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.benchmark.dispatch;

/** Benchmark target and its modelled original-method terminal. */
public final class DispatchTargets {
    private DispatchTargets() {
    }

    public static int add(int left, int right) {
        return left + right;
    }

    /** Calls through the slots the chain passes downstream; small results stay in the Integer cache. */
    static final VectorLikeChain.Terminal ADD = (thisObject, args) -> (Integer) args[0] + (Integer) args[1];

    static Object[] arguments() {
        return new Object[]{3, 4};
    }
}
