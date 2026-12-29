// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dexconsumer.fixture;

/** Authored for this probe; D8 output and runtime class use this exact source. */
public final class FixtureTargets {
    static { InitializationTracker.count++; }
    private FixtureTargets() { }
    public static String greet(String input) {
        return "meguviz-bridge-fixture-120".concat(input);
    }
    public static int other(int value) { return value + 1; }
}
