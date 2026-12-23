// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api;

/** Target selection policy applied at install time, including its ambiguity behaviour. */
public enum MatchPolicy {
    /** Stable traversal order, first match wins. Only for explicitly requested compatibility behaviour. */
    FIRST,
    /** Default for the new API: exactly one match, otherwise an ambiguity/missing receipt. */
    UNIQUE,
    /** Resolve every match; each target gets its own receipt item. No cross-target atomicity is claimed. */
    ALL
}
