// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.benchmarkhost;

import java.util.concurrent.atomic.AtomicLong;

/** Dedicated install pilot target; the host does not touch it before the module installs its hook. */
public final class B07Target {
    private static final AtomicLong ORIGINAL_COUNT = new AtomicLong();

    private B07Target() { }

    public static long value() {
        ORIGINAL_COUNT.incrementAndGet();
        return 42L;
    }

    public static long originalCount() {
        return ORIGINAL_COUNT.get();
    }
}
