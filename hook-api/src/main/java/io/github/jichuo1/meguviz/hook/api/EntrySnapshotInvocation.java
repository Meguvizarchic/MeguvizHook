// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api;

/**
 * Shallow snapshot of the argument slots taken when this registration was entered. Later writes to
 * the live slots do not change the snapshot; the referenced objects themselves are shared, not
 * copied, so their internal mutations remain visible.
 */
public interface EntrySnapshotInvocation extends ReadArgsInvocation {
    Object getEntryArgument(int index);

    /** A new array on each call; slot values are the same references captured at entry. */
    Object[] entrySnapshot();
}
