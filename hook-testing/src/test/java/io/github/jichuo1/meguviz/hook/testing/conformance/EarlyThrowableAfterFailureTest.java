// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.testing.conformance;

import io.github.jichuo1.meguviz.hook.core.DiagnosticsSink;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.core.ReflectiveMemberResolver;
import io.github.jichuo1.meguviz.hook.testing.FakeBackend;
import java.lang.reflect.Executable;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** An early throwable is a callback outcome, not a failure of the original method. */
public final class EarlyThrowableAfterFailureTest {
    private static final Executable ADD = TestSupport.method("add", int.class, int.class);

    @Test public void theFirstAfterFailureReplacesAnEarlyThrowable() {
        FakeBackend backend = FakeBackend.create();
        List<DiagnosticsSink.Event> events = new ArrayList<DiagnosticsSink.Event>();
        List<Throwable> observed = new ArrayList<Throwable>();
        RuntimeException early = new IllegalStateException("early");
        RuntimeException failure = new IllegalArgumentException("after");
        HookEnvironment environment = HookEnvironment.create(backend, new ReflectiveMemberResolver(), events::add);
        try {
            TestSupport.installOrFail(environment, TestSupport.spec("early.after.failure", ADD)
                    .before(invocation -> invocation.setEarlyThrowable(early))
                    .after((invocation, result) -> observed.add(result.getThrowable()))
                    .after((invocation, result) -> {
                        observed.add(result.getThrowable());
                        throw failure;
                    }).build());
            assertSame(failure, TestSupport.capture(() -> backend.call(ADD, null, 1, 2)));
            assertEquals(0, backend.originalCallCount(ADD));
            assertEquals(2, observed.size());
            assertSame(early, observed.get(0));
            assertSame(failure, observed.get(1));
            assertTrue("nothing is lost to diagnostics", events.isEmpty());
        } finally { environment.close(); }
    }
}
