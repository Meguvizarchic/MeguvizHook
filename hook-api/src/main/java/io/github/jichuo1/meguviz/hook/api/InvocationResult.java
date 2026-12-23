// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api;

/**
 * Result slot visible to after callbacks. Exactly one of returned/thrown holds at a time; setting
 * one replaces the other. Replacing a throwable is explicit, never an automatic "recovery" that
 * would re-run the original method.
 */
public interface InvocationResult {
    boolean hasReturned();

    boolean hasThrown();

    Object getResult();

    Throwable getThrowable();

    void setResult(Object value);

    void setThrowable(Throwable throwable);
}
