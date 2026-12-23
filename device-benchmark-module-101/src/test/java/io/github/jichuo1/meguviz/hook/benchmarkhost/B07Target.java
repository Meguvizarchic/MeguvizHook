// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.benchmarkhost;
/** Test-only descriptor fixture, not the Android host implementation. */
public final class B07Target {
    private B07Target() { }
    public static long value() { return 42L; }
    public static long originalCount() { return 0L; }
    public static final Error FATAL = new OutOfMemoryError("fixture fatal");
    public static long failsFatal() { throw FATAL; }
}
