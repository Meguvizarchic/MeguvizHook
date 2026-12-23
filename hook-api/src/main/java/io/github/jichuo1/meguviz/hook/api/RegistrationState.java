// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api;

/**
 * Registration lifecycle. {@link #RETIRED_RESIDENT} means new SDK work is rejected while backend
 * or native artifacts may still be resident; it is a budgeted state, not a promise of unloading.
 */
public enum RegistrationState {
    PREPARED,
    INSTALLED,
    RETIRING,
    CLOSED,
    RETIRED_RESIDENT
}
