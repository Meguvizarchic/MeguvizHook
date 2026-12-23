// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package consumer.backend101;

import io.github.jichuo1.meguviz.hook.backend.libxposed101.LibXposed101Backend;
import io.github.jichuo1.meguviz.hook.core.spi.BackendContext;
import io.github.jichuo1.meguviz.hook.core.spi.HookBackend;
import io.github.libxposed.api.XposedInterface;

/** Compile-time consumer only; never launched on a device. */
public final class Consumer {
    public static HookBackend create(XposedInterface framework, BackendContext context) {
        return new LibXposed101Backend(framework, context);
    }
}
