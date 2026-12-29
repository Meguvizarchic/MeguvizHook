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
import io.github.jichuo1.meguviz.hook.api.CloseReport;
import io.github.jichuo1.meguviz.hook.api.HookSpec;
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;
import io.github.jichuo1.meguviz.hook.api.TargetKind;
import io.github.jichuo1.meguviz.hook.api.TargetSpec;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.core.HookInstallException;
import io.github.jichuo1.meguviz.hook.dex.DexRefHookBridge;
import io.github.jichuo1.meguviz.hook.dexconsumer.fixture.FixtureTargets;
import io.github.jichuo1.meguviz.hook.dexconsumer.fixture.InitializationTracker;
import io.github.jichuo1.meguviz.hook.testing.FakeBackend;
import io.github.jichuo1.meguviz.hook.ref.MeguvizRefMemberResolver;
import io.github.jichuo1.meguviz.hook.ref.MeguvizRefResolverSession;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import io.github.jichuo1.meguviz.ref.scope.RawResolution;

import java.lang.reflect.Method;
import java.lang.reflect.Executable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Same real Dex/JNI + Ref + SDK scenario on host JVM and Android ART, with an explicit fake backend. */
public final class BridgeScenario {
    private BridgeScenario() { }

    public static String run(byte[] dex) throws Throwable {
        long totalStarted = System.nanoTime();
        check(InitializationTracker.count == 0, "fresh process required");
        byte[] rule = ("{\"schema_version\":1,\"relation\":\"method_defs\",\"where\":{\"using_strings\":{\"all\":[{"
                + "\"op\":\"exact\",\"value\":\"meguviz-bridge-fixture-120\"}]}},\"intent\":\"unique\"}")
                .getBytes(StandardCharsets.UTF_8);
        String oneShotContracts = OneShotContracts.run(dex, rule, BridgeScenario.class.getClassLoader());
        final NativeEngine.QueryResult scalar;
        final MethodBatchQuery.Result nativeBatch;
        final long nativeOpenNs;
        final long scalarQueryNs;
        final long nativeBatchNs;
        long nativeOpenStarted = System.nanoTime();
        try (NativeEngine.Snapshot snapshot = NativeEngine.openRawDex(dex, "self-authored-bridge-fixture")) {
            nativeOpenNs = System.nanoTime() - nativeOpenStarted;
            long scalarStarted = System.nanoTime();
            scalar = snapshot.queryMethods(rule);
            scalarQueryNs = System.nanoTime() - scalarStarted;
            check(scalar.executionStatus == 0 && scalar.candidateCount() == 1, "real Dex candidate");
            check(scalar.coverage == 1 && scalar.decision == 1, "incomplete scope remains undetermined");
            byte[][] rules = new byte[16][];
            Arrays.fill(rules, rule);
            long batchStarted = System.nanoTime();
            nativeBatch = MethodBatchQuery.execute(snapshot, rules, 1 << 20, 1000000);
            nativeBatchNs = System.nanoTime() - batchStarted;
        }
        List<NativeEngine.QueryResult> queries = new ArrayList<>();
        for (int i = 0; i < nativeBatch.size(); i++) {
            NativeEngine.QueryResult result = nativeBatch.get(i);
            check(result.executionStatus == scalar.executionStatus && result.coverage == scalar.coverage
                    && result.decision == scalar.decision && result.candidateCount() == scalar.candidateCount(), "scalar/batch state");
            NativeEngine.MethodCandidate expected = scalar.candidate(0);
            NativeEngine.MethodCandidate actual = result.candidate(0);
            check(expected.owner.equals(actual.owner) && expected.name.equals(actual.name)
                    && expected.prototype.equals(actual.prototype), "scalar/batch declaration");
            queries.add(result);
        }
        long refStarted = System.nanoTime();
        DexRefHookBridge.Batch batch = DexRefHookBridge.bindBatch(queries, BridgeScenario.class.getClassLoader(), 32);
        long refBindNs = System.nanoTime() - refStarted;
        check(batch.refResolutions() == 1 && batch.reusedDescriptors() == 15, "one exact Ref call for sixteen copied queries");
        check(Long.valueOf(0).equals(batch.refDiagnostics().get("bindings")), "no Ref token bindings retained");
        check(InitializationTracker.count == 0, "binding did not request class initialization");
        DexRefHookBridge.CandidateBinding selected = batch.queries().get(0).candidates().get(0);
        check(selected.status() == DexRefHookBridge.Status.BOUND
                && selected.origin() == DexRefHookBridge.Origin.UNVERIFIED, "bound is not source attestation");
        Method method = selected.method();
        check(method.getDeclaringClass() == FixtureTargets.class && method.getName().equals("greet"), "runtime declaration");
        verifyRefMemberKinds();
        String refBridgeReport = verifyRefBridge();
        check(InitializationTracker.count == 0, "structural reflection did not request initialization");
        FakeBackend backend = FakeBackend.create();
        backend.onTarget(method, (receiver, args) -> FixtureTargets.greet((String) args[0]));
        HookEnvironment environment = HookEnvironment.create(backend);
        long hookStarted = System.nanoTime();
        try {
            HookSpec required = selected.hook("fixture.greet", "independent-consumer")
                    .replaceConstant("replacement-120").build();
            RegistrationReceipt receipt = environment.installRequired(required);
            check(receipt.isInstalled(), "known Member installed");
            RegistrationReceipt repeated = environment.installRequired(required);
            check(repeated.status() == RegistrationReceipt.Status.ALREADY_INSTALLED
                    && repeated.registration() == null, "earlier handle remains the owned registration");
            TargetSpec missing = TargetSpec.descriptor(TargetKind.METHOD, FixtureTargets.class.getName(), "absent").build();
            try {
                environment.installRequired(HookSpec.builder("fixture.missing-required", "independent-consumer", missing)
                        .before(invocation -> { }).build());
                throw new AssertionError("required missing target must surface its receipt");
            } catch (HookInstallException failure) {
                check(failure.receipt().status() == RegistrationReceipt.Status.TARGET_MISSING
                        && failure.receipt().registration() == null, "required missing receipt preserved");
            }
            check("replacement-120".equals(backend.call(method, null, "-input")), "SDK replacement");
            check(InitializationTracker.count == 0, "constant path did not execute original");
            CloseReport closed = receipt.registration().close();
            check(closed != null && closed.entryRestoration() == CloseReport.EntryRestoration.RESTORED, "explicit close report");
            check("meguviz-bridge-fixture-120-input".equals(backend.call(method, null, "-input")), "original after close");
            check(InitializationTracker.count == 1, "original initialized once");
        } finally { environment.close(); }
        long hookScenarioNs = System.nanoTime() - hookStarted;
        String bindingOnlyProbe = BindingOnlyProbe.run(queries, BridgeScenario.class.getClassLoader());
        String queryBindProbe = QueryAndBindProbe.run(dex, rule, BridgeScenario.class.getClassLoader());
        String traceSessionContracts = TraceSessionContracts.run();
        return "{\"nativeAbi\":" + NativeEngine.abiVersion()
                + ",\"nativeQueries\":" + nativeBatch.size()
                + ",\"nativeCacheHits\":" + nativeBatch.profile.cacheHits
                + ",\"nativePhysicalCollects\":" + nativeBatch.profile.physicalCollects
                + ",\"refResolutions\":" + batch.refResolutions()
                + ",\"reusedDescriptors\":" + batch.reusedDescriptors()
                + ",\"refMemberKindsChecked\":3"
                + ",\"retainedRefBindings\":" + batch.refDiagnostics().get("bindings")
                + ",\"coverage\":" + scalar.coverage + ",\"decision\":" + scalar.decision
                + ",\"origin\":\"UNVERIFIED\",\"hookBackend\":\"JVM_FAKE_ON_CURRENT_VM\""
                + ",\"refBridge\":" + refBridgeReport
                + ",\"requiredInstall\":{\"alreadyInstalledKeptEarlierHandle\":true,\"missingReceiptPreserved\":true}"
                + ",\"queryAndBindContracts\":" + oneShotContracts
                + ",\"bindingOnlyProbe\":" + bindingOnlyProbe
                + ",\"queryBindProbe\":" + queryBindProbe
                + ",\"traceSessionContracts\":" + traceSessionContracts
                + ",\"wallTimeNs\":{\"nativeOpen\":" + nativeOpenNs + ",\"scalarQuery\":" + scalarQueryNs
                + ",\"nativeBatch16\":" + nativeBatchNs + ",\"refBind16\":" + refBindNs
                + ",\"hookScenario\":" + hookScenarioNs + ",\"total\":" + (System.nanoTime() - totalStarted) + "}}";
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    /** Exercise all three reflection-table branches without invoking or reading target values. */
    private static void verifyRefMemberKinds() throws IllegalAccessException {
        try (CodeScope scope = CodeScope.open(BridgeScenario.class.getClassLoader())) {
            RawResolution method = scope.resolveRaw(QuerySpec.method(FixtureTargets.class, "greet", String.class));
            RawResolution field = scope.resolveRaw(QuerySpec.field(InitializationTracker.class, "count"));
            RawResolution constructor = scope.resolveRaw(QuerySpec.constructor(FixtureTargets.class));
            check(method.status() == ResolutionStatus.RESOLVED && method.members().size() == 1
                    && method.members().get(0) instanceof Method, "structural method lookup");
            check(field.status() == ResolutionStatus.RESOLVED && field.members().size() == 1
                    && field.members().get(0) instanceof java.lang.reflect.Field, "structural field lookup");
            check(constructor.status() == ResolutionStatus.RESOLVED && constructor.members().size() == 1
                    && constructor.members().get(0) instanceof java.lang.reflect.Constructor<?>, "structural constructor lookup");
        }
    }

    private static String verifyRefBridge() throws Throwable {
        String owner = FixtureTargets.class.getName();
        ClassLoader loader = BridgeScenario.class.getClassLoader();
        TargetSpec.DescriptorTarget greet = TargetSpec.descriptor(TargetKind.METHOD, owner, "greet")
                .parameters("java.lang.String").returning("java.lang.String").build();
        TargetSpec.DescriptorTarget other = TargetSpec.descriptor(TargetKind.METHOD, owner, "other")
                .parameters("int").returning("int").build();
        FakeBackend backend = FakeBackend.create();
        HookEnvironment environment = HookEnvironment.create(backend, new MeguvizRefMemberResolver());
        try {
            List<RegistrationReceipt> installed = environment.installAll(Arrays.asList(
                    HookSpec.builder("ref.greet", "independent-consumer", greet).replaceConstant("ref-batch").build(),
                    HookSpec.builder("ref.other", "independent-consumer", other).replaceConstant(91).build()));
            check(installed.size() == 2 && installed.get(0).isInstalled() && installed.get(1).isInstalled(), "default Ref installAll");
            check("ref-batch".equals(backend.call(FixtureTargets.class.getDeclaredMethod("greet", String.class), null, "input")), "Ref batch greet");
            check(Integer.valueOf(91).equals(backend.call(FixtureTargets.class.getDeclaredMethod("other", int.class), null, 1)), "Ref batch other");
        } finally { environment.close(); }
        check(environment.activeRegistrationCount() == 0, "Ref batch closed");
        long rawBindings = -1;
        long cachedBindings = -1;
        long cachedHits = -1;
        for (MeguvizRefResolverSession.ResolutionMode mode : MeguvizRefResolverSession.ResolutionMode.values()) {
            // This fixture only observes diagnostics; lifecycle ownership remains with the session.
            CodeScope[] observed = new CodeScope[1];
            MeguvizRefResolverSession session = MeguvizRefResolverSession.withQueries(backend.context(),
                    supplied -> { observed[0] = CodeScope.open(supplied); return observed[0]; },
                    (target, runtimeOwner) -> QuerySpec.builder(runtimeOwner, MemberKind.METHOD)
                            .name(target.memberName()).parameterCount(1).selection(Selection.ALL).resultLimit(16).build(),
                    MeguvizRefResolverSession.WaiterInterruptionPolicy.RETIRE_SESSION, mode);
            Map<String, Long> diagnostics;
            try {
                for (int i = 0; i < 8; i++) {
                    TargetSpec.DescriptorTarget target = (i & 1) == 0 ? greet : other;
                    List<Executable> resolved = session.resolve(target, loader);
                    check(resolved.size() == 1 && resolved.get(0).getName().equals(target.memberName()), "Ref session target");
                }
                diagnostics = observed[0].diagnostics();
                if (mode == MeguvizRefResolverSession.ResolutionMode.RAW_IF_AVAILABLE) {
                    rawBindings = diagnostics.get("bindings");
                    check(rawBindings == 0, "RAW session bindings do not accumulate");
                } else {
                    cachedBindings = diagnostics.get("bindings");
                    cachedHits = diagnostics.get("cacheHits");
                    check(cachedBindings == 2 && cachedHits >= 6, "CACHED session keeps positive reuse");
                }
            } finally { session.close(); }
            check(session.report().state() == MeguvizRefResolverSession.State.CLOSED
                    && observed[0].state() == CodeScope.State.CLOSED, "Ref session and scope closed");
        }
        return "{\"defaultBatchTargets\":2,\"sessionQueriesPerMode\":8,\"rawBindings\":" + rawBindings
                + ",\"cachedBindings\":" + cachedBindings + ",\"cachedHits\":" + cachedHits + "}";
    }
}
