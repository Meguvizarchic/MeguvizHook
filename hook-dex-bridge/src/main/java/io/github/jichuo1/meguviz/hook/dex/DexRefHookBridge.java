// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dex;

import io.github.jichuo1.dexmeguviz.NativeEngine;
import io.github.jichuo1.dexmeguviz.MethodBatchQuery;
import io.github.jichuo1.meguviz.hook.api.HookSpec;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.descriptor.TypeDescriptor;
import io.github.jichuo1.meguviz.ref.api.evidence.ResolutionReceipt;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import io.github.jichuo1.meguviz.ref.scope.RawResolution;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Optional fixed-result adapter: copied Dex candidates, Ref exact binding, then an explicit
 * known-Member HookSpec. Binding-only entries accept copied results; queryAndBindBatch explicitly
 * composes the existing native batch query with binding. This adapter never installs a Hook. A bound
 * runtime declaration does not authenticate the scanned bytes, establish uniqueness, or prove
 * that the loader has not changed. The caller owns selection, freshness and installation.
 */
public final class DexRefHookBridge {
    private static final long DEFAULT_CACHE_BYTES = 1L << 20;
    private static final long DEFAULT_CACHE_WORK = 1000000L;
    private static final List<CandidateBinding> NO_CANDIDATES =
            Collections.unmodifiableList(Collections.emptyList());
    private DexRefHookBridge() { }

    /** Origin is deliberately independent of whether the descriptor binds successfully. */
    public enum Origin { UNVERIFIED }

    public enum Status {
        BOUND, INVALID_DESCRIPTOR, UNSUPPORTED_MEMBER, REF_UNRESOLVED,
        ACCESS_DENIED, DECLARATION_MISMATCH, INVOCATION_MISMATCH
    }

    /** One source occurrence is retained even when several occurrences bind the same Method. */
    public static final class CandidateBinding {
        private final NativeEngine.MethodCandidate candidate;
        private final Status status;
        private final Method method;
        private final ResolutionReceipt receipt;
        private final String failureType;

        private CandidateBinding(NativeEngine.MethodCandidate candidate, Status status, Method method,
                                 ResolutionReceipt receipt, String failureType) {
            this.candidate = candidate;
            this.status = status;
            this.method = method;
            this.receipt = receipt;
            this.failureType = failureType;
        }

        public NativeEngine.MethodCandidate candidate() { return candidate; }
        public Status status() { return status; }
        public Origin origin() { return Origin.UNVERIFIED; }
        /** Null unless status is BOUND; the Method is an explicit ownership escape from Ref. */
        public Method method() { return method; }
        /** Ref's runtime lookup evidence, not a Dex source-origin attestation. May be null. */
        public ResolutionReceipt refReceipt() { return receipt; }
        /** Failure class only; this adapter does not retain or log an arbitrary exception graph. */
        public String failureType() { return failureType; }

        /**
         * Explicit caller selection. This is not a verified-unique or current-source permit.
         * The returned builder retains the Method; Ref scope closure cannot revoke it.
         */
        public HookSpec.Builder hook(String logicalId, String owner) {
            if (status != Status.BOUND) throw new IllegalStateException("candidate is not bound: " + status);
            return HookSpec.forMember(logicalId, owner, method);
        }
    }

    public static final class QueryBindings {
        private final NativeEngine.QueryResult query;
        private final List<CandidateBinding> candidates;

        private QueryBindings(NativeEngine.QueryResult query, List<CandidateBinding> candidates) {
            this.query = query;
            this.candidates = candidates.isEmpty() ? NO_CANDIDATES : Collections.unmodifiableList(candidates);
        }

        /** Original execution/coverage/decision/reason/unknownRows/queryId/snapshotId are preserved. */
        public NativeEngine.QueryResult query() { return query; }
        /** Empty when native execution was not DMG_OK; provisional rows are never bound. */
        public List<CandidateBinding> candidates() { return candidates; }
        public boolean executionAccepted() { return query.executionStatus == 0; }
    }

    public static final class Batch {
        private final List<QueryBindings> queries;
        private final int refResolutions;
        private final int reusedDescriptors;
        private final Map<String, Long> diagnostics;

