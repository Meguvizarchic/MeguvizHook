// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core;

import io.github.jichuo1.meguviz.hook.core.spi.BackendInvocation;

/** Hot-path entry from a backend into the core. Bound to one registration and one generation. */
public interface DispatchChannel {
    /**
     * Whether this channel needs a backend invocation to dispatch. When false, a backend may pass
     * null to dispatch and must still run the original chain once if the result is PASSTHROUGH.
     * This answer must remain constant for the lifetime of this channel; adapters may cache it at
     * binding. The default preserves the contract for existing third-party channels.
     */
    default boolean requiresInvocation() {
        return true;
    }

    DispatchResult dispatch(BackendInvocation invocation);
}
