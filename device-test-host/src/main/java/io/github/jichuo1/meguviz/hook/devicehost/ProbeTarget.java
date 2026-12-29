// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.devicehost;

import java.util.concurrent.atomic.AtomicInteger;

/** Stable target and observable original-call counter for device integration tests. */
public final class ProbeTarget {
    private static final AtomicInteger CALLS = new AtomicInteger();

    private ProbeTarget() {
    }

    public static int add(int left, int right) {
        CALLS.incrementAndGet();
        return left + right;
    }

    public static int callAdd() {
        return add(2, 3);
    }

    public static int fail(int value) {
        CALLS.incrementAndGet();
        throw new IllegalStateException("probe " + value);
    }

    public static int callFail() {
        return fail(1);
    }

    public static int calls() {
        return CALLS.get();
    }

    public static void reset() {
        CALLS.set(0);
    }
}