        private Batch(List<QueryBindings> queries, int refResolutions, int reusedDescriptors,
                      Map<String, Long> diagnostics) {
            this.queries = Collections.unmodifiableList(queries);
            this.refResolutions = refResolutions;
            this.reusedDescriptors = reusedDescriptors;
            this.diagnostics = diagnostics;
        }

        public List<QueryBindings> queries() { return queries; }
        /** Exact Ref calls in this batch; not a count of native scans or physical reflection reads. */
        public int refResolutions() { return refResolutions; }
        /** Repeated descriptors sharing a Ref outcome in this batch; source rows remain separate. */
        public int reusedDescriptors() { return reusedDescriptors; }
        /** Ref snapshot before this adapter closed its owned scope. */
        public Map<String, Long> refDiagnostics() { return diagnostics; }
    }

    /** Copied native query results and their ordered Ref bindings; no Snapshot ownership escapes. */
    public static final class QueryBatch {
        private final MethodBatchQuery.Result nativeResult;
        private final Batch bindings;

        private QueryBatch(MethodBatchQuery.Result nativeResult, Batch bindings) {
            this.nativeResult = nativeResult;
            this.bindings = bindings;
        }

        /** Native per-query status, coverage, decision and batch cache counters, unchanged. */
        public MethodBatchQuery.Result nativeResult() { return nativeResult; }
        public Batch bindings() { return bindings; }
    }

    /**
     * One existing Dex batch-query JNI entry followed by one Ref scope. Borrows the Snapshot and
     * rules; neither is closed or retained by the bridge. Caller keeps the rule array and its bytes
     * unchanged until return. The default native fact-cache budget is 1 MiB and 1,000,000 work units;
     * these are cache limits, not a bound on total query work or memory. Individual query limits
     * remain in the native query language. Run this synchronous operation off the Android UI thread.
     *
     * <p>Native querying holds only the SDK's own Snapshot monitor. Ref binding happens after that
     * monitor is released and uses copied Java results. A native indexed Failure propagates without
     * retry or Ref binding. The candidate budget is checked after the native query returns, before
     * any Ref binding. Partial coverage and origin remain unchanged; this is not a decision permit,
     * an epoch check or automatic Hook installation.</p>
     */
    public static QueryBatch queryAndBindBatch(NativeEngine.Snapshot snapshot, byte[][] rules,
                                               ClassLoader loader, int maxCandidates) {
        return queryAndBindBatch(snapshot, rules, loader, maxCandidates, DEFAULT_CACHE_BYTES, DEFAULT_CACHE_WORK);
    }

    /** Same borrowed fixed-result pipeline for an explicit multi-source Snapshot. */
    public static QueryBatch queryAndBindBatch(NativeEngine.SourceSetSnapshot snapshot, byte[][] rules,
                                               ClassLoader loader, int maxCandidates) {
        return queryAndBindBatch(snapshot, rules, loader, maxCandidates, DEFAULT_CACHE_BYTES, DEFAULT_CACHE_WORK);
    }

