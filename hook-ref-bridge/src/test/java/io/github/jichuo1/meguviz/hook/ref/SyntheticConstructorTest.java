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
import io.github.jichuo1.meguviz.hook.core.ReflectiveMemberResolver;
import io.github.jichuo1.meguviz.hook.core.spi.BatchMemberResolver;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Executable;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Kotlin default arguments add a synthetic constructor. A descriptor without parameter types must not
 * match it next to a declared one, yet a class that only has synthetic constructors stays resolvable.
 */
public final class SyntheticConstructorTest {
    private static final String BOTH = "fixture.Both";
    private static final String SYNTHETIC_ONLY = "fixture.SyntheticOnly";

    @Test public void unspecifiedParametersPreferDeclaredConstructors() throws Exception {
        ClassLoader loader = new FixtureLoader();
        BatchMemberResolver[] resolvers = {new ReflectiveMemberResolver(), new MeguvizRefMemberResolver(),
                new MeguvizRefMemberResolver().withRawAccess(false)};
        for (int i = 0; i < resolvers.length; i++) {
            for (boolean batch : new boolean[]{false, true}) {
                String label = "resolver=" + i + " batch=" + batch;
                List<Executable> declared = resolve(resolvers[i], descriptor(BOTH).build(), loader, batch);
                assertEquals(label, 1, declared.size());
                assertFalse(label, declared.get(0).isSynthetic());
                assertEquals(label, 1, declared.get(0).getParameterCount());

                List<Executable> exact = resolve(resolvers[i],
                        descriptor(BOTH).parameters("int", "java.lang.Object").build(), loader, batch);
                assertEquals(label, 1, exact.size());
                assertTrue(label + ": an exact signature still selects it", exact.get(0).isSynthetic());

                List<Executable> only = resolve(resolvers[i], descriptor(SYNTHETIC_ONLY).build(), loader, batch);
                assertEquals(label, 1, only.size());
                assertTrue(label, only.get(0).isSynthetic());
            }
        }
    }

    private static TargetSpec.DescriptorTarget.Builder descriptor(String className) {
        return TargetSpec.descriptor(TargetKind.CONSTRUCTOR, className, "<init>");
    }

    private static List<Executable> resolve(BatchMemberResolver resolver, TargetSpec.DescriptorTarget target,
                                            ClassLoader loader, boolean batch) throws Exception {
        if (!batch) return resolver.resolve(target, loader);
        BatchMemberResolver.Batch shared = resolver.openBatch(loader);
        assertNotNull(shared);
        try {
            return shared.resolve(target);
        } finally {
            shared.close();
        }
    }

    private static final class FixtureLoader extends ClassLoader {
        FixtureLoader() { super(SyntheticConstructorTest.class.getClassLoader()); }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes;
            try {
                if (BOTH.equals(name)) bytes = classFile(name, true);
                else if (SYNTHETIC_ONLY.equals(name)) bytes = classFile(name, false);
                else throw new ClassNotFoundException(name);
            } catch (IOException failure) {
                throw new ClassNotFoundException(name, failure);
            }
            return defineClass(name, bytes, 0, bytes.length);
        }
    }

    /** Minimal class file: an optional public (int) constructor and a public synthetic (int, Object) one. */
    private static byte[] classFile(String name, boolean declared) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(0xCAFEBABE);
        out.writeInt(52);
        out.writeShort(12);
        out.writeByte(1); out.writeUTF(name.replace('.', '/'));
        out.writeByte(7); out.writeShort(1);
        out.writeByte(1); out.writeUTF("java/lang/Object");
        out.writeByte(7); out.writeShort(3);
        out.writeByte(1); out.writeUTF("<init>");
        out.writeByte(1); out.writeUTF("()V");
        out.writeByte(12); out.writeShort(5); out.writeShort(6);
        out.writeByte(10); out.writeShort(4); out.writeShort(7);
        out.writeByte(1); out.writeUTF("Code");
        out.writeByte(1); out.writeUTF("(I)V");
        out.writeByte(1); out.writeUTF("(ILjava/lang/Object;)V");
        out.writeShort(0x0021); out.writeShort(2); out.writeShort(4);
        out.writeShort(0); out.writeShort(0);
        out.writeShort(declared ? 2 : 1);
        if (declared) constructor(out, 0x0001, 10);
        constructor(out, 0x1001, 11);
        out.writeShort(0);
        return bytes.toByteArray();
    }

    private static void constructor(DataOutputStream out, int flags, int descriptor) throws IOException {
        out.writeShort(flags); out.writeShort(5); out.writeShort(descriptor); out.writeShort(1);
        out.writeShort(9); out.writeInt(17);
        out.writeShort(1); out.writeShort(3); out.writeInt(5);
        // aload_0; invokespecial Object.<init>; return
        out.write(new byte[]{0x2A, (byte) 0xB7, 0, 8, (byte) 0xB1});
        out.writeShort(0); out.writeShort(0);
    }
}
