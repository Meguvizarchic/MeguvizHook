// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.backend.libxposed102;

import io.github.jichuo1.meguviz.hook.api.HookId;
import io.github.jichuo1.meguviz.hook.api.HookOwner;
import io.github.jichuo1.meguviz.hook.api.HookSpec;
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;
import io.github.jichuo1.meguviz.hook.api.TargetSpec;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.libxposed.api.XposedInterface;

import org.junit.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Targets known to be unhookable fail before the framework call instead of stopping the batch. */
public class UnhookableTarget102Test {
    @Test
    public void unhookableTargetsFailAloneAndTheBatchContinues() throws Exception {
        List<Executable> hooked = new ArrayList<Executable>();
        HookEnvironment environment = HookEnvironment.create(new LibXposed102Backend(framework(hooked),
                new LibXposed102Context("stub.process", getClass().getClassLoader(), 1L)));
        Executable ordinary = UnhookableTarget102Test.class.getMethod("add", int.class, int.class);
        HookSpec abstractTarget = spec("unhookable.abstract", Runnable.class.getMethod("run"));
        try {
            List<RegistrationReceipt> receipts = environment.installAll(Arrays.asList(
                    abstractTarget,
                    spec("unhookable.new-instance", Constructor.class.getMethod("newInstance", Object[].class)),
                    spec("hookable.add", ordinary)));
            assertEquals(RegistrationReceipt.Status.FAILED, receipts.get(0).status());
            assertEquals(RegistrationReceipt.Status.FAILED, receipts.get(1).status());
            assertTrue(receipts.get(2).isInstalled());
            assertEquals(Collections.singletonList(ordinary), hooked);
            assertEquals("a known failure does not quarantine the id", RegistrationReceipt.Status.FAILED,
                    environment.install(abstractTarget).status());
        } finally {
            environment.close();
        }
    }

    public static int add(int left, int right) { return left + right; }

    private static HookSpec spec(String id, Executable target) {
        return new HookSpec.Builder(HookId.of(id), HookOwner.of("adapter-test"), TargetSpec.ofMember(target))
                .before(invocation -> { }).build();
    }

    private static XposedInterface framework(List<Executable> hooked) {
        return proxy(XposedInterface.class, (proxy, method, args) -> {
            switch (method.getName()) {
                case "getApiVersion": return 102;
                case "getFrameworkName": return "UnhookableStub";
                case "getFrameworkVersion": return "1";
                case "hook":
                    hooked.add((Executable) args[0]);
                    return builder();
                default: throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    private static XposedInterface.HookBuilder builder() {
        return proxy(XposedInterface.HookBuilder.class, (proxy, method, args) ->
                method.getName().equals("intercept")
                        ? proxy(XposedInterface.HookHandle.class, (handle, call, ignored) -> null) : proxy);
    }

    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(UnhookableTarget102Test.class.getClassLoader(),
                new Class<?>[]{type}, handler));
    }
}
