// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.ref;

import com.sun.management.ThreadMXBean;
import io.github.jichuo1.meguviz.hook.api.TargetKind;
import io.github.jichuo1.meguviz.hook.api.TargetSpec;
import io.github.jichuo1.meguviz.hook.core.spi.BackendContext;
import io.github.jichuo1.meguviz.hook.core.spi.BatchMemberResolver;
import io.github.jichuo1.meguviz.hook.core.spi.MemberResolver;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Small paired host probe, not JMH, ART, installation or end-to-end evidence. */
public final class RefBridgeBatchProbe {
    private static volatile int sink;
    private RefBridgeBatchProbe() { }
    private static final class Context implements BackendContext {
        @Override public String processName() { return "ref.batch.probe"; }
        @Override public ClassLoader classLoader() { return String.class.getClassLoader(); }
        @Override public long codeEpoch() { return 1; }
    }
    private static List<TargetSpec.DescriptorTarget> targets() {
        Method[] methods = String.class.getDeclaredMethods();
        Arrays.sort(methods, Comparator.comparing(Method::toString));
        List<TargetSpec.DescriptorTarget> targets = new ArrayList<TargetSpec.DescriptorTarget>();
        for (Method method : methods) {
            if (!Modifier.isPublic(method.getModifiers()) || method.isSynthetic() || method.isBridge()) continue;
            Class<?>[] parameters = method.getParameterTypes();
            String[] names = new String[parameters.length];
            for (int index = 0; index < names.length; index++) names[index] = parameters[index].getName();
            targets.add(TargetSpec.descriptor(TargetKind.METHOD, String.class.getName(), method.getName())
                    .parameters(names).returning(method.getReturnType().getName()).build());
            if (targets.size() == 20) return targets;
        }
        throw new IllegalStateException("20 public methods required");
    }
    private static int batch(MemberResolver resolver, List<TargetSpec.DescriptorTarget> targets) throws Exception {
        BatchMemberResolver.Batch batch = resolver instanceof BatchMemberResolver
                ? ((BatchMemberResolver) resolver).openBatch(String.class.getClassLoader()) : null;
        int count = 0;
        try {
            for (TargetSpec.DescriptorTarget target : targets) {
                List<Executable> matches = batch == null
                        ? resolver.resolve(target, String.class.getClassLoader()) : batch.resolve(target);
                if (matches.size() != 1) throw new AssertionError("different result: " + target + "/" + matches);
                count += matches.size();
            }
        } finally { if (batch != null) batch.close(); }
        return count;
    }
    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "batch20" : args[0];
        List<TargetSpec.DescriptorTarget> targets = targets();
        MeguvizRefResolverSession session = "session-repeat20".equals(mode)
                ? MeguvizRefResolverSession.open(new Context()) : null;
        MemberResolver resolver = session == null ? new MeguvizRefMemberResolver() : session;
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().getId();
        try {
            for (int warm = 0; warm < 400; warm++) sink = batch(resolver, targets);
            for (int round = 0; round < 7; round++) {
                long allocated = bean.getThreadAllocatedBytes(thread), started = System.nanoTime();
                int checksum = 0;
                for (int operation = 0; operation < 200; operation++) checksum += batch(resolver, targets);
                long elapsed = System.nanoTime() - started;
                long bytes = bean.getThreadAllocatedBytes(thread) - allocated;
                sink = checksum;
                System.out.println("{\"mode\":\"" + mode + "\",\"round\":" + round
                        + ",\"targets\":" + targets.size() + ",\"operations\":200,\"ns_per_batch\":" + elapsed / 200.0
                        + ",\"bytes_per_batch\":" + bytes / 200.0 + ",\"checksum\":" + checksum + "}");
            }
        } finally { if (session != null) session.close(); }
    }
}
