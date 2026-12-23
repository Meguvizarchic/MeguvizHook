// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api;

/**
 * After callback that reads argument slots without a cast. Registering it through
 * {@link HookSpec.Builder#afterArgs} selects {@link ParameterAccess#READ_ARGS_VIEW} unless the
 * builder's access was chosen explicitly, in which case that shape must be readable.
 */
@FunctionalInterface
public interface ArgsAfterCallback {
    void after(ReadArgsInvocation invocation, InvocationResult result) throws Throwable;
}
