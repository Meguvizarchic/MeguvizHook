// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api;

/**
 * Before callback that may rewrite argument slots without a cast. Registering it through
 * {@link HookSpec.Builder#beforeMutableArgs} selects {@link ParameterAccess#MUTABLE_ARGS} unless
 * the builder's access was chosen explicitly, in which case it must be MUTABLE_ARGS.
 */
@FunctionalInterface
public interface MutableArgsBeforeCallback {
    void before(MutableArgsInvocation invocation) throws Throwable;
}
