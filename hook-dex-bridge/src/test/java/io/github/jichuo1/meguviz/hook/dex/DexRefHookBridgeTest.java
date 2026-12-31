// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dex;

import io.github.jichuo1.dexmeguviz.NativeEngine;
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.testing.FakeBackend;
import org.junit.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Synthetic copied SDK records exercise adapter contracts; real JNI is tested by the consumer. */
public class DexRefHookBridgeTest {
    public static final class Target {
        public static int sum(int a, int b) { return a + b; }
        public String arrays(String[][] values, int[] flags) { return values[0][flags[0]]; }
    }

    private static final String OWNER = "L" + Target.class.getName().replace('.', '/') + ";";

    @Test public void partialCoverageIsPreservedAndBoundMethodCanBeSelectedExplicitly() throws Throwable {
        NativeEngine.QueryResult query = query(0, candidate("sum", "(II)I", 8, 0));
        DexRefHookBridge.QueryBindings bindings = DexRefHookBridge.bind(query, Target.class.getClassLoader(), 8);
        assertSame(query, bindings.query());
        assertEquals(1, bindings.query().coverage);
        assertEquals(1, bindings.query().decision);
        DexRefHookBridge.CandidateBinding selected = bindings.candidates().get(0);
        assertEquals(DexRefHookBridge.Status.BOUND, selected.status());
        assertEquals(DexRefHookBridge.Origin.UNVERIFIED, selected.origin());
        assertEquals(Target.class.getMethod("sum", int.class, int.class), selected.method());
        FakeBackend backend = FakeBackend.create();
        HookEnvironment environment = HookEnvironment.create(backend);
        try {
            RegistrationReceipt receipt = environment.install(selected.hook("fixture.sum", "fixture").replaceConstant(42).build());
            assertTrue(receipt.isInstalled());
            assertEquals(42, backend.call(selected.method(), null, 1, 2));
        } finally { environment.close(); }
    }

    @Test public void repeatedDescriptorsReuseRefWorkButRetainEachOccurrence() throws Exception {
        NativeEngine.MethodCandidate first = candidate("sum", "(II)I", 8, 0);
        NativeEngine.MethodCandidate second = candidate("sum", "(II)I", 8, 1);
        DexRefHookBridge.Batch batch = DexRefHookBridge.bindBatch(
                Arrays.asList(query(0, first, second), query(0, first)), Target.class.getClassLoader(), 3);
        assertEquals(1, batch.refResolutions());
        assertEquals(2, batch.reusedDescriptors());
        assertEquals(Long.valueOf(0), batch.refDiagnostics().get("bindings"));
        assertSame(first, batch.queries().get(0).candidates().get(0).candidate());
        assertSame(second, batch.queries().get(0).candidates().get(1).candidate());
        assertFalse(first.occurrenceId.equals(second.occurrenceId));
        assertEquals(1, batch.queries().get(0).candidates().get(1).candidate().sourceIndex);
        assertEquals(batch.queries().get(0).candidates().get(0).method(),
                batch.queries().get(1).candidates().get(0).method());
    }

