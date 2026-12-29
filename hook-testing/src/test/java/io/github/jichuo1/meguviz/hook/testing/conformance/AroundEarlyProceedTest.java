// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.testing.conformance;

import io.github.jichuo1.meguviz.hook.api.AroundInvocation;
import io.github.jichuo1.meguviz.hook.api.CallOutcome;
import io.github.jichuo1.meguviz.hook.api.HookContractException;
import io.github.jichuo1.meguviz.hook.api.HookSpec;
import io.github.jichuo1.meguviz.hook.api.MutableArgsInvocation;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.testing.FakeBackend;

import org.junit.Test;

import java.lang.reflect.Executable;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** An explicit early outcome must prevent a later continuation from running. */
public class AroundEarlyProceedTest {
    private static final Executable ADD = TestSupport.method("add", int.class, int.class);

    @Test
    public void earlyResultThenUncaughtProceedFailsWithoutRunningOriginal() {
        FakeBackend backend = backend();
        HookEnvironment environment = HookEnvironment.create(backend);
        try {
            TestSupport.installOrFail(environment, TestSupport.spec("around.early.result.uncaught", ADD)
                    .around(invocation -> {
                        invocation.setEarlyResult(5);
                        invocation.proceed();
                    }).build());
            Throwable failure = TestSupport.capture(() -> backend.call(ADD, null, 1, 2));
            assertTrue("expected contract failure, got " + failure, failure instanceof HookContractException);
            assertEquals(0, backend.originalCallCount(ADD));
        } finally {
            environment.close();
        }
    }

    @Test
    public void earlyThrowableThenUncaughtProceedFailsWithoutRunningOriginal() {
        FakeBackend backend = backend();
        HookEnvironment environment = HookEnvironment.create(backend);
        RuntimeException early = new RuntimeException("early");
        try {
            TestSupport.installOrFail(environment, TestSupport.spec("around.early.throw.uncaught", ADD)
                    .around(invocation -> {
                        invocation.setEarlyThrowable(early);
                        invocation.proceed();
                    }).build());
            Throwable failure = TestSupport.capture(() -> backend.call(ADD, null, 1, 2));
            assertTrue("expected contract failure, got " + failure, failure instanceof HookContractException);
            assertEquals(0, backend.originalCallCount(ADD));
        } finally {
            environment.close();
        }
    }

    @Test
    public void caughtProceedFailurePreservesEarlyResult() throws Throwable {
        FakeBackend backend = backend();
        HookEnvironment environment = HookEnvironment.create(backend);
        AtomicReference<Throwable> rejected = new AtomicReference<Throwable>();
        try {
            TestSupport.installOrFail(environment, TestSupport.spec("around.early.result.caught", ADD)
                    .around(invocation -> {
                        invocation.setEarlyResult(5);
                        rejected.set(TestSupport.capture(invocation::proceed));
                    }).build());
            assertEquals(5, backend.call(ADD, null, 1, 2));
            assertTrue(rejected.get() instanceof HookContractException);
            assertEquals(0, backend.originalCallCount(ADD));
        } finally {
            environment.close();
        }
    }

    @Test
    public void caughtProceedFailurePreservesEarlyThrowableIdentity() {
        FakeBackend backend = backend();
        HookEnvironment environment = HookEnvironment.create(backend);
        RuntimeException early = new RuntimeException("early");
        AtomicReference<Throwable> rejected = new AtomicReference<Throwable>();
        try {
            TestSupport.installOrFail(environment, TestSupport.spec("around.early.throw.caught", ADD)
                    .around(invocation -> {
                        invocation.setEarlyThrowable(early);
                        rejected.set(TestSupport.capture(invocation::proceed));
                    }).build());
            assertSame(early, TestSupport.capture(() -> backend.call(ADD, null, 1, 2)));
            assertTrue(rejected.get() instanceof HookContractException);
            assertEquals(0, backend.originalCallCount(ADD));
        } finally {
            environment.close();
        }
    }

    @Test
    public void resultMayStillBeOverriddenAfterProceed() throws Throwable {
        FakeBackend backend = backend();
        HookEnvironment environment = HookEnvironment.create(backend);
        try {
            TestSupport.installOrFail(environment, TestSupport.spec("around.after.proceed", ADD)
                    .around(invocation -> {
                        CallOutcome outcome = invocation.proceed();
                        assertEquals(3, outcome.value());
                        invocation.setEarlyResult(9);
                    }).build());
            assertEquals(9, backend.call(ADD, null, 1, 2));
            assertEquals(1, backend.originalCallCount(ADD));
        } finally {
            environment.close();
        }
    }

