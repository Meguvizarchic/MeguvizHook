// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.ref;

import io.github.jichuo1.meguviz.ref.api.evidence.ResolutionReceipt;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.List;

/** Optional Ref 1.2 calls, probed once without linking RawResolution on Ref 1.0. */
final class RefRuntimeAccess {
    private static final RawAccess RAW = RawAccess.probe();
    private static final MethodHandle CURRENT = currentProbe();
    private RefRuntimeAccess() { }

    static boolean rawAvailable() { return RAW != null; }

    static boolean isCurrent(CodeScope scope, ClassLoader loader, String identity, long epoch) {
        if (CURRENT == null) return scope.usesLoader(loader) && scope.codeEpoch() == epoch && identity.equals(scope.identity());
        try { return (boolean) CURRENT.invokeExact(scope, loader, identity, epoch); }
        catch (Throwable failure) { throw rethrow(failure); }
    }

    static Object resolveRaw(CodeScope scope, QuerySpec query) throws IllegalAccessException {
        try { return (Object) RAW.resolve.invokeExact(scope, query); }
        catch (Throwable failure) { throw rethrow(failure); }
    }

    static ResolutionStatus status(Object result) {
        try { return (ResolutionStatus) RAW.status.invokeExact(result); }
        catch (Throwable failure) { throw rethrow(failure); }
    }

    static ResolutionReceipt receipt(Object result) {
        try { return (ResolutionReceipt) RAW.receipt.invokeExact(result); }
        catch (Throwable failure) { throw rethrow(failure); }
    }

    @SuppressWarnings("unchecked")
    static List<Member> members(Object result) {
        try { return (List<Member>) RAW.members.invokeExact(result); }
        catch (Throwable failure) { throw rethrow(failure); }
    }

    private static MethodHandle currentProbe() {
        try {
            Method method = CodeScope.class.getMethod("isCurrent", ClassLoader.class, String.class, long.class);
            if (method.getReturnType() != boolean.class) return null;
            return MethodHandles.publicLookup().unreflect(method);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return null; }
    }

    private static final class RawAccess {
        final MethodHandle resolve, status, receipt, members;
        RawAccess(MethodHandle resolve, MethodHandle status, MethodHandle receipt, MethodHandle members) {
            this.resolve = resolve; this.status = status; this.receipt = receipt; this.members = members;
        }
        static RawAccess probe() {
            try {
                Method resolve = CodeScope.class.getMethod("resolveRaw", QuerySpec.class);
                Class<?> raw = resolve.getReturnType();
                if (!raw.getName().equals("io.github.jichuo1.meguviz.ref.scope.RawResolution")) return null;
                Method status = raw.getMethod("status"), receipt = raw.getMethod("receipt"), members = raw.getMethod("members");
                if (status.getReturnType() != ResolutionStatus.class || receipt.getReturnType() != ResolutionReceipt.class
                        || members.getReturnType() != List.class) return null;
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                return new RawAccess(
                        lookup.unreflect(resolve).asType(MethodType.methodType(Object.class, CodeScope.class, QuerySpec.class)),
                        lookup.unreflect(status).asType(MethodType.methodType(ResolutionStatus.class, Object.class)),
                        lookup.unreflect(receipt).asType(MethodType.methodType(ResolutionReceipt.class, Object.class)),
                        lookup.unreflect(members).asType(MethodType.methodType(List.class, Object.class)));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return null; }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException rethrow(Throwable failure) throws T { throw (T) failure; }
}
