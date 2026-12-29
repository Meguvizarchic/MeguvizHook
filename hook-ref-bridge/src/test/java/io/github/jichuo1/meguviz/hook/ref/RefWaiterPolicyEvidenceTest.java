// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.ref;

import io.github.jichuo1.meguviz.hook.api.TargetKind;
import io.github.jichuo1.meguviz.hook.api.TargetSpec;
import io.github.jichuo1.meguviz.hook.core.spi.BackendContext;
import io.github.jichuo1.meguviz.hook.core.spi.BackendInstallException;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import io.github.jichuo1.meguviz.ref.api.evidence.CodeIdentity;
import io.github.jichuo1.meguviz.ref.api.evidence.ResolutionReceipt;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import io.github.jichuo1.meguviz.ref.spi.CandidateBatch;
import io.github.jichuo1.meguviz.ref.spi.CandidateProvider;
import io.github.jichuo1.meguviz.ref.spi.CandidateRequest;
import io.github.jichuo1.meguviz.ref.spi.ProviderDescriptor;
import io.github.jichuo1.meguviz.ref.spi.ProviderRegistry;
import java.lang.reflect.Executable;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Contract against Ref 1.2, which reports the interruption origin. The Ref 1.0 counterpart is
 * {@link RefWaiterPolicyOldCompatibilityTest}, run by {@code legacyRefTest} with Ref 1.0.0.
 */
public final class RefWaiterPolicyEvidenceTest {
    public static final class Host { public String value() { return "value"; } }

    private static final ClassLoader LOADER = Host.class.getClassLoader();
    private static final TargetSpec.DescriptorTarget TARGET = TargetSpec.descriptor(TargetKind.METHOD,
            Host.class.getName(), "value").parameters().returning("java.lang.String").build();
    private static final MeguvizRefResolverSession.WaiterInterruptionPolicy ISOLATE =
            MeguvizRefResolverSession.WaiterInterruptionPolicy.ISOLATE_VERIFIED_WAITER;
    private static final MeguvizRefResolverSession.WaiterInterruptionPolicy RETIRE =
            MeguvizRefResolverSession.WaiterInterruptionPolicy.RETIRE_SESSION;

    private static final class Context implements BackendContext {
        @Override public String processName() { return "test.process"; }
        @Override public ClassLoader classLoader() { return LOADER; }
        @Override public long codeEpoch() { return 1; }
    }

    private static QuerySpec query(Class<?> owner) {
        return QuerySpec.builder(owner, MemberKind.METHOD).name("value").parameterCount(0)
                .provider("test").selection(Selection.ALL).resultLimit(16).build();
    }

    /** One provider-backed session whose first discovery blocks until released. */
    private static final class Fixture {
        final CountDownLatch ownerEntered = new CountDownLatch(1);
        final CountDownLatch ownerRelease = new CountDownLatch(1);
        final AtomicInteger discoveries = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final AtomicReference<CodeScope> scope = new AtomicReference<CodeScope>();
        final MeguvizRefResolverSession session;

        Fixture(MeguvizRefResolverSession.WaiterInterruptionPolicy policy, boolean block) throws Exception {
            this(policy, block, MeguvizRefResolverSession.ResolutionMode.CACHED);
        }

        Fixture(MeguvizRefResolverSession.WaiterInterruptionPolicy policy, boolean block,
                MeguvizRefResolverSession.ResolutionMode mode) throws Exception {
            CandidateProvider provider = new CandidateProvider() {
                @Override public ProviderDescriptor descriptor() {
                    return new ProviderDescriptor("test", "1", 1, 0, "", Collections.emptyList());
                }
                @Override public CandidateBatch discover(CandidateRequest request) throws Exception {
                    if (discoveries.incrementAndGet() == 1 && block) {
                        ownerEntered.countDown();
                        if (!ownerRelease.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("owner timed out");
                    }
                    MemberDescriptor member = MemberDescriptor.from(Host.class.getDeclaredMethod("value"));
                    return new CandidateBatch(Collections.singletonList(member), request.codeFingerprint(), "test", true);
                }
                @Override public void close() { closes.incrementAndGet(); }
            };
            session = MeguvizRefResolverSession.withQueries(new Context(), loader -> {
                CodeScope opened = CodeScope.open(loader);
                opened.installProviders(ProviderRegistry.create(Collections.singletonList(provider)),
                        CodeIdentity.strong(Collections.singletonMap("test", "a".repeat(64)), "loader", "v1"));
                scope.set(opened);
                return opened;
            }, (target, owner) -> query(owner), policy, mode);
        }
    }

