// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.ref;

import io.github.jichuo1.meguviz.hook.api.HookSpec;
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;
import io.github.jichuo1.meguviz.hook.api.TargetKind;
import io.github.jichuo1.meguviz.hook.api.TargetSpec;
import io.github.jichuo1.meguviz.hook.core.DiagnosticsSink;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.core.spi.BackendContext;
import io.github.jichuo1.meguviz.hook.core.spi.BackendInstallException;
import io.github.jichuo1.meguviz.hook.core.spi.BatchMemberResolver;
import io.github.jichuo1.meguviz.hook.testing.FakeBackend;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import io.github.jichuo1.meguviz.ref.api.query.AccessPolicy;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.api.query.Hierarchy;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.*;

/** Ref 1.2 host contracts; the Ref 1.0 artifact is qualified separately by legacyRefTest. */
public final class RefModernBatchContractTest {
    public static final class Host {
        public int one() { return 1; }
        public int two() { return 2; }
        public int three() { return 3; }
    }
    private static final ClassLoader LOADER = Host.class.getClassLoader();
    private static TargetSpec.DescriptorTarget target(String name) {
        return TargetSpec.descriptor(TargetKind.METHOD, Host.class.getName(), name)
                .parameters().returning("int").build();
    }
    private static final class Context implements BackendContext {
        @Override public String processName() { return "ref.modern.batch"; }
        @Override public ClassLoader classLoader() { return LOADER; }
        @Override public long codeEpoch() { return 1; }
    }

    @Test public void oneBatchReusesMemberMetadataAndRawMembersSurviveClose() throws Exception {
        assertTrue("fixture must use the current Ref candidate", RefRuntimeAccess.rawAvailable());
        MeguvizRefMemberResolver resolver = new MeguvizRefMemberResolver();
        BatchMemberResolver.Batch batch = resolver.openBatch(LOADER);
        assertNotNull(batch);
        List<Executable> first;
        try {
            first = batch.resolve(target("one"));
            List<Executable> second = batch.resolve(target("one"));
            assertEquals(resolver.resolve(target("one"), LOADER), first);
            assertSame("one retained member table serves the batch", first.get(0), second.get(0));
            try (BatchMemberResolver.Batch nested = resolver.openBatch(LOADER)) {
                assertEquals(first, nested.resolve(target("one")));
                assertNotSame("nested batches own independent tables", first.get(0), nested.resolve(target("one")).get(0));
            }
            assertEquals(1, batch.resolve(target("two")).size());
        } finally { batch.close(); }
        batch.close();
        assertThrows(BackendInstallException.class, () -> batch.resolve(target("one")));
        assertEquals(1, ((Method) first.get(0)).invoke(new Host()));
    }

    @Test public void modernSessionResolvesBeyondLiveBindingCapacity() throws Exception {
        AtomicReference<CodeScope> scope = new AtomicReference<CodeScope>();
        try (MeguvizRefResolverSession session = MeguvizRefResolverSession.withQueries(new Context(), loader -> {
            CodeScope opened = CodeScope.open(loader, AccessPolicy.PRESERVE_JAVA_ACCESS, 1);
            scope.set(opened); return opened;
        }, (target, owner) -> QuerySpec.builder(owner, MemberKind.METHOD).name(target.memberName())
                .parameters().selection(Selection.ALL).resultLimit(16).build(),
                MeguvizRefResolverSession.WaiterInterruptionPolicy.RETIRE_SESSION,
                MeguvizRefResolverSession.ResolutionMode.RAW_IF_AVAILABLE)) {
            for (int repeat = 0; repeat < 3; repeat++) {
                for (String name : new String[]{"one", "two", "three"}) {
                    assertEquals(1, session.resolve(target(name), LOADER).size());
                }
            }
            assertEquals(Long.valueOf(0L), scope.get().diagnostics().get("bindings"));
            assertEquals(Long.valueOf(0L), scope.get().diagnostics().get("cachedQueries"));
            assertEquals(MeguvizRefResolverSession.State.OPEN, session.report().state());
        }
        assertEquals(CodeScope.State.CLOSED, scope.get().state());
    }

    @Test public void batchOpenFailureIsReportedAndEachTargetResolvesSeparately() throws Exception {
        IllegalStateException broken = new IllegalStateException("scope open failed");
        AtomicInteger opens = new AtomicInteger();
        MeguvizRefMemberResolver.ScopeFactory failsOnce = loader -> {
            if (opens.getAndIncrement() == 0) throw broken;
            return CodeScope.open(loader);
        };
        java.lang.reflect.Constructor<MeguvizRefMemberResolver> constructor = MeguvizRefMemberResolver.class
                .getDeclaredConstructor(MeguvizRefMemberResolver.ScopeFactory.class, Hierarchy.class, boolean.class);
        constructor.setAccessible(true);
        List<DiagnosticsSink.Event> events = new ArrayList<DiagnosticsSink.Event>();
        try (HookEnvironment environment = HookEnvironment.create(FakeBackend.create(),
                constructor.newInstance(failsOnce, Hierarchy.DECLARED, true), events::add)) {
            List<RegistrationReceipt> receipts = environment.installAll(Arrays.asList(
                    HookSpec.builder("ref.open.one", "ref", target("one")).before(invocation -> { }).build(),
                    HookSpec.builder("ref.open.two", "ref", target("two")).before(invocation -> { }).build()));
            assertTrue(receipts.get(0).isInstalled());
            assertTrue(receipts.get(1).isInstalled());
        }
        assertEquals("one failed batch open, then one scope per target", 3, opens.get());
        assertEquals(1, events.size());
        assertEquals(DiagnosticsSink.Event.Kind.BACKEND_FAILURE, events.get(0).kind());
        assertSame(broken, events.get(0).failure().getCause());
    }

    @Test public void customFactoryKeepsPerResolutionOwnership() throws Exception {
        AtomicInteger creates = new AtomicInteger();
        MeguvizRefMemberResolver custom = MeguvizRefMemberResolver.withScope(loader -> {
            creates.incrementAndGet(); return CodeScope.open(loader);
        }, Hierarchy.DECLARED);
        assertNull(custom.openBatch(LOADER));
        assertEquals(0, creates.get());
        custom.resolve(target("one"), LOADER);
        custom.resolve(target("two"), LOADER);
        assertEquals(2, creates.get());
        assertNull(MeguvizRefMemberResolver.withQueries((target, owner) -> null).openBatch(LOADER));
    }
}
