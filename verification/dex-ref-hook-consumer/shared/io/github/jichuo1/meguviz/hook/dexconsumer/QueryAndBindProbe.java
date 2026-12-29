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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Same fixed rules: scalar workflow, existing manual batch, and the new composition helper. */
final class QueryAndBindProbe {
    private QueryAndBindProbe() { }
    static String run(byte[] dex, byte[] rule, ClassLoader loader) {
        byte[][] rules = new byte[16][];
        Arrays.fill(rules, rule);
        long[][] samples = new long[3][6];
        int[][] orders = {{0,1,2},{0,2,1},{1,0,2},{1,2,0},{2,0,1},{2,1,0}};
        int[] queryEntries = new int[3];
        int[] refCalls = new int[3];
        long[] cacheHits = new long[3];
        long started = System.nanoTime();
        try (NativeEngine.Snapshot snapshot = NativeEngine.openRawDex(dex, "query-bind-comparison")) {
            String snapshotId = snapshot.info().snapshotId;
            for (int warmup = 0; warmup < 2; warmup++) for (int mode = 0; mode < 3; mode++) measure(snapshot, rules, loader, snapshotId, mode);
            for (int round = 0; round < orders.length; round++) {
                for (int mode : orders[round]) {
                    Measurement value = measure(snapshot, rules, loader, snapshotId, mode);
                    samples[mode][round] = value.wallNs;
                    queryEntries[mode] += value.queryEntries;
                    refCalls[mode] += value.refCalls;
                    cacheHits[mode] += value.cacheHits;
                }
            }
        }
        if (queryEntries[0] != 96 || queryEntries[1] != 6 || queryEntries[2] != 6
                || refCalls[0] != 96 || refCalls[1] != 6 || refCalls[2] != 6 || cacheHits[1] != cacheHits[2]) {
            throw new AssertionError("manual/helper batch work must agree; scalar invokes separate queries");
        }
        return "{\"scope\":\"whole_fixed_query_bind_workflow_wall_clock\",\"balancedTriplets\":6,\"warmupTriplets\":2,"
                + "\"scalarNs\":" + Arrays.toString(samples[0]) + ",\"manualBatchNs\":" + Arrays.toString(samples[1])
                + ",\"helperNs\":" + Arrays.toString(samples[2]) + ",\"mediansNs\":[" + median(samples[0]) + "," + median(samples[1]) + "," + median(samples[2])
                + "],\"dexQueryEntryInvocations\":" + Arrays.toString(queryEntries) + ",\"refCalls\":" + Arrays.toString(refCalls)
                + ",\"manualHelperCacheHits\":[" + cacheHits[1] + "," + cacheHits[2] + "],\"probeTotalNs\":" + (System.nanoTime() - started) + "}";
    }

    private static Measurement measure(NativeEngine.Snapshot snapshot, byte[][] rules, ClassLoader loader,
                                        String snapshotId, int mode) {
        long started = System.nanoTime();
        int calls = 0;
        int rows = 0;
        long hits = 0;
        if (mode == 0) {
            for (byte[] rule : rules) {
                NativeEngine.QueryResult query = snapshot.queryMethods(rule);
                DexRefHookBridge.Batch bound = DexRefHookBridge.bindBatch(Collections.singletonList(query), loader, 32);
                rows += consume(bound, snapshotId);
                calls += bound.refResolutions();
            }
        } else {
            final MethodBatchQuery.Result nativeResult;
            final DexRefHookBridge.Batch bound;
            if (mode == 1) {
                nativeResult = MethodBatchQuery.execute(snapshot, rules, 1 << 20, 1000000);
                List<NativeEngine.QueryResult> queries = new ArrayList<>(nativeResult.size());
                for (int i = 0; i < nativeResult.size(); i++) queries.add(nativeResult.get(i));
                bound = DexRefHookBridge.bindBatch(queries, loader, 32);
            } else {
                DexRefHookBridge.QueryBatch composed = DexRefHookBridge.queryAndBindBatch(snapshot, rules, loader, 32);
                nativeResult = composed.nativeResult();
                bound = composed.bindings();
            }
            rows = consume(bound, snapshotId);
            calls = bound.refResolutions();
            hits = nativeResult.profile.cacheHits;
        }
        long elapsed = System.nanoTime() - started;
        if (rows != 16 || calls != (mode == 0 ? 16 : 1)) throw new AssertionError("equivalent workflow outcomes required");
        return new Measurement(elapsed, mode == 0 ? 16 : 1, calls, hits);
    }

    private static int consume(DexRefHookBridge.Batch batch, String snapshotId) {
        int rows = 0;
        for (DexRefHookBridge.QueryBindings query : batch.queries()) {
            NativeEngine.QueryResult raw = query.query();
            if (raw.executionStatus != 0 || raw.coverage != 1 || raw.decision != 1
                    || !raw.snapshotId.equals(snapshotId) || query.candidates().size() != 1
                    || query.candidates().get(0).status() != DexRefHookBridge.Status.BOUND
                    || query.candidates().get(0).origin() != DexRefHookBridge.Origin.UNVERIFIED) throw new AssertionError("query evidence/outcome changed");
            rows++;
        }
        return rows;
    }
    private static long median(long[] values) {
        long[] copy = values.clone();
        Arrays.sort(copy);
        return copy[2] + (copy[3] - copy[2]) / 2;
    }
    private static final class Measurement {
        final long wallNs;
        final int queryEntries, refCalls;
        final long cacheHits;
        Measurement(long wallNs, int queryEntries, int refCalls, long cacheHits) {
            this.wallNs = wallNs; this.queryEntries = queryEntries; this.refCalls = refCalls; this.cacheHits = cacheHits;
        }
    }
}