    @Test public void repeatedTextAcrossQueriesKeepsEveryRowAndChecksItsFlags() throws Exception {
        List<NativeEngine.QueryResult> queries = new ArrayList<>();
        List<NativeEngine.MethodCandidate> rows = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            NativeEngine.MethodCandidate row = candidate(new String("sum"), new String("(II)I"), i % 2 == 0 ? 8 : 0, i);
            rows.add(row);
            queries.add(query(0, row));
        }
        DexRefHookBridge.Batch batch = DexRefHookBridge.bindBatch(queries, Target.class.getClassLoader(), 16);
        assertEquals(1, batch.refResolutions());
        assertEquals(15, batch.reusedDescriptors());
        assertEquals(16, batch.queries().size());
        Method sum = Target.class.getMethod("sum", int.class, int.class);
        for (int i = 0; i < 16; i++) {
            DexRefHookBridge.QueryBindings query = batch.queries().get(i);
            assertSame(queries.get(i), query.query());
            assertEquals(1, query.candidates().size());
            DexRefHookBridge.CandidateBinding binding = query.candidates().get(0);
            assertSame(rows.get(i), binding.candidate());
            assertEquals(i % 2 == 0 ? DexRefHookBridge.Status.BOUND : DexRefHookBridge.Status.INVOCATION_MISMATCH,
                    binding.status());
            assertEquals(i % 2 == 0 ? sum : null, binding.method());
        }
    }

    @Test public void everyDescriptorKeyComponentSeparatesOtherwiseIdenticalRows() throws Exception {
        NativeEngine.MethodCandidate good = candidate("sum", "(II)I", 8, 0);
        NativeEngine.MethodCandidate otherName = candidate("absent", "(II)I", 8, 1);
        NativeEngine.MethodCandidate otherOwner = candidate("Lfixture/AbsentBridgeOwner;", "sum", "(II)I", 8, 2);
        NativeEngine.MethodCandidate otherReturn = candidate("sum", "(II)J", 8, 3);
        NativeEngine.MethodCandidate[] input = {
                good, otherName, otherName, good, otherOwner, otherOwner, good, otherReturn, otherReturn, good
        };
        DexRefHookBridge.Batch batch = DexRefHookBridge.bindBatch(
                Collections.singletonList(query(0, input)), Target.class.getClassLoader(), input.length);
        assertEquals(4, batch.refResolutions());
        assertEquals(6, batch.reusedDescriptors());
        List<DexRefHookBridge.CandidateBinding> rows = batch.queries().get(0).candidates();
        assertEquals(input.length, rows.size());
        Method sum = Target.class.getMethod("sum", int.class, int.class);
        for (int i = 0; i < input.length; i++) {
            DexRefHookBridge.CandidateBinding row = rows.get(i);
            assertSame(input[i], row.candidate());
            assertEquals(DexRefHookBridge.Origin.UNVERIFIED, row.origin());
            assertNotNull(row.refReceipt());
            if (input[i] == good) {
                assertEquals(DexRefHookBridge.Status.BOUND, row.status());
                assertEquals(sum, row.method());
            } else {
                assertEquals(DexRefHookBridge.Status.REF_UNRESOLVED, row.status());
                assertNull(row.method());
            }
        }
    }

    @Test public void invalidAndRejectedRowsDoNotPopulateOrConsumeDescriptorReuse() throws Exception {
        NativeEngine.MethodCandidate good = candidate("sum", "(II)I", 8, 0);
        NativeEngine.MethodCandidate missing = candidate("sum", "(II)J", 8, 1);
        NativeEngine.QueryResult rejected = query(4, good);
        NativeEngine.QueryResult accepted = query(0, good, candidate("sum", "(V)I", 8, 2),
                candidate("sum", null, 8, 3), missing, missing, good);
        List<NativeEngine.QueryResult> input = Arrays.asList(rejected, accepted);
        AtomicInteger loads = new AtomicInteger();
        assertThrows(IllegalArgumentException.class,
                () -> DexRefHookBridge.bindBatch(input, countingLoader(loads), 6));
        assertEquals(0, loads.get());
        DexRefHookBridge.Batch batch = DexRefHookBridge.bindBatch(input, Target.class.getClassLoader(), 7);
        assertEquals(2, batch.refResolutions());
        assertEquals(2, batch.reusedDescriptors());
        assertTrue(batch.queries().get(0).candidates().isEmpty());
        List<DexRefHookBridge.CandidateBinding> rows = batch.queries().get(1).candidates();
        assertEquals(6, rows.size());
        assertEquals(DexRefHookBridge.Status.BOUND, rows.get(0).status());
        assertEquals(DexRefHookBridge.Status.INVALID_DESCRIPTOR, rows.get(1).status());
        assertEquals(DexRefHookBridge.Status.INVALID_DESCRIPTOR, rows.get(2).status());
        assertEquals(DexRefHookBridge.Status.REF_UNRESOLVED, rows.get(3).status());
        assertEquals(DexRefHookBridge.Status.REF_UNRESOLVED, rows.get(4).status());
        assertEquals(DexRefHookBridge.Status.BOUND, rows.get(5).status());
        assertEquals(IllegalArgumentException.class.getName(), rows.get(1).failureType());
        assertEquals(NullPointerException.class.getName(), rows.get(2).failureType());
        for (int i = 1; i <= 4; i++) {
            DexRefHookBridge.CandidateBinding row = rows.get(i);
            assertSame(accepted.candidate(i), row.candidate());
            assertEquals(DexRefHookBridge.Origin.UNVERIFIED, row.origin());
            assertNull(row.method());
            if (i <= 2) assertNull(row.refReceipt());
            else assertNotNull(row.refReceipt());
        }
    }

    @Test public void nativeFailureNeverLoadsOrBindsItsProvisionalRows() throws Exception {
        AtomicInteger loads = new AtomicInteger();
        ClassLoader loader = countingLoader(loads);
        DexRefHookBridge.QueryBindings bindings = DexRefHookBridge.bind(query(4, candidate("sum", "(II)I", 8, 0)), loader, 8);
        assertFalse(bindings.executionAccepted());
        assertEquals(4, bindings.query().executionStatus);
        assertTrue(bindings.candidates().isEmpty());
        assertEquals(0, loads.get());
    }

    @Test public void wholeBatchBudgetIsCheckedBeforeAnyClassLoading() throws Exception {
        AtomicInteger loads = new AtomicInteger();
        NativeEngine.QueryResult one = query(0, candidate("sum", "(II)I", 8, 0));
        try {
            DexRefHookBridge.bindBatch(Arrays.asList(one, one), countingLoader(loads), 1);
            fail("budget must reject");
        } catch (IllegalArgumentException expected) { assertEquals(0, loads.get()); }
    }

    @Test public void staticnessIsCheckedPerOccurrenceEvenWithSharedDescriptor() throws Exception {
        DexRefHookBridge.QueryBindings result = DexRefHookBridge.bind(query(0,
                candidate("sum", "(II)I", 8, 0), candidate("sum", "(II)I", 0, 1)), Target.class.getClassLoader(), 8);
        assertEquals(DexRefHookBridge.Status.BOUND, result.candidates().get(0).status());
        assertEquals(DexRefHookBridge.Status.INVOCATION_MISMATCH, result.candidates().get(1).status());
        assertNull(result.candidates().get(1).method());
        try { result.candidates().get(1).hook("bad", "fixture"); fail("unbound hook"); }
        catch (IllegalStateException expected) { assertTrue(expected.getMessage().contains("not bound")); }
    }

    @Test public void exactReturnTypeAndArrayPrototypeAreNotRelaxed() throws Exception {
        DexRefHookBridge.QueryBindings result = DexRefHookBridge.bind(query(0,
                candidate("sum", "(II)J", 8, 0),
                candidate("arrays", "([[Ljava/lang/String;[I)Ljava/lang/String;", 0, 0)), Target.class.getClassLoader(), 8);
        assertEquals(DexRefHookBridge.Status.REF_UNRESOLVED, result.candidates().get(0).status());
        Method arrays = Target.class.getMethod("arrays", String[][].class, int[].class);
        assertEquals(arrays, result.candidates().get(1).method());
    }

    @Test public void constructorsAndMissingProjectionRemainExplicitFailures() throws Exception {
        DexRefHookBridge.QueryBindings result = DexRefHookBridge.bind(query(0,
                candidate("<init>", "()V", 0, 0), candidate("sum", null, 8, 0)), Target.class.getClassLoader(), 8);
        assertEquals(DexRefHookBridge.Status.UNSUPPORTED_MEMBER, result.candidates().get(0).status());
        assertEquals(DexRefHookBridge.Status.INVALID_DESCRIPTOR, result.candidates().get(1).status());
        assertNull(result.candidates().get(0).method());
        assertNull(result.candidates().get(1).method());
    }

    @Test public void emptyCopiedResultsAreAcceptedWithoutInventingUniqueness() throws Exception {
        NativeEngine.QueryResult empty = query(0);
        DexRefHookBridge.Batch batch = DexRefHookBridge.bindBatch(Collections.singletonList(empty), Target.class.getClassLoader(), 1);
        assertSame(empty, batch.queries().get(0).query());
        assertTrue(batch.queries().get(0).candidates().isEmpty());
        assertThrows(UnsupportedOperationException.class, batch.queries().get(0).candidates()::clear);
        assertEquals(0, batch.refResolutions());
        assertEquals(1, empty.coverage);

        DexRefHookBridge.Batch noQueries = DexRefHookBridge.bindBatch(
                Collections.emptyList(), Target.class.getClassLoader(), 1);
        assertTrue(noQueries.queries().isEmpty());
        assertThrows(UnsupportedOperationException.class, noQueries.queries()::clear);
    }

    @Test public void mixedBatchKeepsFailedQueryPositionAndBindsSuccessfulSibling() throws Exception {
        NativeEngine.QueryResult failed = query(4, candidate("sum", "(II)I", 8, 0));
        NativeEngine.QueryResult successful = query(0, candidate("arrays", "([[Ljava/lang/String;[I)Ljava/lang/String;", 0, 0));
        DexRefHookBridge.Batch batch = DexRefHookBridge.bindBatch(Arrays.asList(failed, successful), Target.class.getClassLoader(), 8);
        assertEquals(2, batch.queries().size());
        assertSame(failed, batch.queries().get(0).query());
        assertTrue(batch.queries().get(0).candidates().isEmpty());
        assertSame(successful, batch.queries().get(1).query());
        assertEquals(DexRefHookBridge.Status.BOUND, batch.queries().get(1).candidates().get(0).status());
        assertEquals(1, batch.refResolutions());
    }

    @Test public void publicBatchSnapshotsInputBeforeReentrantClassLoading() throws Exception {
        NativeEngine.QueryResult first = query(0, candidate("sum", "(II)I", 8, 0));
        NativeEngine.QueryResult second = query(0, candidate("arrays", "([[Ljava/lang/String;[I)Ljava/lang/String;", 0, 1));
        List<NativeEngine.QueryResult> caller = new ArrayList<>(Arrays.asList(first, second));
        ClassLoader loader = new ClassLoader(Target.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.equals(Target.class.getName())) caller.clear();
                return super.loadClass(name, resolve);
            }
        };

        DexRefHookBridge.Batch batch = DexRefHookBridge.bindBatch(caller, loader, 2);

        assertTrue(caller.isEmpty());
        assertEquals(2, batch.queries().size());
        assertEquals(2, batch.refResolutions());
        assertSame(first, batch.queries().get(0).query());
        assertSame(second, batch.queries().get(1).query());
    }

    private static ClassLoader countingLoader(AtomicInteger loads) {
        return new ClassLoader(Target.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.equals(Target.class.getName())) loads.incrementAndGet();
                return super.loadClass(name, resolve);
            }
        };
    }

    private static NativeEngine.MethodCandidate candidate(String name, String prototype, long flags, int source) throws Exception {
        return candidate(OWNER, name, prototype, flags, source);
    }

    private static NativeEngine.MethodCandidate candidate(String owner, String name, String prototype, long flags, int source)
            throws Exception {
        Constructor<NativeEngine.MethodCandidate> constructor = NativeEngine.MethodCandidate.class.getDeclaredConstructor(
                long.class, long.class, long.class, long.class, String.class, String.class, String.class,
                int.class, int.class, String.class, String.class);
        constructor.setAccessible(true);
        return constructor.newInstance(1L, flags, 0L, 0L, owner, name, prototype, source, source,
                "slot-" + source, "occurrence-" + source);
    }

    private static NativeEngine.QueryResult query(int execution, NativeEngine.MethodCandidate... candidates) throws Exception {
        Constructor<NativeEngine.QueryResult> constructor = NativeEngine.QueryResult.class.getDeclaredConstructor(
                int.class, int.class, int.class, int.class, int.class, int.class, int.class, long.class,
                String.class, String.class, NativeEngine.MethodCandidate[].class);
        constructor.setAccessible(true);
        return constructor.newInstance(execution, 1, 1, 5, 1, 1, 127, 0L,
                "synthetic-query", "synthetic-snapshot", candidates);
    }
}
