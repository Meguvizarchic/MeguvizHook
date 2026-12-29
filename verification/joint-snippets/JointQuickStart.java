// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.snippets;

import io.github.jichuo1.dexmeguviz.NativeEngine;
import io.github.jichuo1.meguviz.hook.api.HookSpec;
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;
import io.github.jichuo1.meguviz.hook.api.TargetSpec;
import io.github.jichuo1.meguviz.hook.core.BatchTraceTransport;
import io.github.jichuo1.meguviz.hook.core.CallbackExceptionTracker;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.core.JsonLineTraceTransport;
import io.github.jichuo1.meguviz.hook.core.spi.BackendContext;
import io.github.jichuo1.meguviz.hook.core.spi.BackendInstallException;
import io.github.jichuo1.meguviz.hook.core.spi.HookBackend;
import io.github.jichuo1.meguviz.hook.dex.DexRefHookBridge;
import io.github.jichuo1.meguviz.hook.ref.MeguvizRefMemberResolver;
import io.github.jichuo1.meguviz.hook.ref.MeguvizRefResolverSession;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

/** Compile-only public API examples. The caller owns the backend, environment and selection policy. */
public final class JointQuickStart {
    private JointQuickStart() { }

    /** The supplied method must return a type compatible with this example's String replacement. */
    public static RegistrationReceipt knownMember(HookEnvironment environment, Method selectedMethod) {
        return environment.install(HookSpec.forMember("feature.title", "my-module", selectedMethod)
                .replaceConstant("replacement").build());
    }

    /** Caller closes this environment when the module's corresponding lifetime ends. */
    public static HookEnvironment refEnvironment(HookBackend backend) {
        return HookEnvironment.create(backend, new MeguvizRefMemberResolver());
    }

    public static List<RegistrationReceipt> installRefPair(HookEnvironment environment,
            TargetSpec.DescriptorTarget first, TargetSpec.DescriptorTarget second) {
        return environment.installAll(Arrays.asList(
                HookSpec.builder("feature.first", "my-module", first).before(invocation -> { }).build(),
                HookSpec.builder("feature.second", "my-module", second).before(invocation -> { }).build()));
    }

    /** Both modes return raw members whose ownership escapes the closed Ref session. */
    public static List<Executable> cachedAndRaw(BackendContext context, TargetSpec.DescriptorTarget target)
            throws BackendInstallException {
        ClassLoader loader = context.classLoader();
        try (MeguvizRefResolverSession cached = MeguvizRefResolverSession.open(context)) {
            cached.resolve(target, loader);
            cached.resolve(target, loader); // complete positive queries can reuse Ref's cache
        }
        try (MeguvizRefResolverSession raw = MeguvizRefResolverSession.open(context,
                MeguvizRefResolverSession.WaiterInterruptionPolicy.RETIRE_SESSION,
                MeguvizRefResolverSession.ResolutionMode.RAW_IF_AVAILABLE)) {
            return raw.resolve(target, loader); // avoids retained bindings on Ref 1.2, not a result cache
        }
    }

    /** Snapshot ownership stays with the caller; rules must remain unchanged during this call. */
    public static DexRefHookBridge.QueryBatch locate(NativeEngine.Snapshot snapshot, byte[][] rules,
            ClassLoader currentHostLoader) {
        return DexRefHookBridge.queryAndBindBatch(snapshot, rules, currentHostLoader, 128);
    }

    /** Direct caller selection: no uniqueness, runtime-origin or current-epoch permit is inferred. */
    public static RegistrationReceipt installSelected(HookEnvironment environment,
            DexRefHookBridge.CandidateBinding selected) {
        if (selected.status() != DexRefHookBridge.Status.BOUND) {
            throw new IllegalArgumentException("selection is not bound: " + selected.status());
        }
        return environment.install(selected.hook("feature.located", "my-module")
                .before(invocation -> { }).build());
    }

    /** Call on one worker; opening/using/closing the session on different threads is invalid. */
    public static int deliverTwoBatches(CallbackExceptionTracker tracker,
            JsonLineTraceTransport.RecordWriter writer) throws Exception {
        try (BatchTraceTransport.Session session = BatchTraceTransport.newSession(writer)) {
            int accepted = tracker.deliverBatch(session, 32);
            return accepted + tracker.deliverBatch(session, 32);
        }
    }
}
