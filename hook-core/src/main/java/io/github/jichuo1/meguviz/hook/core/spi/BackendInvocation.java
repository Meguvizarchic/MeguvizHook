// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core.spi;

import java.lang.reflect.Executable;
import java.util.Arrays;
import java.util.List;

/**
 * One live invocation as seen by a backend. Argument materialization may be expensive, so the core
 * only calls {@link #arguments()} for shapes that actually need it, at most once per invocation:
 * at entry for {@code READ_ARGS} and {@code ENTRY_SNAPSHOT}; for {@code MUTABLE_ARGS} and
 * {@code AROUND} only when a callback first reads or writes a slot. The
 * call may therefore happen inside a callback or after downstream returned, and must reflect the
 * incoming slots at that time.
 *
 * <p>{@link #proceed(Object[])} runs the downstream continuation with the supplied arguments and
 * propagates its throwable. A {@code null} argument array means "keep the incoming arguments", so a
 * registration whose callbacks did not touch the slots before downstream never forces argument
 * materialization. Null can also follow a call to {@link #arguments()}: when no callback wrote a
 * slot and none can read one after downstream, the incoming arguments are kept. Fatal VM errors
 * thrown by the downstream are never converted into an ordinary outcome by the core.
 *
 * <p>A backend may instead bind a stateless {@link ChainAccessor} once per hooker (through
 * {@code CoreChainBridge}), which gives the core the same operations over the framework's own chain
 * object without a per-call adapter.
 */
public interface BackendInvocation {
    Executable target();

    Object thisObject();

    Object[] arguments();

    /**
     * A read-only view of incoming argument slots for the lifetime of this invocation. The core
     * retains the returned list until dispatch ends but never exposes it to callbacks or modifies it.
     * The adapter must not change its slots during the invocation; argument objects themselves may
     * be mutable. Existing adapters fall back to a defensive copy of their ordinary argument array,
     * because the older arguments() contract does not promise exclusive ownership. An override may
     * avoid that copy, but neither this contract nor the fallback promises zero allocations.
     */
    default List<?> readOnlyArguments() {
        return Arrays.asList(arguments().clone());
    }

    Object proceed(Object[] arguments) throws Throwable;
}
