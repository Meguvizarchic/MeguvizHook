// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core;

import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;

/** An unsatisfied receipt returned by {@link HookEnvironment#installRequired}. */
public final class HookInstallException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    // The receipt is not Serializable; keep serializing the exception itself possible.
    private final transient RegistrationReceipt receipt;

    HookInstallException(RegistrationReceipt receipt) {
        super("Required hook " + receipt.id() + " returned " + receipt.status());
        this.receipt = receipt;
    }

    /**
     * The original receipt, including any partial registration and per-target outcomes, or null
     * after this exception has been deserialized.
     */
    public RegistrationReceipt receipt() {
        return receipt;
    }
}
