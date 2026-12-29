// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.testing.conformance;

import io.github.jichuo1.meguviz.hook.api.BeforeCallback;
import io.github.jichuo1.meguviz.hook.api.Capability;
import io.github.jichuo1.meguviz.hook.api.ErrorPolicy;
import io.github.jichuo1.meguviz.hook.api.HookId;
import io.github.jichuo1.meguviz.hook.api.HookOwner;
import io.github.jichuo1.meguviz.hook.api.HookSpec;
import io.github.jichuo1.meguviz.hook.api.ParameterAccess;
import io.github.jichuo1.meguviz.hook.api.ProcessFilter;
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;
import io.github.jichuo1.meguviz.hook.api.TargetKind;
import io.github.jichuo1.meguviz.hook.api.TargetSpec;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.testing.FakeBackend;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public final class HookSpecFactoryTest {
    private static final Executable ADD = TestSupport.method("add", int.class, int.class);

    @Test public void descriptorFactoryPreservesBuilderIdentityAndOptions() {
        TargetSpec target = TargetSpec.descriptor(TargetKind.METHOD, "example.Target", "work")
                .parameters("int").returning("int").build();
        BeforeCallback callback = invocation -> invocation.setEarlyResult(3);
        HookSpec old = new HookSpec.Builder(HookId.of("factory.target"), HookOwner.of("owner"), target)
                .before(callback).priority(70).build();
        HookSpec concise = HookSpec.builder("factory.target", "owner", target)
                .before(callback).priority(70).build();
        assertSame(target, concise.target());
        assertSame(callback, concise.beforeCallbacks().get(0));
        assertEquals(old.id(), concise.id());
        assertEquals(old.owner(), concise.owner());
        assertTrue(old.hasSameSemantics(concise));
    }

    @Test public void everyOptionIsPartOfTheSemantics() {
        BeforeCallback callback = invocation -> { };
        HookSpec base = HookSpec.forMember("semantics", "owner", ADD).before(callback).build();
        assertTrue(base.hasSameSemantics(HookSpec.forMember("semantics", "owner", ADD).before(callback).build()));

        Map<String, HookSpec> changed = new LinkedHashMap<String, HookSpec>();
        changed.put("id", HookSpec.forMember("semantics.other", "owner", ADD).before(callback).build());
        changed.put("owner", HookSpec.forMember("semantics", "another", ADD).before(callback).build());
        changed.put("access", HookSpec.forMember("semantics", "owner", ADD)
                .access(ParameterAccess.READ_ARGS_VIEW).before(callback).build());
        changed.put("errorPolicy", HookSpec.forMember("semantics", "owner", ADD)
                .errorPolicy(ErrorPolicy.FRAMEWORK_PROTECTIVE).before(callback).build());
        changed.put("priority", HookSpec.forMember("semantics", "owner", ADD).priority(51).before(callback).build());
        changed.put("processes", HookSpec.forMember("semantics", "owner", ADD)
                .processes(ProcessFilter.only("some.process")).before(callback).build());
        changed.put("capabilities", HookSpec.forMember("semantics", "owner", ADD)
                .require(Capability.FRAMEWORK_CHAIN).before(callback).build());
        for (Map.Entry<String, HookSpec> entry : changed.entrySet()) {
            assertFalse(entry.getKey(), base.hasSameSemantics(entry.getValue()));
            assertFalse(entry.getKey(), entry.getValue().hasSameSemantics(base));
        }

        FakeBackend backend = FakeBackend.create();
        try (HookEnvironment environment = HookEnvironment.create(backend)) {
            assertTrue(environment.install(base).isInstalled());
            for (String option : new String[]{"owner", "access", "priority", "capabilities"}) {
                assertEquals(option, RegistrationReceipt.Status.CONFLICT, environment.install(changed.get(option)).status());
            }
            assertEquals(RegistrationReceipt.Status.ALREADY_INSTALLED, environment.install(base).status());
            assertEquals(1, backend.installCount());
        }
    }

    @Test public void aroundRejectsBeforeAndAfterInEitherOrder() {
        assertExclusive(() -> HookSpec.forMember("around", "owner", ADD).around(i -> i.proceed()).before(i -> { }).build());
        assertExclusive(() -> HookSpec.forMember("around", "owner", ADD).around(i -> i.proceed()).after((i, r) -> { }).build());
        assertExclusive(() -> HookSpec.forMember("around", "owner", ADD).before(i -> { }).around(i -> i.proceed()).build());
        assertExclusive(() -> HookSpec.forMember("around", "owner", ADD).after((i, r) -> { }).around(i -> i.proceed()).build());
    }

    private static void assertExclusive(TestSupport.ThrowingCall build) {
        Throwable failure = TestSupport.capture(build);
        assertTrue(String.valueOf(failure), failure instanceof IllegalArgumentException);
    }

    @Test public void defaultPriorityMatchesTheFrameworkDefault() {
        assertEquals(50, HookSpec.DEFAULT_PRIORITY);
        assertEquals(50, HookSpec.forMember("priority", "owner", ADD).before(i -> { }).build().priority());
    }

    @Test public void nullParameterElementIsRejectedWhileNullArrayStillMeansAnyOverload() {
        TargetSpec.DescriptorTarget.Builder builder = TargetSpec.descriptor(TargetKind.METHOD, "example.Target", "work");
        assertThrows(NullPointerException.class, () -> builder.parameters((String) null));
        assertThrows(NullPointerException.class, () -> builder.parameters("int", null));
        assertNull(builder.parameters((String[]) null).build().parameterTypeNames());
        assertTrue(builder.parameters().build().parameterTypeNames().isEmpty());
    }

    @Test public void memberFactorySupportsMethodsAndConstructorsWithoutChangingExecution() throws Throwable {
        Constructor<StringBuilder> constructor = StringBuilder.class.getConstructor();
        HookSpec constructorSpec = HookSpec.forMember("factory.constructor", "owner", constructor)
                .before(invocation -> { }).build();
        assertSame(constructor, ((TargetSpec.MemberTarget) constructorSpec.target()).executable());
        FakeBackend backend = FakeBackend.create();
        backend.onTarget(ADD, (self, args) -> (Integer) args[0] + (Integer) args[1]);
        try (HookEnvironment environment = HookEnvironment.create(backend)) {
            RegistrationReceipt receipt = environment.install(HookSpec.forMember("factory.constant", "owner", ADD)
                    .replaceConstant(42).build());
            assertTrue(receipt.isInstalled());
            assertEquals(42, backend.call(ADD, null, 1, 2));
            assertEquals(0, backend.originalCallCount(ADD));
            assertEquals(0, backend.argumentMaterializationCount());
            assertTrue(receipt.registration().close().newCallbacksRejected());
            assertEquals(3, backend.call(ADD, null, 1, 2));
        }
    }

    @Test public void factoryPreservesExistingValidation() {
        TargetSpec target = TargetSpec.ofMember(ADD);
        assertThrows(NullPointerException.class, () -> HookSpec.builder(null, "owner", target));
        assertThrows(IllegalArgumentException.class, () -> HookSpec.builder("bad id", "owner", target));
        assertThrows(IllegalArgumentException.class, () -> HookSpec.builder("valid.id", "  ", target));
        assertThrows(NullPointerException.class, () -> HookSpec.builder("valid.id", "owner", null));
        assertThrows(NullPointerException.class, () -> HookSpec.forMember("valid.id", "owner", null));
        assertThrows(IllegalArgumentException.class, () -> HookSpec.forMember("valid.id", "owner", ADD).build());
    }
}
