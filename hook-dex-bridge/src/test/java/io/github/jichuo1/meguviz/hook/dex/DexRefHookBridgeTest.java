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
        Constructor<NativeEngine.MethodCandidate> constructor = NativeEngine.MethodCandidate.class.getDeclaredConstructor(
                long.class, long.class, long.class, long.class, String.class, String.class, String.class,
                int.class, int.class, String.class, String.class);
        constructor.setAccessible(true);
        return constructor.newInstance(1L, flags, 0L, 0L, OWNER, name, prototype, source, source,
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
