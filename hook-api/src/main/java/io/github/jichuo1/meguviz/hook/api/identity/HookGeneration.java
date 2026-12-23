// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api.identity;

/**
 * Generation of one hook registration. An in-flight call keeps the immutable plan of the
 * generation it started with; it never reads half of a newer generation.
 */
public final class HookGeneration {
    private final long value;

    public HookGeneration(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("generation must be >= 0");
        }
        this.value = value;
    }

    public long value() {
        return value;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof HookGeneration && value == ((HookGeneration) other).value;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(value);
    }

    @Override
    public String toString() {
        return "HookGeneration[" + value + "]";
    }
}