    /** Explicit native cache budgets; zero disables the corresponding optional cache work. */
    public static QueryBatch queryAndBindBatch(NativeEngine.Snapshot snapshot, byte[][] rules,
                                               ClassLoader loader, int maxCandidates,
                                               long cacheBytes, long maxCacheWork) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(rules, "rules");
        checkCandidateLimit(maxCandidates);
        return bindNativeBatch(MethodBatchQuery.execute(snapshot, rules, cacheBytes, maxCacheWork), loader, maxCandidates);
    }

    /** Explicit cache budgets for a borrowed multi-source Snapshot; no fallback or retry. */
    public static QueryBatch queryAndBindBatch(NativeEngine.SourceSetSnapshot snapshot, byte[][] rules,
                                               ClassLoader loader, int maxCandidates,
                                               long cacheBytes, long maxCacheWork) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(rules, "rules");
        checkCandidateLimit(maxCandidates);
        return bindNativeBatch(MethodBatchQuery.execute(snapshot, rules, cacheBytes, maxCacheWork), loader, maxCandidates);
    }

    private static QueryBatch bindNativeBatch(MethodBatchQuery.Result nativeResult, ClassLoader loader, int maxCandidates) {
        int size = nativeResult.size();
        checkQueryCount(size);
        List<NativeEngine.QueryResult> queries = new ArrayList<>(size);
        for (int i = 0; i < size; i++) queries.add(nativeResult.get(i));
        return new QueryBatch(nativeResult, bindSnapshot(queries, loader, maxCandidates));
    }

    /** Convenience for one already copied native query result. */
    public static QueryBindings bind(NativeEngine.QueryResult query, ClassLoader loader, int maxCandidates) {
        checkCandidateLimit(maxCandidates);
        return bindSnapshot(Collections.singletonList(query), loader, maxCandidates).queries().get(0);
    }

    /**
     * Binds at most maxCandidates source rows using one owned Ref scope. The complete budget is
     * checked before loading a class. maxCandidates must be 1..4096; the input list is copied.
     * No native snapshot, worker, thread, service or backend is opened. All results are copied
     * Java values/Method references; no borrowed native storage is retained. Loading may execute
     * custom ClassLoader code, but Ref does not actively request target class initialization.
     *
     * <p>Only DMG_OK (ABI v1 value 0) is processed. Partial source coverage and undetermined
     * decisions stay partial/undetermined; a returned BOUND candidate is never a unique proof.
     * Failed Ref resolutions are shared only inside this call, with the same loader and policy.
     * Close/epoch changes of a different environment are not observed by this adapter.</p>
     */
    public static Batch bindBatch(List<NativeEngine.QueryResult> results, ClassLoader loader, int maxCandidates) {
        Objects.requireNonNull(results, "results");
        checkCandidateLimit(maxCandidates);
        checkQueryCount(results.size());
        return bindSnapshot(new ArrayList<>(results), loader, maxCandidates);
    }

    // The public list has been snapshotted, or the bridge owns the list.
    private static Batch bindSnapshot(List<NativeEngine.QueryResult> input, ClassLoader loader, int maxCandidates) {
        long count = 0;
        for (NativeEngine.QueryResult result : input) {
            Objects.requireNonNull(result, "query result");
            count += result.candidateCount();
            if (count > maxCandidates) throw new IllegalArgumentException("candidate budget exceeded before binding");
        }
        List<QueryBindings> output = input.isEmpty()
                ? Collections.emptyList() : new ArrayList<>(input.size());
        Map<MemberDescriptor, Outcome> outcomes = new LinkedHashMap<>();
        // Keep the last valid input spelling across queries. The map still handles non-adjacent duplicates.
        String lastOwner = null, lastName = null, lastPrototype = null;
        Outcome lastOutcome = null;
        int resolutions = 0;
        int reused = 0;
        try (CodeScope scope = CodeScope.open(loader)) {
            for (NativeEngine.QueryResult query : input) {
                int candidateCount = query.executionStatus == 0 ? query.candidateCount() : 0;
                List<CandidateBinding> bindings = candidateCount == 0
                        ? NO_CANDIDATES : new ArrayList<>(candidateCount);
                for (int i = 0; i < candidateCount; i++) {
                    NativeEngine.MethodCandidate candidate = query.candidate(i);
                    if (candidate.name != null && candidate.name.startsWith("<")) {
                        bindings.add(new CandidateBinding(candidate, Status.UNSUPPORTED_MEMBER, null, null, null));
                        continue;
                    }
                    Outcome outcome;
                    if (lastOutcome != null && lastOwner.equals(candidate.owner) && lastName.equals(candidate.name)
                            && lastPrototype.equals(candidate.prototype)) {
                        outcome = lastOutcome;
                        reused++;
                    } else {
                        final MemberDescriptor descriptor;
                        try {
                            descriptor = descriptor(candidate);
                        } catch (IllegalArgumentException | NullPointerException invalid) {
                            bindings.add(new CandidateBinding(candidate, Status.INVALID_DESCRIPTOR, null, null,
                                    invalid.getClass().getName()));
                            continue;
                        }
                        // Save only validated strings, never the source row or its per-occurrence access flags.
                        lastOwner = candidate.owner;
                        lastName = candidate.name;
                        lastPrototype = candidate.prototype;
                        outcome = outcomes.get(descriptor);
                        if (outcome == null) {
                            outcome = resolve(scope, descriptor);
                            outcomes.put(descriptor, outcome);
                            resolutions++;
                        } else {
                            reused++;
                        }
                        lastOutcome = outcome;
                    }
                    Method method = outcome.method;
                    Status status = outcome.status;
                    if (method != null && Modifier.isStatic(method.getModifiers()) != ((candidate.accessFlags & 8L) != 0)) {
                        status = Status.INVOCATION_MISMATCH;
                        method = null;
                    }
                    bindings.add(new CandidateBinding(candidate, status, method, outcome.receipt, outcome.failureType));
                }
                output.add(new QueryBindings(query, bindings));
            }
            return new Batch(output, resolutions, reused, scope.diagnostics());
        }
    }

    private static void checkQueryCount(int size) {
        if (size > 4096) throw new IllegalArgumentException("too many query results");
    }

    private static void checkCandidateLimit(int maxCandidates) {
        if (maxCandidates < 1 || maxCandidates > 4096) throw new IllegalArgumentException("maxCandidates must be 1..4096");
    }

    private static final class Outcome {
        final Status status;
        final Method method;
        final ResolutionReceipt receipt;
        final String failureType;
        Outcome(Status status, Method method, ResolutionReceipt receipt, String failureType) {
            this.status = status; this.method = method; this.receipt = receipt; this.failureType = failureType;
        }
    }

    private static Outcome resolve(CodeScope scope, MemberDescriptor descriptor) {
        final RawResolution raw;
        try {
            raw = scope.resolveRaw(QuerySpec.exact(descriptor));
        } catch (IllegalAccessException denied) {
            return new Outcome(Status.ACCESS_DENIED, null, null, denied.getClass().getName());
        }
        if (raw.status() != ResolutionStatus.RESOLVED || raw.members().size() != 1) {
            return new Outcome(Status.REF_UNRESOLVED, null, raw.receipt(), null);
        }
        if (!(raw.members().get(0) instanceof Method)) {
            return new Outcome(Status.DECLARATION_MISMATCH, null, raw.receipt(), null);
        }
        Method method = (Method) raw.members().get(0);
        if (!descriptor.equals(MemberDescriptor.from(method))) {
            return new Outcome(Status.DECLARATION_MISMATCH, null, raw.receipt(), null);
        }
        return new Outcome(Status.BOUND, method, raw.receipt(), null);
    }

    /** Splits a DEX prototype; Ref validates every resulting JVM type and owner. */
    private static MemberDescriptor descriptor(NativeEngine.MethodCandidate candidate) {
        String owner = Objects.requireNonNull(candidate.owner, "owner");
        TypeDescriptor.of(owner);
        if (!owner.startsWith("L") || !owner.endsWith(";")) throw new IllegalArgumentException("class owner required");
        String proto = Objects.requireNonNull(candidate.prototype, "prototype");
        if (proto.length() < 3 || proto.length() > 65535 || proto.charAt(0) != '(') {
            throw new IllegalArgumentException("method prototype required");
        }
        List<String> parameters = new ArrayList<>();
        int at = 1;
        while (at < proto.length() && proto.charAt(at) != ')') {
            int end = typeEnd(proto, at);
            String type = proto.substring(at, end);
            if (TypeDescriptor.of(type).isVoid()) throw new IllegalArgumentException("void parameter");
            if (parameters.size() == 255) throw new IllegalArgumentException("parameter limit");
            parameters.add(type);
            at = end;
        }
        if (at >= proto.length() || proto.charAt(at) != ')') throw new IllegalArgumentException("missing return type");
        String result = proto.substring(at + 1);
        TypeDescriptor.of(result);
        return MemberDescriptor.method(owner.substring(1, owner.length() - 1), candidate.name, result,
                parameters.toArray(new String[0]));
    }

    private static int typeEnd(String prototype, int start) {
        int at = start;
        while (at < prototype.length() && prototype.charAt(at) == '[') at++;
        if (at == prototype.length()) throw new IllegalArgumentException("incomplete type");
        if (prototype.charAt(at) == 'L') {
            int end = prototype.indexOf(';', at);
            if (end < 0) throw new IllegalArgumentException("incomplete reference type");
            return end + 1;
        }
        return at + 1;
    }
}
