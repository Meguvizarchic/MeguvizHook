// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api;

import java.util.Objects;

/**
 * Adapters behind the typed builder methods. Each adapter is an ordinary callback of the existing
 * type, so the core dispatches it like any other; it only narrows the invocation it receives. Two
 * adapters of the same kind around the identical delegate count as the same callback instance for
 * {@link HookSpec#hasSameSemantics}, so idempotent reinstall keeps working with retained lambdas.
 */
final class TypedCallbacks {
    private TypedCallbacks() {
    }

    static boolean sameDelegate(Object first, Object second) {
        if (first instanceof Adapter && second instanceof Adapter && first.getClass() == second.getClass()) {
            return ((Adapter) first).delegate() == ((Adapter) second).delegate();
        }
        return false;
    }

    // The adapters test the type themselves and name the shape only on failure: ART may resolve a
    // string constant through the runtime on every execution, which cost more than the dispatch.
    private static ReadArgsInvocation readable(HookInvocation invocation) {
        if (invocation instanceof ReadArgsInvocation) return (ReadArgsInvocation) invocation;
        throw mismatch(invocation, "a readable argument shape");
    }

    private static HookContractException mismatch(HookInvocation invocation, String shape) {
        return new HookContractException("typed callback requires " + shape + " but the invocation is "
                + (invocation == null ? "null" : invocation.getClass().getName()));
    }

    private interface Adapter {
        Object delegate();
    }

    static final class ReadBefore implements BeforeCallback, Adapter {
        private final ArgsBeforeCallback delegate;

        ReadBefore(ArgsBeforeCallback delegate) {
            this.delegate = Objects.requireNonNull(delegate, "callback");
        }

        @Override
        public void before(HookInvocation invocation) throws Throwable {
            delegate.before(readable(invocation));
        }

        @Override
        public Object delegate() {
            return delegate;
        }
    }

    static final class MutableBefore implements BeforeCallback, Adapter {
        private final MutableArgsBeforeCallback delegate;

        MutableBefore(MutableArgsBeforeCallback delegate) {
            this.delegate = Objects.requireNonNull(delegate, "callback");
        }

        @Override
        public void before(HookInvocation invocation) throws Throwable {
            if (!(invocation instanceof MutableArgsInvocation)) throw mismatch(invocation, "MUTABLE_ARGS");
            delegate.before((MutableArgsInvocation) invocation);
        }

        @Override
        public Object delegate() {
            return delegate;
        }
    }

    static final class ReadAfter implements AfterCallback, Adapter {
        private final ArgsAfterCallback delegate;

        ReadAfter(ArgsAfterCallback delegate) {
            this.delegate = Objects.requireNonNull(delegate, "callback");
        }

        @Override
        public void after(HookInvocation invocation, InvocationResult result) throws Throwable {
            delegate.after(readable(invocation), result);
        }

        @Override
        public Object delegate() {
            return delegate;
        }
    }
}