    /** Owner blocks inside the provider; a second thread joins the same flight and is interrupted. */
    private static final class Race {
        final AtomicReference<List<Executable>> ownerResult = new AtomicReference<List<Executable>>();
        final AtomicReference<Throwable> ownerError = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> waiterError = new AtomicReference<Throwable>();
        final AtomicBoolean waiterInterrupted = new AtomicBoolean();
        final Thread owner;
        final Thread waiter;

        Race(Fixture fixture) {
            owner = new Thread(() -> {
                try { ownerResult.set(fixture.session.resolve(TARGET, LOADER)); }
                catch (Throwable failure) { ownerError.set(failure); }
            }, "ref-owner");
            waiter = new Thread(() -> {
                try { fixture.session.resolve(TARGET, LOADER); }
                catch (Throwable failure) { waiterError.set(failure); }
                finally { waiterInterrupted.set(Thread.currentThread().isInterrupted()); }
            }, "ref-waiter");
            owner.setDaemon(true); waiter.setDaemon(true);
        }

        void interruptWaiterInFlight(Fixture fixture) throws Exception {
            owner.start();
            assertTrue("owner did not enter provider", fixture.ownerEntered.await(5, TimeUnit.SECONDS));
            waiter.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
            while (fixture.scope.get().diagnostics().get("inFlight") < 2L) {
                if (System.nanoTime() >= deadline) fail("waiter did not enter Ref");
                Thread.yield();
            }
            waiter.interrupt();
            waiter.join(5000);
            assertFalse("waiter did not finish", waiter.isAlive());
        }

        void finish(Fixture fixture) throws Exception {
            fixture.ownerRelease.countDown();
            if (owner.getState() != Thread.State.NEW) owner.join(5000);
            if (waiter.getState() != Thread.State.NEW) waiter.join(5000);
            assertFalse(owner.isAlive()); assertFalse(waiter.isAlive());
        }
    }

    private static ResolutionReceipt.InterruptionOrigin origin(Throwable failure) {
        assertTrue("expected a Ref resolution failure: " + failure, failure instanceof MeguvizRefResolutionException);
        return ((MeguvizRefResolutionException) failure).receipt().interruptionOrigin();
    }

    @Test public void evidenceIsProbedOnlyForTheIsolatingPolicy() throws Exception {
        MeguvizRefResolverSession defaultSession = MeguvizRefResolverSession.open(new Context());
        MeguvizRefResolverSession explicitDefault = MeguvizRefResolverSession.open(new Context(), RETIRE);
        MeguvizRefResolverSession isolated = MeguvizRefResolverSession.open(new Context(), ISOLATE);
        try {
            assertFalse(defaultSession.isWaiterInterruptionEvidenceAvailable());
            assertFalse(explicitDefault.isWaiterInterruptionEvidenceAvailable());
            assertTrue("Ref 1.2 exposes interruptionOrigin", isolated.isWaiterInterruptionEvidenceAvailable());
            assertEquals(1, defaultSession.resolve(TARGET, LOADER).size());
            assertEquals(1, isolated.resolve(TARGET, LOADER).size());
        } finally {
            defaultSession.close(); explicitDefault.close(); isolated.close();
        }
    }

