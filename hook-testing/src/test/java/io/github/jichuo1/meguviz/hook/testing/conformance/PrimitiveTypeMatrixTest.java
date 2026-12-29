// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.testing.conformance;

import io.github.jichuo1.meguviz.hook.api.MutableArgsInvocation;
import io.github.jichuo1.meguviz.hook.api.ParameterAccess;
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;
import io.github.jichuo1.meguviz.hook.core.HookEnvironment;
import io.github.jichuo1.meguviz.hook.testing.FakeBackend;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Every primitive slot accepts exactly its own wrapper: no widening, narrowing, null or reference. */
public class PrimitiveTypeMatrixTest {
    public static final class Targets {
        public static boolean same(boolean value) { return value; }
        public static byte same(byte value) { return value; }
        public static char same(char value) { return value; }
        public static short same(short value) { return value; }
        public static int same(int value) { return value; }
        public static long same(long value) { return value; }
        public static float same(float value) { return value; }
        public static double same(double value) { return value; }
    }

    private static Map<Class<?>, Object> samples() {
        Map<Class<?>, Object> samples = new LinkedHashMap<Class<?>, Object>();
        samples.put(boolean.class, Boolean.TRUE);
        samples.put(byte.class, Byte.valueOf((byte) 1));
        samples.put(char.class, Character.valueOf('1'));
        samples.put(short.class, Short.valueOf((short) 1));
        samples.put(int.class, Integer.valueOf(1));
        samples.put(long.class, Long.valueOf(1L));
        samples.put(float.class, Float.valueOf(1F));
        samples.put(double.class, Double.valueOf(1D));
        samples.put(String.class, "1");
        samples.put(void.class, null);
        return samples;
    }

    @Test
    public void constantReplacementAcceptsOnlyTheExactWrapper() throws Throwable {
        for (Class<?> type : samples().keySet()) {
            if (!type.isPrimitive() || type == void.class) continue;
            Method target = Targets.class.getMethod("same", type);
            for (Map.Entry<Class<?>, Object> sample : samples().entrySet()) {
                HookEnvironment environment = HookEnvironment.create(FakeBackend.create());
                try {
                    RegistrationReceipt receipt = environment.install(TestSupport.spec("matrix.constant", target)
                            .replaceConstant(sample.getValue()).build());
                    assertEquals(type + " <- " + sample.getKey(), sample.getKey() == type
                            ? RegistrationReceipt.Status.INSTALLED : RegistrationReceipt.Status.FAILED, receipt.status());
                } finally {
                    environment.close();
                }
            }
        }
    }

    @Test
    public void callbackWritesAcceptOnlyTheExactWrapper() throws Throwable {
        for (Class<?> type : samples().keySet()) {
            if (!type.isPrimitive() || type == void.class) continue;
            Method target = Targets.class.getMethod("same", type);
            Object own = samples().get(type);
            Map<String, Throwable> writes = new LinkedHashMap<String, Throwable>();
            FakeBackend backend = FakeBackend.create();
            HookEnvironment environment = HookEnvironment.create(backend);
            try {
                TestSupport.installOrFail(environment, TestSupport.spec("matrix.callback", target)
                        .access(ParameterAccess.MUTABLE_ARGS)
                        .before(invocation -> {
                            for (Map.Entry<Class<?>, Object> sample : samples().entrySet()) {
                                Object value = sample.getValue();
                                writes.put("argument " + sample.getKey(), TestSupport.capture(
                                        () -> ((MutableArgsInvocation) invocation).setArgument(0, value)));
                                writes.put("early " + sample.getKey(), TestSupport.capture(
                                        () -> invocation.setEarlyResult(value)));
                            }
                        })
                        .after((invocation, result) -> {
                            for (Map.Entry<Class<?>, Object> sample : samples().entrySet()) {
                                Object value = sample.getValue();
                                writes.put("result " + sample.getKey(), TestSupport.capture(
                                        () -> result.setResult(value)));
                            }
                        })
                        .build());
                assertEquals("a rejected write must keep the accepted value", own, backend.call(target, null, own));
            } finally {
                environment.close();
            }
            assertEquals(3 * samples().size(), writes.size());
            for (Map.Entry<String, Throwable> write : writes.entrySet()) {
                String label = type + " <- " + write.getKey();
                if (write.getKey().endsWith(" " + type)) assertNull(label, write.getValue());
                else assertTrue(label + ": " + write.getValue(), write.getValue() instanceof IllegalArgumentException);
            }
        }
    }
}
