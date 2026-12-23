// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core;

import io.github.jichuo1.meguviz.hook.api.AfterCallback;
import io.github.jichuo1.meguviz.hook.api.BeforeCallback;
import io.github.jichuo1.meguviz.hook.api.CallOutcome;
import io.github.jichuo1.meguviz.hook.api.HookContractException;
import io.github.jichuo1.meguviz.hook.api.ParameterAccess;
import io.github.jichuo1.meguviz.hook.core.spi.BackendInvocation;
import io.github.jichuo1.meguviz.hook.core.spi.ChainAccessor;

/**
 * Hot-path state machine for one bound plan. It only reads the frozen plan and executes business
 * callbacks plus the required type/lifetime checks: no declaration re-parsing, no manager
 * discovery, no disk or network access, no service connection, no JNI and no IPC added by this SDK.
 *
 * <p>Default policy is PROPAGATE (CONTRACT-001 §3):
 * <ul>
 *   <li>before failure: downstream runs 0 times, after callbacks do not run, the failure propagates;</li>
 *   <li>explicit early outcome: downstream runs 0 times, after callbacks still observe the outcome;</li>
 *   <li>downstream failure: after callbacks observe the original throwable, which is kept unless
 *       explicitly replaced;</li>
 *   <li>after failure after a successful downstream: the after failure propagates, the original is
 *       not executed again;</li>
 *   <li>after failure while the downstream already failed: the original throwable is restored and
 *       the after failure goes to bounded diagnostics;</li>
 *   <li>around failure after proceed: the around failure propagates and proceed count never grows.</li>
 * </ul>
 * Fatal VM errors are rethrown immediately in every stage and are never routed to diagnostics.
 */
final class Dispatcher {
    private Dispatcher() {
    }

    static DispatchResult dispatch(BoundPlan plan, BackendInvocation backend, DiagnosticsSink diagnostics) {
        InvocationFrame frame = new InvocationFrame(plan, backend);
        try {
            return DispatchResult.returned(run(plan, frame, diagnostics));
        } catch (Throwable failure) {
            // run() throws only the THREW outcome or a fatal VM event.
            if (TypeChecks.isFatal(failure)) throw TypeChecks.fatal(failure);
            return DispatchResult.threw(failure);
        } finally {
            frame.invalidate();
        }
    }

    /**
     * Same state machine as {@link #dispatch}, for the direct transport: returns the RETURNED value or
     * throws the very throwable {@code dispatch} would report as THREW. Fatal VM events and failures
     * while creating the frame propagate exactly as they do from {@code dispatch}.
     */
    static Object dispatchValue(BoundPlan plan, BackendInvocation backend, DiagnosticsSink diagnostics) throws Throwable {
        return runValue(plan, new InvocationFrame(plan, backend), diagnostics);
    }

    /** {@link #dispatchValue} for the flyweight transport: the frame reads the chain directly. */
    static <C> Object dispatchValue(BoundPlan plan, ChainAccessor<C> accessor, C chain, DiagnosticsSink diagnostics)
            throws Throwable {
        return runValue(plan, new InvocationFrame(plan, accessor, chain), diagnostics);
    }

    private static Object runValue(BoundPlan plan, InvocationFrame frame, DiagnosticsSink diagnostics) throws Throwable {
        // Catch locally and rethrow after invalidation instead of try/finally: same order and
        // identity, but a compiler can keep the frame method-local (HotSpot then scalar-replaces it).
        Object value;
        Throwable thrown;
        try {
            value = run(plan, frame, diagnostics);
            thrown = null;
        } catch (Throwable failure) {
            value = null;
            thrown = failure;
        }
        frame.invalidate();
        if (thrown != null) throw thrown;
        return value;
    }

    /**
     * Returns the RETURNED value or throws the THREW throwable; fatal VM events are thrown as well.
     * Nothing else escapes: callback, downstream and diagnostics failures are all classified here.
     */
    private static Object run(BoundPlan plan, InvocationFrame frame, DiagnosticsSink diagnostics) throws Throwable {
        if (plan.access() == ParameterAccess.AROUND) {
            return runAround(plan, frame);
        }
        BeforeCallback single = plan.singleBeforeOnly();
        if (single != null) {
            return runSingleBefore(single, frame);
        }
        return runBeforeAfter(plan, frame, diagnostics);
    }

