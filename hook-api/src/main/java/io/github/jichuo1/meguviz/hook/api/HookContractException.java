// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api;

/**
 * Raised when a consumer violates the invocation contract: duplicate proceed, cross-thread use,
 * access after the callback returned, or an around callback that left the outcome undecided.
 * It is a programming error, not a backend failure, and never triggers a replay of the original.
 */
public class HookContractException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public HookContractException(String message) {
        super(message);
    }
}
