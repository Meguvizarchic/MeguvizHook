// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api;

/** Immutable install-time declaration of a string-argument conditional constant replacement. */
public final class StringArgumentCondition {
    private final int argumentIndex;
    private final String expected;
    private final Object result;
    private final MatchObserver observer;

    StringArgumentCondition(int argumentIndex, String expected, Object result, MatchObserver observer) {
        if (argumentIndex < 0) throw new IllegalArgumentException("argument index must be non-negative");
        this.argumentIndex = argumentIndex;
        this.expected = expected;
        this.result = result;
        this.observer = observer;
    }

    public int argumentIndex() { return argumentIndex; }
    public String expected() { return expected; }
    public Object result() { return result; }
    public MatchObserver observer() { return observer; }
}