    /** Selected once by the registration when binding a sole after-only plan. */
    static DispatchResult dispatchSingleAfter(BoundPlan plan, AfterCallback callback,
                                               BackendInvocation backend, DiagnosticsSink diagnostics) {
        InvocationFrame frame = new InvocationFrame(plan, backend);
        try {
            return dispatchSingleAfter(plan, callback, frame, diagnostics).dispatchResult();
        } finally {
            frame.invalidate();
        }
    }

    static Object dispatchSingleAfterValue(BoundPlan plan, AfterCallback callback,
                                           BackendInvocation backend, DiagnosticsSink diagnostics) throws Throwable {
        return singleAfterValue(plan, callback, new InvocationFrame(plan, backend), diagnostics);
    }

    static <C> Object dispatchSingleAfterValue(BoundPlan plan, AfterCallback callback, ChainAccessor<C> accessor,
                                               C chain, DiagnosticsSink diagnostics) throws Throwable {
        return singleAfterValue(plan, callback, new InvocationFrame(plan, accessor, chain), diagnostics);
    }

    private static Object singleAfterValue(BoundPlan plan, AfterCallback callback, InvocationFrame frame,
                                           DiagnosticsSink diagnostics) throws Throwable {
        InvocationFrame.ResultSlot slot;
        try {
            slot = dispatchSingleAfter(plan, callback, frame, diagnostics);
        } catch (Throwable fatal) {
            // Only fatal VM events escape the single-after state machine.
            frame.invalidate();
            throw fatal;
        }
        frame.invalidate();
        return slot.dispatchValue();
    }

    /**
     * A sole after callback is the frame's only borrow. The result slot remains a distinct object
     * but can use the frame lifetime directly, eliminating two per-callback wrappers. Expire both
     * before handling failure or calling diagnostics, just as the ordinary borrowed view does.
     */
    private static InvocationFrame.ResultSlot dispatchSingleAfter(BoundPlan plan, AfterCallback callback,
                                                       InvocationFrame frame, DiagnosticsSink diagnostics) {
        InvocationFrame.ResultSlot slot = frame.resultSlot();
        Throwable originalFailure = null;
        try {
            slot.initReturned(frame.proceedDownstream());
        } catch (Throwable failure) {
            if (TypeChecks.isFatal(failure)) throw TypeChecks.fatal(failure);
            originalFailure = failure;
            slot.initThrown(failure);
        }
        try {
            try {
                callback.after(frame, slot);
            } finally {
                frame.invalidate();
            }
            frame.rethrowObservedFatal();
        } catch (Throwable failure) {
            frame.rethrowObservedFatal();
            if (TypeChecks.isFatal(failure)) throw TypeChecks.fatal(failure);
            if (originalFailure == null) {
                slot.initThrown(failure);
            } else {
                try {
                    diagnostics.record(new DiagnosticsSink.Event(
                            DiagnosticsSink.Event.Kind.AFTER_CALLBACK_FAILED_WHILE_ORIGINAL_FAILED,
                            plan.id(), plan.generation(), failure, "after callback failed; original throwable kept"));
                } catch (Throwable diagnosticFailure) {
                    if (TypeChecks.isFatal(diagnosticFailure)) throw TypeChecks.fatal(diagnosticFailure);
                }
                slot.restoreOriginal(originalFailure);
            }
        }
        return slot;
    }

    /**
     * With exactly one before callback, the per-invocation frame is itself its only borrow. Expire
     * it before downstream code runs, so a retained callback reference cannot be used by the
     * original method or by synchronous reentry. Internal dispatch state remains accessible only
     * through package-private methods that do not expose the expired invocation to consumers.
     */
    private static Object runSingleBefore(BeforeCallback callback, InvocationFrame frame) throws Throwable {
        try {
            callback.before(frame);
            frame.rethrowObservedFatal();
        } catch (Throwable failure) {
            frame.rethrowObservedFatal();
            if (TypeChecks.isFatal(failure)) {
                throw TypeChecks.fatal(failure);
            }
            throw failure;
        } finally {
            frame.invalidate();
        }
        if (frame.hasEarlyOutcomeForDispatch()) return frame.earlyOutcome();
        // A downstream throwable, fatal or not, propagates with its identity.
        return frame.proceedDownstream();
    }

