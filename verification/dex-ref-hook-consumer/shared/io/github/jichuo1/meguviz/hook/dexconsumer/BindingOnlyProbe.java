// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dexconsumer;

import io.github.jichuo1.dexmeguviz.NativeEngine;
import io.github.jichuo1.meguviz.hook.dex.DexRefHookBridge;
import io.github.jichuo1.meguviz.hook.dexconsumer.fixture.FixtureTargets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Small in-process API workflow comparison; no native query, backend operation or main-thread work. */
final class BindingOnlyProbe {
    private BindingOnlyProbe() { }

    static String run(List<NativeEngine.QueryResult> queries, ClassLoader loader) {
        if (queries.size() != 16) throw new AssertionError("sixteen fixed copied query results required");
        long started = System.nanoTime();
        for (int i = 0; i < 4; i++) {
            measure(queries, loader, false);
            measure(queries, loader, true);
        }
        long[] individual = new long[12];
        long[] batch = new long[12];
        long individualCalls = 0;
        long batchCalls = 0;
        for (int pair = 0; pair < 12; pair++) {
            // AB, BA, BA, AB repeated: six pairs start with each arm.
            boolean batchFirst = (pair & 3) == 1 || (pair & 3) == 2;
            Measurement first = measure(queries, loader, batchFirst);
            Measurement second = measure(queries, loader, !batchFirst);
            Measurement a = batchFirst ? second : first;
            Measurement b = batchFirst ? first : second;
            individual[pair] = a.wallNs;
            batch[pair] = b.wallNs;
            individualCalls += a.refCalls;
            batchCalls += b.refCalls;
        }
        if (individualCalls != 192 || batchCalls != 12) throw new AssertionError("actual measured Ref calls");
        return "{\"scope\":\"binding_only_wall_clock_current_process\",\"pairs\":12,\"warmupPairs\":4,"
                + "\"inputRowsPerArm\":16,\"order\":\"AB,BA,BA,AB repeated\",\"individualNs\":" + Arrays.toString(individual)
                + ",\"batchNs\":" + Arrays.toString(batch) + ",\"individualMedianNs\":" + median(individual)
                + ",\"batchMedianNs\":" + median(batch) + ",\"individualTotalNs\":" + sum(individual)
                + ",\"batchTotalNs\":" + sum(batch) + ",\"individualRefCalls\":" + individualCalls
                + ",\"batchRefCalls\":" + batchCalls + ",\"probeTotalNsIncludingWarmup\":" + (System.nanoTime() - started) + "}";
    }

    private static Measurement measure(List<NativeEngine.QueryResult> queries, ClassLoader loader, boolean batched) {
        long started = System.nanoTime();
        int calls = 0;
        int rows = 0;
        if (batched) {
            DexRefHookBridge.Batch result = DexRefHookBridge.bindBatch(queries, loader, 32);
            calls += result.refResolutions();
            rows += consume(result);
        } else {
            for (NativeEngine.QueryResult query : queries) {
                DexRefHookBridge.Batch result = DexRefHookBridge.bindBatch(Collections.singletonList(query), loader, 32);
                calls += result.refResolutions();
                rows += consume(result);
            }
        }
        long elapsed = System.nanoTime() - started;
        if (rows != 16 || calls != (batched ? 1 : 16)) throw new AssertionError("binding workflow did not execute");
        return new Measurement(elapsed, calls);
    }

    private static int consume(DexRefHookBridge.Batch result) {
        if (!Long.valueOf(0).equals(result.refDiagnostics().get("bindings"))) throw new AssertionError("raw binding retention");
        int count = 0;
        for (DexRefHookBridge.QueryBindings query : result.queries()) {
            if (query.query().coverage != 1 || query.query().decision != 1 || query.candidates().size() != 1) {
                throw new AssertionError("fixed input semantics changed");
            }
            DexRefHookBridge.CandidateBinding bound = query.candidates().get(0);
            if (bound.status() != DexRefHookBridge.Status.BOUND
                    || bound.method().getDeclaringClass() != FixtureTargets.class
                    || bound.origin() != DexRefHookBridge.Origin.UNVERIFIED) throw new AssertionError("binding outcome changed");
            count++;
        }
        return count;
    }

    private static final class Measurement {
        final long wallNs;
        final int refCalls;
        Measurement(long wallNs, int refCalls) { this.wallNs = wallNs; this.refCalls = refCalls; }
    }

    private static long sum(long[] samples) {
        long total = 0;
        for (long sample : samples) total += sample;
        return total;
    }

    private static long median(long[] samples) {
        long[] ordered = samples.clone();
        Arrays.sort(ordered);
        return ordered[5] + (ordered[6] - ordered[5]) / 2;
    }
}
