// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.testing.conformance;

import io.github.jichuo1.meguviz.hook.api.BackendCapabilities;
import io.github.jichuo1.meguviz.hook.api.BeforeCallback;
import io.github.jichuo1.meguviz.hook.api.CloseReport;
import io.github.jichuo1.meguviz.hook.api.HookRegistration;
import io.github.jichuo1.meguviz.hook.api.HookSpec;
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;
import io.github.jichuo1.meguviz.hook.core.BoundPlan;
import io.github.jichuo1.meguviz.hook.core.DispatchChannel;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.core.spi.BackendCloseReport;
import io.github.jichuo1.meguviz.hook.core.spi.BackendContext;
import io.github.jichuo1.meguviz.hook.core.spi.BackendHandle;
import io.github.jichuo1.meguviz.hook.core.spi.HookBackend;
import io.github.jichuo1.meguviz.hook.testing.FakeBackend;
import java.lang.ref.WeakReference;
import java.lang.reflect.Executable;
import org.junit.Test;
import static org.junit.Assert.*;

/** An environment stops owning a registration that was closed on its own and whose entry is restored. */
public final class ClosedRegistrationReleaseTest {
    private static final Executable ADD = TestSupport.method("add", int.class, int.class);

    /** Retains neither plans nor channels, so only the environment can keep a closed registration alive. */
    private static final class Backend implements HookBackend {
        final FakeBackend declared = FakeBackend.create();
        CloseReport.EntryRestoration restoration = CloseReport.EntryRestoration.RESTORED;
        boolean resident;
        Runnable onNextUninstall;
        int uninstalls;

        @Override public String id() { return declared.id(); }
        @Override public BackendCapabilities capabilities() { return declared.capabilities(); }
        @Override public BackendContext context() { return declared.context(); }
        @Override public BackendHandle install(BoundPlan plan, DispatchChannel channel) {
            return () -> {
                uninstalls++;
                Runnable action = onNextUninstall;
                onNextUninstall = null;
                if (action != null) action.run();
                return new BackendCloseReport(restoration, CloseReport.PhysicalRelease.NOT_CLAIMED, resident, "test");
            };
        }
    }

    private static HookSpec spec(String id) {
        return TestSupport.spec(id, ADD).before(invocation -> { }).build();
    }

    @Test public void restoredRegistrationsAreReleasedEvenWhenTheBackendStaysResident() {
        for (boolean resident : new boolean[]{false, true}) {
            Backend backend = new Backend();
            backend.resident = resident;
            try (HookEnvironment environment = HookEnvironment.create(backend)) {
                HookRegistration live = TestSupport.installOrFail(environment, spec("release.live"));
                for (int i = 0; i < 3; i++) {
                    TestSupport.installOrFail(environment, spec("release." + i)).close();
                }
                assertEquals("resident=" + resident, 1, environment.activeRegistrationCount());
                TestSupport.installOrFail(environment, spec("release.0"));
                assertEquals(2, environment.activeRegistrationCount());
                live.close();
                assertEquals(1, environment.activeRegistrationCount());
            }
        }
    }

    @Test public void unconfirmedRegistrationsStayOwnedAndBlockReuse() {
        for (CloseReport.EntryRestoration restoration : new CloseReport.EntryRestoration[]{
                CloseReport.EntryRestoration.UNKNOWN, CloseReport.EntryRestoration.NOT_RESTORED}) {
            Backend backend = new Backend();
            backend.restoration = restoration;
            try (HookEnvironment environment = HookEnvironment.create(backend)) {
                TestSupport.installOrFail(environment, spec("release.uncertain")).close();
                assertEquals(restoration.toString(), 1, environment.activeRegistrationCount());
                assertEquals(RegistrationReceipt.Status.TEMPORARILY_UNAVAILABLE,
                        environment.install(spec("release.uncertain")).status());
                assertEquals(1, environment.activeRegistrationCount());
            }
        }
    }