    @Test public void verifiedWaiterInterruptLeavesTheSessionOpen() throws Exception {
        Fixture fixture = new Fixture(ISOLATE, true);
        Race race = new Race(fixture);
        try {
            assertTrue(fixture.session.isWaiterInterruptionEvidenceAvailable());
            race.interruptWaiterInFlight(fixture);
            assertEquals(ResolutionReceipt.InterruptionOrigin.SINGLE_FLIGHT_WAITER, origin(race.waiterError.get()));
            assertEquals("wait_interrupted", ((MeguvizRefResolutionException) race.waiterError.get()).receipt().reason());
            assertTrue("the waiter's interrupt is restored", race.waiterInterrupted.get());
            // Only the waiter gave up: the session and the owner's flight are untouched.
            assertEquals(MeguvizRefResolverSession.State.OPEN, fixture.session.report().state());
            assertEquals(1, fixture.session.report().inFlight());
        } finally {
            race.finish(fixture);
        }
        try {
            assertNull("owner failed: " + race.ownerError.get(), race.ownerError.get());
            assertEquals(1, race.ownerResult.get().size());
            assertEquals(MeguvizRefResolverSession.State.OPEN, fixture.session.report().state());
            assertEquals(0, fixture.session.report().inFlight());
            assertEquals("the session keeps serving later resolutions", 1, fixture.session.resolve(TARGET, LOADER).size());
        } finally {
            fixture.session.close();
        }
        assertEquals(MeguvizRefResolverSession.State.CLOSED, fixture.session.report().state());
        assertEquals(CodeScope.State.CLOSED, fixture.scope.get().state());
        assertEquals(1, fixture.closes.get());
    }

    @Test public void rawWaiterInterruptRetainsTrustedOriginWithoutBindings() throws Exception {
        Fixture fixture = new Fixture(ISOLATE, true, MeguvizRefResolverSession.ResolutionMode.RAW_IF_AVAILABLE);
        Race race = new Race(fixture);
        try {
            race.interruptWaiterInFlight(fixture);
            assertEquals(ResolutionReceipt.InterruptionOrigin.SINGLE_FLIGHT_WAITER, origin(race.waiterError.get()));
            assertTrue(race.waiterInterrupted.get());
            assertEquals(MeguvizRefResolverSession.State.OPEN, fixture.session.report().state());
            race.finish(fixture);
            assertNull(race.ownerError.get());
            assertEquals(1, race.ownerResult.get().size());
            assertEquals(Long.valueOf(0L), fixture.scope.get().diagnostics().get("bindings"));
        } finally {
            race.finish(fixture);
            fixture.session.close();
        }
        assertEquals(1, fixture.closes.get());
    }

    @Test public void defaultPolicyStillRetiresTheSessionOnAVerifiedWaiter() throws Exception {
        Fixture fixture = new Fixture(RETIRE, true);
        Race race = new Race(fixture);
        try {
            assertFalse(fixture.session.isWaiterInterruptionEvidenceAvailable());
            race.interruptWaiterInFlight(fixture);
            // Ref 1.2 reports a verified waiter, but the default policy does not look at it.
            assertEquals(ResolutionReceipt.InterruptionOrigin.SINGLE_FLIGHT_WAITER, origin(race.waiterError.get()));
            assertTrue(race.waiterInterrupted.get());
            assertEquals(MeguvizRefResolverSession.State.DRAINING, fixture.session.report().state());
            assertEquals(1, fixture.session.report().inFlight());
        } finally {
            race.finish(fixture);
            fixture.session.close();
        }
        assertTrue(race.ownerError.get() instanceof BackendInstallException);
        assertEquals(MeguvizRefResolverSession.State.CLOSED, fixture.session.report().state());
        assertEquals(CodeScope.State.CLOSED, fixture.scope.get().state());
        assertEquals(1, fixture.closes.get());
    }

    @Test public void interruptBeforeEntryIsNotAVerifiedWaiterAndRetires() throws Exception {
        Fixture fixture = new Fixture(ISOLATE, false);
        Throwable failure = null;
        boolean stillInterrupted;
        Thread.currentThread().interrupt();
        try {
            fixture.session.resolve(TARGET, LOADER);
        } catch (Throwable error) {
            failure = error;
        } finally {
            stillInterrupted = Thread.interrupted();
        }
        try {
            assertTrue("the caller's interrupt is preserved", stillInterrupted);
            assertNotNull("an interrupted resolution must not succeed", failure);
            assertEquals(ResolutionReceipt.InterruptionOrigin.UNKNOWN, origin(failure));
            // Not a verified waiter, so even the isolating policy retires the whole session.
            assertNotEquals(MeguvizRefResolverSession.State.OPEN, fixture.session.report().state());
            assertThrows(BackendInstallException.class, () -> fixture.session.resolve(TARGET, LOADER));
        } finally {
            fixture.session.close();
        }
        assertEquals(MeguvizRefResolverSession.State.CLOSED, fixture.session.report().state());
        assertEquals(1, fixture.closes.get());
    }
}
