// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core;

import io.github.jichuo1.meguviz.hook.api.TargetKind;
import io.github.jichuo1.meguviz.hook.api.TargetSpec;
import io.github.jichuo1.meguviz.hook.core.spi.BackendInstallException;
import io.github.jichuo1.meguviz.hook.core.spi.BatchMemberResolver;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Small exact-descriptor resolver used at install time only.
 *
 * <p>Scope of this implementation: declared methods/constructors of one class loaded from the
 * actual backend loader, with optional parameter and return type checks. Synthetic and bridge
 * methods are excluded; without parameter types, so are synthetic constructors next to a declared
 * one. Candidates are sorted by a stable signature key so {@code FIRST} does not
 * depend on VM reflection order. {@link #resolve} keeps no cache, so no result can outlive a code
 * epoch. Inherited members and dex-wide search are out of scope and belong to a consumer-side
 * resolver SPI implementation.
 *
 * <p>For {@code HookEnvironment.installAll} a {@link Batch} keeps, for the duration of that call
 * and one loader and code epoch, the loaded classes and one copy of each class's declared methods
 * or constructors. Only successful lookups are kept; a missing class or member is looked up again
 * for every target. Results equal those of {@link #resolve}; members of one class can be the same
 * reflective instances across targets of one batch instead of equal copies.
 */
public final class ReflectiveMemberResolver implements BatchMemberResolver {
    @Override
    public List<Executable> resolve(TargetSpec.DescriptorTarget descriptor, ClassLoader loader) throws BackendInstallException {
        return resolve(descriptor, loader, null);
    }

    @Override
    public Batch openBatch(ClassLoader loader) {
        return new MemberBatch(loader);
    }

    /** Positive per-call snapshot; see the class comment. Not thread-safe: one installAll call uses it. */
    private static final class MemberBatch implements Batch {
        private final ClassLoader loader;
        // Allocate the existing class and member maps lazily. One-off lookups never build a name index.
        private Map<String, Class<?>> loaded;
        private Map<String, Class<?>> initialized;
        private Map<Class<?>, Method[]> methods;
        // One index per batch, at most 64 KiB of int payload. No wrapper per owner and no rebuild churn.
        private static final int MIN_INDEXED_METHODS = 32;
        private static final int MAX_INDEX_BYTES = 64 * 1024;
        private static final int MAX_INDEXED_METHODS = MAX_INDEX_BYTES / (2 * Integer.BYTES);
        private static final int HITS_BEFORE_INDEX = 4;
        private Method[] frequentMethods;
        private int successfulLookups;
        private int[] links;
        private Map<Class<?>, Constructor<?>[]> constructors;
        private boolean closed;

        MemberBatch(ClassLoader loader) {
            this.loader = loader;
        }

        @Override
        public List<Executable> resolve(TargetSpec.DescriptorTarget descriptor) throws BackendInstallException {
            if (closed) throw new IllegalStateException("member batch is closed");
            return ReflectiveMemberResolver.resolve(descriptor, loader, this);
        }

        Class<?> load(String name, boolean initialize) throws ClassNotFoundException {
            Class<?> type = initialized == null ? null : initialized.get(name);
            if (type == null && !initialize && loaded != null) type = loaded.get(name);
            if (type != null) return type;
            type = Class.forName(name, initialize, loader);
            if (initialize) {
                if (initialized == null) initialized = new HashMap<String, Class<?>>();
                initialized.put(name, type);
            } else {
                if (loaded == null) loaded = new HashMap<String, Class<?>>();
                loaded.put(name, type);
            }
            return type;
        }

        Method[] declaredMethods(Class<?> type) {
            Method[] table = methods == null ? null : methods.get(type);
            if (table == null) {
                table = type.getDeclaredMethods();
                if (methods == null) methods = new HashMap<Class<?>, Method[]>();
                methods.put(type, table);
            }
            return table;
        }

        /** Count successful lookups only. A miss never creates or selects an index candidate. */
        void matched(Method[] table) {
            if (links != null || table.length < MIN_INDEXED_METHODS || table.length > MAX_INDEXED_METHODS) return;
            if (frequentMethods != table) {
                frequentMethods = table;
                successfulLookups = 1;
            } else if (successfulLookups < HITS_BEFORE_INDEX) {
                successfulLookups++;
            }
        }

        /**
         * Build only on a subsequent lookup of a repeatedly successful table. Bucket heads and
         * next links share one array. One-based positions use zero as the end marker. Reverse
         * construction preserves the original reflection order within every collision chain.
         */
        int[] index(Method[] table) {
            if (frequentMethods != table || successfulLookups < HITS_BEFORE_INDEX) return null;
            if (links == null) {
                int n = table.length;
                int[] built = new int[n * 2];
                for (int i = n - 1; i >= 0; i--) {
                    int bucket = bucket(table[i].getName(), n);
                    built[n + i] = built[bucket];
                    built[bucket] = i + 1;
                }
                links = built;
            }
            return links;
        }

        static int bucket(String name, int count) {
            int hash = name.hashCode();
            return ((hash ^ (hash >>> 16)) & Integer.MAX_VALUE) % count;
        }

        Constructor<?>[] declaredConstructors(Class<?> type) {
            Constructor<?>[] table = constructors == null ? null : constructors.get(type);
            if (table == null) {
                table = type.getDeclaredConstructors();
                if (constructors == null) constructors = new HashMap<Class<?>, Constructor<?>[]>();
                constructors.put(type, table);
            }
            return table;
        }

        @Override
        public void close() {
            closed = true;
            loaded = null;
            initialized = null;
            methods = null;
            frequentMethods = null;
            successfulLookups = 0;
            links = null;
            constructors = null;
        }
    }

    private static List<Executable> resolve(TargetSpec.DescriptorTarget descriptor, ClassLoader loader, MemberBatch batch)
            throws BackendInstallException {
        Objects.requireNonNull(descriptor, "descriptor");
        Class<?> type;
        try {
            type = batch == null
                    ? Class.forName(descriptor.className(), descriptor.initialize(), loader)
                    : batch.load(descriptor.className(), descriptor.initialize());
        } catch (ClassNotFoundException missing) {
            return Collections.emptyList();
        } catch (LinkageError error) {
            throw new BackendInstallException("cannot load " + descriptor.className() + ": " + error, error);
        }

        List<Executable> matches = new ArrayList<Executable>();
        try {
            if (descriptor.kind() == TargetKind.CONSTRUCTOR) {
                Constructor<?>[] declared = batch == null ? type.getDeclaredConstructors() : batch.declaredConstructors(type);
                for (Constructor<?> constructor : declared) {
                    if (parametersMatch(constructor, descriptor)
                            && typeNameMatches(void.class, descriptor.returnTypeName())) {
                        matches.add(constructor);
                    }
                }
            } else {
                Method[] declared = batch == null ? type.getDeclaredMethods() : batch.declaredMethods(type);
                int[] links = batch == null ? null : batch.index(declared);
                if (links == null) {
                    // Keep the ordinary scan independent of index traversal, including all misses.
                    for (Method method : declared) {
                        if (methodMatches(method, descriptor)) matches.add(method);
                    }
                } else {
                    int n = declared.length;
                    int first = links[MemberBatch.bucket(descriptor.memberName(), n)] - 1;
                    for (int i = first; i >= 0; i = links[n + i] - 1) {
                        Method method = declared[i];
                        if (methodMatches(method, descriptor)) matches.add(method);
                    }
                }
                if (batch != null && !matches.isEmpty()) batch.matched(declared);
            }
        } catch (SecurityException error) {
            throw new BackendInstallException("cannot inspect " + descriptor.className() + ": " + error, error);
        } catch (LinkageError error) {
            throw new BackendInstallException("cannot inspect " + descriptor.className() + ": " + error, error);
        }

        return sortedBySignature(withoutRedundantSynthetic(matches, descriptor));
    }

    /**
     * Stable signature order. Each key is built once per candidate instead of twice per comparison,
     * and zero or one candidate needs no key at all; the resulting order is unchanged.
     */
    static List<Executable> sortedBySignature(List<Executable> matches) {
        int count = matches.size();
        if (count < 2) {
            return matches;
        }
        final String[] keys = new String[count];
        Integer[] order = new Integer[count];
        for (int i = 0; i < count; i++) {
            keys[i] = signatureKey(matches.get(i));
            order[i] = i;
        }
        // Arrays.sort on objects is a stable merge sort, like Collections.sort before.
        java.util.Arrays.sort(order, new Comparator<Integer>() {
            @Override
            public int compare(Integer left, Integer right) {
                return keys[left].compareTo(keys[right]);
            }
        });
        List<Executable> sorted = new ArrayList<Executable>(count);
        for (Integer index : order) {
            sorted.add(matches.get(index));
        }
        return sorted;
    }

    /** A class may have only synthetic constructors, for example a lambda desugared by D8: keep those. */
    private static List<Executable> withoutRedundantSynthetic(List<Executable> matches,
                                                              TargetSpec.DescriptorTarget descriptor) {
        if (descriptor.kind() != TargetKind.CONSTRUCTOR || descriptor.parameterTypeNames() != null) return matches;
        List<Executable> declared = new ArrayList<Executable>(matches.size());
        for (Executable constructor : matches) {
            if (!constructor.isSynthetic()) declared.add(constructor);
        }
        return declared.isEmpty() ? matches : declared;
    }

    /** Both traversal strategies apply exactly the same filters in the same order. */
    private static boolean methodMatches(Method method, TargetSpec.DescriptorTarget descriptor) {
        return !method.isBridge() && !method.isSynthetic()
                && method.getName().equals(descriptor.memberName())
                && parametersMatch(method, descriptor) && returnMatches(method, descriptor);
    }

    private static boolean parametersMatch(Executable executable, TargetSpec.DescriptorTarget descriptor) {
        List<String> expected = descriptor.parameterTypeNames();
        if (expected == null) {
            return true;
        }
        // The arity check needs no parameter array copy; only same-arity candidates pay for one.
        if (executable.getParameterCount() != expected.size()) {
            return false;
        }
        Class<?>[] actual = executable.getParameterTypes();
        if (actual.length != expected.size()) {
            return false;
        }
        for (int i = 0; i < actual.length; i++) {
            if (!typeNameMatches(actual[i], expected.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean returnMatches(Method method, TargetSpec.DescriptorTarget descriptor) {
        return descriptor.returnTypeName() == null || typeNameMatches(method.getReturnType(), descriptor.returnTypeName());
    }

    private static boolean typeNameMatches(Class<?> type, String expected) {
        if (expected == null) {
            return true;
        }
        return type.getName().equals(expected) || expected.equals(type.getCanonicalName());
    }

    private static String signatureKey(Executable executable) {
        StringBuilder key = new StringBuilder(executable.getName()).append('(');
        for (Class<?> parameter : executable.getParameterTypes()) {
            key.append(parameter.getName()).append(';');
        }
        key.append(')');
        if (executable instanceof Method) {
            key.append(((Method) executable).getReturnType().getName());
        }
        return key.toString();
    }
}