    @Test public void closingASupersededRegistrationKeepsTheCurrentGeneration() {
        FakeBackend backend = FakeBackend.create();
        try (HookEnvironment environment = HookEnvironment.create(backend)) {
            HookSpec spec = spec("release.replaced");
            HookRegistration old = TestSupport.installOrFail(environment, spec);
            RegistrationReceipt replaced = environment.forceReplace(spec);
            assertTrue(replaced.toString(), replaced.isInstalled());
            old.close();
            assertEquals(1, environment.activeRegistrationCount());
            assertTrue(backend.isHooked(ADD));
            replaced.registration().close();
            assertEquals(0, environment.activeRegistrationCount());
        }
    }

    @Test public void queryingDuringAReentrantEnvironmentCloseStillClosesEveryRegistration() {
        Backend backend = new Backend();
        HookEnvironment environment = HookEnvironment.create(backend);
        TestSupport.installOrFail(environment, spec("release.reentrant.first"));
        HookRegistration second = TestSupport.installOrFail(environment, spec("release.reentrant.second"));
        TestSupport.installOrFail(environment, spec("release.reentrant.third"));
        backend.onNextUninstall = () -> {
            second.close();
            environment.activeRegistrationCount();
        };
        synchronized (environment) {
            environment.close();
        }
        assertEquals(3, backend.uninstalls);
        assertEquals(0, environment.activeRegistrationCount());
    }

    @Test public void closingTheEnvironmentFromAnUninstallIsRejectedAndLeavesItOpen() {
        for (boolean underMonitor : new boolean[]{false, true}) {
            Backend backend = new Backend();
            try (HookEnvironment environment = HookEnvironment.create(backend)) {
                HookRegistration closing = TestSupport.installOrFail(environment, spec("release.uninstalling"));
                TestSupport.installOrFail(environment, spec("release.other"));
                Throwable[] rejected = new Throwable[1];
                backend.onNextUninstall = () -> rejected[0] = TestSupport.capture(environment::close);
                CloseReport report;
                if (underMonitor) {
                    synchronized (environment) { report = closing.close(); }
                } else {
                    report = closing.close();
                }
                String label = "underMonitor=" + underMonitor;
                assertTrue(label, rejected[0] instanceof IllegalStateException);
                assertFalse(label, environment.isCloseRequested());
                assertEquals(label, CloseReport.EntryRestoration.RESTORED, report.entryRestoration());
                assertEquals(label, 1, backend.uninstalls);
                assertEquals(label, 1, environment.activeRegistrationCount());
                TestSupport.installOrFail(environment, spec("release.still-open"));
            }
            assertEquals(3, backend.uninstalls);
        }
    }

    @Test public void theNextInstallReleasesClosedCallbacks() throws Exception {
        try (HookEnvironment environment = HookEnvironment.create(new Backend())) {
            WeakReference<BeforeCallback> callback = installAndClose(environment);
            TestSupport.installOrFail(environment, spec("release.next"));
            for (int i = 0; i < 100 && !cleared(callback); i++) {
                // Not System.gc(): Android 8.1 skips it unless finalization has just run.
                Runtime.getRuntime().gc();
                Thread.sleep(10);
            }
            assertTrue("the closed registration is still reachable", cleared(callback));
        }
    }

    /** Own frame: ART may treat a referent left in the waiting loop's registers as a root. */
    private static boolean cleared(WeakReference<?> reference) {
        return reference.get() == null;
    }

    private static WeakReference<BeforeCallback> installAndClose(HookEnvironment environment) {
        byte[] captured = new byte[16];
        BeforeCallback callback = invocation -> {
            if (captured.length == 0) throw new AssertionError();
        };
        TestSupport.installOrFail(environment, TestSupport.spec("release.weak", ADD).before(callback).build()).close();
        return new WeakReference<BeforeCallback>(callback);
    }
}