    @Test
    public void downstreamFailureCanBePreservedOrExplicitlyReplacedWithoutReplay() throws Throwable {
        RuntimeException originalFailure = new RuntimeException("original");
        for (boolean replace : new boolean[]{false, true}) {
            FakeBackend backend = backend();
            backend.onTarget(ADD, (receiver, args) -> { throw originalFailure; });
            HookEnvironment environment = HookEnvironment.create(backend);
            try {
                TestSupport.installOrFail(environment, TestSupport.spec("around.after.throw", ADD)
                        .around(invocation -> {
                            CallOutcome outcome = invocation.proceed();
                            assertEquals(CallOutcome.State.THREW, outcome.state());
                            assertSame(originalFailure, outcome.throwable());
                            if (replace) invocation.setEarlyResult(9);
                        }).build());
                if (replace) {
                    assertEquals(9, backend.call(ADD, null, 1, 2));
                } else {
                    assertSame(originalFailure, TestSupport.capture(() -> backend.call(ADD, null, 1, 2)));
                }
                assertEquals("downstream must not be replayed", 1, backend.originalCallCount(ADD));
            } finally {
                environment.close();
            }
        }
    }

    @Test
    public void earlyOutcomeSetWhileDownstreamRunsWinsOverTheDownstreamOutcome() throws Throwable {
        Executable echo = AroundEarlyProceedTest.class.getDeclaredMethod("echo", Object.class);
        RuntimeException early = new RuntimeException("early");
        RuntimeException originalFailure = new RuntimeException("original");
        for (Object explicit : new Object[]{"early", null, early}) {
            for (boolean downstreamThrows : new boolean[]{false, true}) {
                String label = "explicit=" + explicit + " downstreamThrows=" + downstreamThrows;
                AtomicReference<AroundInvocation> borrowed = new AtomicReference<AroundInvocation>();
                AtomicReference<CallOutcome.State> during = new AtomicReference<CallOutcome.State>();
                AtomicReference<CallOutcome.State> after = new AtomicReference<CallOutcome.State>();
                AtomicReference<CallOutcome> proceeded = new AtomicReference<CallOutcome>();
                FakeBackend backend = FakeBackend.create();
                backend.onTarget(echo, (receiver, args) -> {
                    AroundInvocation active = borrowed.get();
                    during.set(active.proceedState());
                    if (explicit == early) active.setEarlyThrowable(early);
                    else active.setEarlyResult(explicit);
                    if (downstreamThrows) throw originalFailure;
                    return args[0];
                });
                HookEnvironment environment = HookEnvironment.create(backend);
                try {
                    TestSupport.installOrFail(environment, TestSupport.spec("around.early.during.proceed", echo)
                            .around(invocation -> {
                                borrowed.set(invocation);
                                proceeded.set(invocation.proceed());
                                after.set(invocation.proceedState());
                            }).build());
                    if (explicit == early) {
                        assertSame(label, early, TestSupport.capture(() -> backend.call(echo, null, "original")));
                    } else {
                        assertSame(label, explicit, backend.call(echo, null, "original"));
                    }
                    CallOutcome.State expected = downstreamThrows ? CallOutcome.State.THREW : CallOutcome.State.RETURNED;
                    assertEquals(label, CallOutcome.State.RUNNING, during.get());
                    assertEquals(label, expected, after.get());
                    assertEquals(label, expected, proceeded.get().state());
                    if (downstreamThrows) assertSame(label, originalFailure, proceeded.get().throwable());
                    else assertEquals(label, "original", proceeded.get().value());
                    assertEquals(label, 1, backend.originalCallCount(echo));
                } finally {
                    environment.close();
                }
            }
        }
    }

    @Test
    public void earlyOutcomeSetByCastingInAnAfterCallbackDoesNotChangeTheResult() throws Throwable {
        for (boolean withBefore : new boolean[]{false, true}) {
            for (boolean throwable : new boolean[]{false, true}) {
                String label = "withBefore=" + withBefore + " throwable=" + throwable;
                AtomicReference<Object> observed = new AtomicReference<Object>();
                FakeBackend backend = backend();
                HookEnvironment environment = HookEnvironment.create(backend);
                try {
                    HookSpec.Builder builder = TestSupport.spec("after.early.cast", ADD);
                    if (withBefore) builder.before(invocation -> { });
                    TestSupport.installOrFail(environment, builder.after((invocation, result) -> {
                        MutableArgsInvocation widened = (MutableArgsInvocation) invocation;
                        if (throwable) widened.setEarlyThrowable(new RuntimeException("late"));
                        else widened.setEarlyResult(9);
                        observed.set(result.getResult());
                    }).build());
                    assertEquals(label, 3, backend.call(ADD, null, 1, 2));
                    assertEquals(label, 3, observed.get());
                    assertEquals(label, 1, backend.originalCallCount(ADD));
                } finally {
                    environment.close();
                }
            }
        }
    }

    static Object echo(Object value) {
        return value;
    }

    private static FakeBackend backend() {
        FakeBackend backend = FakeBackend.create();
        backend.onTarget(ADD, (receiver, args) -> (Integer) args[0] + (Integer) args[1]);
        return backend;
    }
}