    private static Object runBeforeAfter(BoundPlan plan, InvocationFrame frame, DiagnosticsSink diagnostics)
            throws Throwable {
        // The plan freezes callbacks into arrays at bind time, so indexed iteration preserves the
        // same order and early-stop semantics without a List or Iterator per call.
        BeforeCallback[] befores = plan.befores();
        for (int i = 0; i < befores.length; i++) {
            BeforeCallback callback = befores[i];
            try {
                InvocationFrame.BorrowedInvocation borrowed = frame.borrow();
                try {
                    callback.before(borrowed);
                } finally {
                    borrowed.invalidate();
                }
                frame.rethrowObservedFatal();
            } catch (Throwable failure) {
                frame.rethrowObservedFatal();
                if (TypeChecks.isFatal(failure)) {
                    throw TypeChecks.fatal(failure);
                }
                // Original not started: it must stay at zero executions.
                throw failure;
            }
            if (frame.hasEarlyOutcomeForDispatch()) {
                break;
            }
        }

        AfterCallback[] afters = plan.afters();
        if (afters.length == 0) {
            if (frame.hasEarlyOutcomeForDispatch()) return frame.earlyOutcome();
            return frame.proceedDownstream();
        }

        InvocationFrame.ResultSlot slot = frame.resultSlot();
        Throwable originalFailure = null;
        if (frame.hasEarlyOutcomeForDispatch()) {
            frame.initializeEarlyResult(slot);
        } else {
            try {
                slot.initReturned(frame.proceedDownstream());
            } catch (Throwable failure) {
                if (TypeChecks.isFatal(failure)) {
                    throw TypeChecks.fatal(failure);
                }
                originalFailure = failure;
                slot.initThrown(failure);
            }
        }

        Throwable firstAfterFailure = null;
        for (int i = afters.length - 1; i >= 0; i--) {
            try {
                InvocationFrame.AfterBorrow borrowed = frame.borrowAfter();
                try {
                    afters[i].after(borrowed, borrowed);
                } finally {
                    borrowed.invalidate();
                }
                frame.rethrowObservedFatal();
            } catch (Throwable failure) {
                frame.rethrowObservedFatal();
                if (TypeChecks.isFatal(failure)) {
                    throw TypeChecks.fatal(failure);
                }
                if (firstAfterFailure == null) {
                    firstAfterFailure = failure;
                }
                if (originalFailure != null) {
                    // Both failed: the original throwable wins, the callback failure is diagnostic only.
                    try {
                        diagnostics.record(new DiagnosticsSink.Event(
                                DiagnosticsSink.Event.Kind.AFTER_CALLBACK_FAILED_WHILE_ORIGINAL_FAILED,
                                plan.id(), plan.generation(), failure, "after callback failed; original throwable kept"));
                    } catch (Throwable diagnosticFailure) {
                        if (TypeChecks.isFatal(diagnosticFailure)) {
                            throw TypeChecks.fatal(diagnosticFailure);
                        }
                        // A failing diagnostics sink must not replace the original failure.
                    }
                }
            }
            if (firstAfterFailure != null) {
                // Continue the remaining after callbacks, but do not let later slot writes erase a
                // failure already fixed by the contract. The original exception has precedence.
                if (originalFailure != null) {
                    slot.restoreOriginal(originalFailure);
                } else {
                    slot.initThrown(firstAfterFailure);
                }
            }
        }
        return slot.dispatchValue();
    }

    private static Object runAround(BoundPlan plan, InvocationFrame frame) throws Throwable {
        try {
            try {
                // An around plan has exactly one callback, so its invocation frame itself is the
                // sole borrow. The frame stays valid during proceed(), including reentry, and is
                // expired at callback exit before any result processing or error handling.
                plan.aroundCallback().around(frame);
            } finally {
                frame.invalidate();
            }
            frame.rethrowObservedFatal();
        } catch (Throwable failure) {
            frame.rethrowObservedFatal();
            if (TypeChecks.isFatal(failure)) {
                throw TypeChecks.fatal(failure);
            }
            // Even after a successful proceed the original is never replayed.
            throw failure;
        }
        if (frame.hasEarlyOutcomeForDispatch()) {
            return frame.earlyOutcome();
        }
        CallOutcome.State state = frame.proceedStateForDispatch();
        if (state == CallOutcome.State.RETURNED) {
            return frame.proceedOutcome().value();
        }
        if (state == CallOutcome.State.THREW) {
            throw frame.proceedOutcome().throwable();
        }
        throw new HookContractException(
                "around callback of " + plan.id() + " returned without proceed() or an explicit outcome;"
                        + " the original was not executed implicitly");
    }
}
