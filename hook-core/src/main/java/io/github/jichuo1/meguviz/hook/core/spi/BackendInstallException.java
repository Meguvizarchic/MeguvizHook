// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core.spi;

/** Installation or resolution failure. From {@link HookBackend#install}, no entry was installed. */
public class BackendInstallException extends Exception {
    private static final long serialVersionUID = 1L;

    public BackendInstallException(String message) {
        super(message);
    }

    public BackendInstallException(String message, Throwable cause) {
        super(message, cause);
    }
}
