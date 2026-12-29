// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dexconsumer;

import io.github.jichuo1.dexmeguviz.MethodBatchQuery;
import io.github.jichuo1.dexmeguviz.NativeEngine;
import io.github.jichuo1.meguviz.hook.dex.DexRefHookBridge;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/** Real JNI contracts for the synchronous, borrowed-Snapshot query-and-bind entry. */
final class OneShotContracts {
    private OneShotContracts() { }

    static String run(byte[] dex, byte[] rule, ClassLoader loader) {
        try (NativeEngine.Snapshot snapshot = NativeEngine.openRawDex(dex, "one-shot-contract")) {
            DexRefHookBridge.QueryBatch located = DexRefHookBridge.queryAndBindBatch(snapshot, new byte[][]{rule, rule}, loader, 16);
            check(located.nativeResult().size() == 2 && located.bindings().refResolutions() == 1
                    && located.bindings().reusedDescriptors() == 1, "one-shot ordered batch");
            check(located.nativeResult().get(0) == located.bindings().queries().get(0).query(), "original native result identity");
            check(located.nativeResult().get(0).coverage == 1 && located.nativeResult().get(0).decision == 1
                    && located.bindings().queries().get(0).candidates().get(0).origin() == DexRefHookBridge.Origin.UNVERIFIED,
                    "one-shot preserves incomplete evidence");
            check(snapshot.info().methodDefCount > 0, "borrowed snapshot remains open");
            DexRefHookBridge.QueryBatch uncached = DexRefHookBridge.queryAndBindBatch(snapshot, new byte[][]{rule}, loader, 16, 0, 0);
            check(uncached.bindings().refResolutions() == 1 && uncached.nativeResult().profile.cacheHits == 0, "explicit disabled fact cache");
            AtomicInteger loads = new AtomicInteger();
            ClassLoader observed = new ClassLoader(loader) {
                @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                    loads.incrementAndGet();
                    return super.loadClass(name, resolve);
                }
            };
            try {
                DexRefHookBridge.queryAndBindBatch(snapshot, new byte[][]{rule, "{bad".getBytes(StandardCharsets.UTF_8)}, observed, 16);
                throw new AssertionError("indexed native failure expected");
            } catch (MethodBatchQuery.Failure failure) {
                check(failure.status == 1 && failure.failureIndex == 1 && loads.get() == 0, "indexed failure is not replayed or bound");
            }
            byte[] limited = "{\"schema_version\":1,\"relation\":\"method_defs\",\"max_results\":1}".getBytes(StandardCharsets.UTF_8);
            DexRefHookBridge.QueryBatch partial = DexRefHookBridge.queryAndBindBatch(snapshot, new byte[][]{limited, rule}, observed, 16);
            check(partial.nativeResult().get(0).executionStatus == 4
                    && partial.bindings().queries().get(0).candidates().isEmpty()
                    && partial.nativeResult().get(1).executionStatus == 0
                    && partial.bindings().queries().get(1).candidates().size() == 1,
                    "provisional limited rows are not bound and successful sibling retains position");
            loads.set(0);
            try {
                DexRefHookBridge.queryAndBindBatch(snapshot, new byte[][]{rule, rule}, observed, 1);
                throw new AssertionError("aggregate binding budget expected");
            } catch (IllegalArgumentException expected) {
                check(loads.get() == 0, "aggregate budget checked before runtime binding");
            }
        }
        try (NativeEngine.SourceSetSnapshot sources = NativeEngine.openRawDexSet(new byte[][]{dex, dex}, new String[]{"left", "right"})) {
            DexRefHookBridge.QueryBatch multi = DexRefHookBridge.queryAndBindBatch(sources, new byte[][]{rule}, loader, 16);
            check(multi.bindings().queries().get(0).candidates().size() == 2, "both source occurrences retained");
            DexRefHookBridge.CandidateBinding first = multi.bindings().queries().get(0).candidates().get(0);
            DexRefHookBridge.CandidateBinding second = multi.bindings().queries().get(0).candidates().get(1);
            check(first.candidate().sourceIndex != second.candidate().sourceIndex
                    && !first.candidate().occurrenceId.equals(second.candidate().occurrenceId)
                    && first.method().equals(second.method()) && multi.bindings().refResolutions() == 1,
                    "runtime binding reuse does not merge source identities");
            check(sources.info().sourceCount() == 2, "borrowed multi-source snapshot remains open");
        }
        return "{\"borrowedRawAndSourceSet\":true,\"orderedCopiedResults\":true,\"indexedNativeFailure\":true,"
                + "\"partialRowsRejected\":true,\"bindingBudgetBeforeLoad\":true,\"duplicateOccurrencesRetained\":true}";
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
