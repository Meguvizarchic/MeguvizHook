// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core;

import io.github.jichuo1.meguviz.hook.core.spi.ChainAccessor;

/**
 * Optional flyweight transport: the core reads the framework chain through a stateless
 * {@link ChainAccessor} instead of a per-call {@code BackendInvocation}. The core implements it for
 * the channels that also implement {@link DirectAfterDispatchChannel}; backends reach it only through
 * {@link CoreChainBridge}, and every implementation keeps {@link #dispatch} and
 * {@link #dispatchDirect} with identical semantics.
 *
 * <p>{@link #dispatchChain} uses the encoding of {@link #dispatchDirect}: {@link #NOT_ENTERED} where
 * {@code dispatch} returns PASSTHROUGH, otherwise the RETURNED value with one level of
 * {@link DirectAfterDispatchChannel#escape escaping}; it throws the throwable {@code dispatch}
 * reports as THREW, and fatal VM events propagate unchanged.
 */
public interface ChainDispatchChannel extends DirectAfterDispatchChannel {
    <C> Object dispatchChain(ChainAccessor<C> accessor, C chain) throws Throwable;
}
