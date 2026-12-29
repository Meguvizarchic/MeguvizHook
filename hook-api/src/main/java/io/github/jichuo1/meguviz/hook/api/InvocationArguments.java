// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api;

/** Utilities for explicitly copying borrowed invocation argument slots. */
public final class InvocationArguments {
    private InvocationArguments() {
    }

    /**
     * Reads the current live argument slots in index order into a new array. This is a shallow
     * copy: referenced objects are shared. It is not an automatic entry snapshot or an atomic
     * observation of all slots. The invocation's usual thread and callback lifetime rules apply.
     *
     * @param invocation a currently readable borrowed invocation
     * @return an independent array containing the references observed during this call
     */
    public static Object[] copyOf(ReadArgsInvocation invocation) {
        // The message loads only on failure: ART may resolve a string constant at run time on every call.
        if (invocation == null) throw new NullPointerException("invocation");
        int count = invocation.argumentCount();
        Object[] copy = new Object[count];
        for (int index = 0; index < count; index++) {
            copy[index] = invocation.getArgument(index);
        }
        return copy;
    }
}
