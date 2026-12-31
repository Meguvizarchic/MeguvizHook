// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.benchmark.install;

import io.github.jichuo1.meguviz.hook.api.TargetKind;
import io.github.jichuo1.meguviz.hook.api.TargetSpec;
import io.github.jichuo1.meguviz.hook.core.ReflectiveMemberResolver;
import io.github.jichuo1.meguviz.hook.core.spi.BatchMemberResolver;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

import java.lang.reflect.Executable;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * One operation opens a fresh resolver batch, performs every lookup and closes it.
 * Includes enumeration and any index construction. Inputs and the equivalence check are prepared
 * outside the measured operation. No backend, native query, installation or device is involved.
 * Scores are nanoseconds per complete batch on the host JVM, not per member.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(1)
public class MemberLookupBatchBenchmark {
    /** Fixed declared-member count, independent of the host JDK's String implementation. */
    public static final class WideFixture {
        public int length() { return 0; }
        public int m01() { return 1; }
        public int m02() { return 2; }
        public int m03() { return 3; }
        public int m04() { return 4; }
        public int m05() { return 5; }
        public int m06() { return 6; }
        public int m07() { return 7; }
        public int m08() { return 8; }
        public int m09() { return 9; }
        public int m10() { return 10; }
        public int m11() { return 11; }
        public int m12() { return 12; }
        public int m13() { return 13; }
        public int m14() { return 14; }
        public int m15() { return 15; }
        public int m16() { return 16; }
        public int m17() { return 17; }
        public int m18() { return 18; }
        public int m19() { return 19; }
        public int m20() { return 20; }
        public int m21() { return 21; }
        public int m22() { return 22; }
        public int m23() { return 23; }
        public int m24() { return 24; }
        public int m25() { return 25; }
        public int m26() { return 26; }
        public int m27() { return 27; }
        public int m28() { return 28; }
        public int m29() { return 29; }
        public int m30() { return 30; }
        public int m31() { return 31; }
        public int m32() { return 32; }
        public int m33() { return 33; }
        public int m34() { return 34; }
        public int m35() { return 35; }
        public int m36() { return 36; }
        public int m37() { return 37; }
        public int m38() { return 38; }
        public int m39() { return 39; }
        public int m40() { return 40; }
        public int m41() { return 41; }
        public int m42() { return 42; }
        public int m43() { return 43; }
        public int m44() { return 44; }
        public int m45() { return 45; }
        public int m46() { return 46; }
        public int m47() { return 47; }
        public int m48() { return 48; }
        public int m49() { return 49; }
        public int m50() { return 50; }
        public int m51() { return 51; }
        public int m52() { return 52; }
        public int m53() { return 53; }
        public int m54() { return 54; }
        public int m55() { return 55; }
        public int m56() { return 56; }
        public int m57() { return 57; }
        public int m58() { return 58; }
        public int m59() { return 59; }
        public int m60() { return 60; }
        public int m61() { return 61; }
        public int m62() { return 62; }
        public int m63() { return 63; }
    }

    private static final String[] STRING_NAMES = {"length", "isEmpty", "hashCode", "trim"};
    private static final String[] COLLECTION_NAMES = {"emptyList", "emptyMap", "emptySet"};

    @Param({"1", "4", "5", "8", "20"})
    public int lookups;

    @Param({"HIT", "MISS", "MIXED", "ALTERNATING", "COLLISION", "DISTINCT64"})
    public String shape;

    private final ReflectiveMemberResolver resolver = new ReflectiveMemberResolver();
    private final ClassLoader loader = MemberLookupBatchBenchmark.class.getClassLoader();
    private TargetSpec.DescriptorTarget[] inputs;
    private int expectedChecksum;

    @Setup(Level.Trial)
    public void setUp() throws Exception {
        if ("length".hashCode() != "lenguI".hashCode()) throw new AssertionError("collision fixture");
        if (lookups < 1) throw new IllegalArgumentException("lookups");
        if (WideFixture.class.getDeclaredMethods().length != 64) throw new AssertionError("fixture width");
        if (shape.equals("DISTINCT64") && lookups > 64) throw new IllegalArgumentException("fixture capacity");
        inputs = new TargetSpec.DescriptorTarget[lookups];
        int checksum = 1;
        try (BatchMemberResolver.Batch batch = resolver.openBatch(loader)) {
            for (int i = 0; i < lookups; i++) {
                Class<?> owner = String.class;
                String name = STRING_NAMES[i % STRING_NAMES.length];
                boolean miss = false;
                switch (shape) {
                    case "HIT":
                        break;
                    case "DISTINCT64":
                        owner = WideFixture.class;
                        name = i == 0 ? "length" : (i < 10 ? "m0" : "m") + i;
                        break;
                    case "MISS":
                        miss = true;
                        name = "absentMember";
                        break;
                    case "MIXED":
                    case "COLLISION":
                        // The fifth request is a miss after four successful queries. Both shapes
                        // have identical hit positions, differing only in the absent name.
                        miss = i >= 4 && (i & 1) == 0;
                        if (miss) name = shape.equals("COLLISION") ? "lenguI" : "absentMember";
                        break;
                    case "ALTERNATING":
                        if ((i & 1) != 0) {
                            owner = Collections.class;
                            name = COLLECTION_NAMES[(i / 2) % COLLECTION_NAMES.length];
                        }
                        break;
                    default:
                        throw new IllegalArgumentException(shape);
                }
                TargetSpec.DescriptorTarget input = TargetSpec.descriptor(TargetKind.METHOD, owner.getName(), name)
                        .parameters(new String[0]).initializeClass(false).build();
                inputs[i] = input;
                List<Executable> expected = resolver.resolve(input, loader);
                if (expected.size() != (miss ? 0 : 1) || !expected.equals(batch.resolve(input))) {
                    throw new AssertionError("fixture mismatch at " + i + ": " + shape + "/" + name);
                }
                checksum = consume(checksum, expected);
            }
        }
        expectedChecksum = checksum;
    }

    private static int consume(int previous, List<Executable> result) {
        int checksum = 31 * previous + result.size();
        return result.isEmpty() ? checksum : 31 * checksum + result.get(0).getName().hashCode();
    }

    @Benchmark
    public int resolveBatch() throws Exception {
        int checksum = 1;
        try (BatchMemberResolver.Batch batch = resolver.openBatch(loader)) {
            for (TargetSpec.DescriptorTarget input : inputs) {
                checksum = consume(checksum, batch.resolve(input));
            }
        }
        if (checksum != expectedChecksum) throw new AssertionError("batch outcome changed");
        return checksum;
    }
}
