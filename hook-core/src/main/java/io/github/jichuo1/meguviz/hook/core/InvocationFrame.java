// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core;

import io.github.jichuo1.meguviz.hook.api.AroundInvocation;
import io.github.jichuo1.meguviz.hook.api.CallOutcome;
import io.github.jichuo1.meguviz.hook.api.EntrySnapshotInvocation;
import io.github.jichuo1.meguviz.hook.api.HookContractException;
import io.github.jichuo1.meguviz.hook.api.HookId;
import io.github.jichuo1.meguviz.hook.api.InvocationResult;
import io.github.jichuo1.meguviz.hook.api.MutableArgsInvocation;
import io.github.jichuo1.meguviz.hook.api.ParameterAccess;
import io.github.jichuo1.meguviz.hook.core.spi.BackendInvocation;
import io.github.jichuo1.meguviz.hook.core.spi.ChainAccessor;

import java.lang.reflect.Executable;
import java.util.List;
import java.util.Objects;

/**
 * One frame per invocation, including every reentrant call. No mutable array is shared between
 * nested calls and no thread-local frame stack is reused, so recursion and synchronous reentry can
 * never overwrite each other's proceed state, arguments or snapshot.
 *
 * <p>The frame owns the shared state for the whole invocation. Each callback receives a distinct
 * borrowed view; invalidating that view never invalidates a later callback's view. Both the frame
 * and the view enforce the registered shape, so a callback cannot widen it by casting.
 *
 * <p>Backend access goes through one (accessor, chain) pair: the ordinary transport pairs
 * {@link InvocationAccessor} with the backend's {@link BackendInvocation}; the flyweight transport
 * pairs a backend's stateless {@link ChainAccessor} with the framework's own chain object, so no
 * per-call adapter exists. Lifetime, thread, shape and fatal rules do not depend on the transport.
 */
final class InvocationFrame implements AroundInvocation, EntrySnapshotInvocation, MutableArgsInvocation {
    private final BoundPlan plan;
    private final ChainAccessor<Object> accessor;
    private final Object chain;
    private final Thread owner;
    private boolean valid = true;

    private Object[] args;
    // The shapes are exclusive, so one field keeps the frame at its former size: the ENTRY_SNAPSHOT
    // copy (Object[]), or for READ_ARGS_VIEW on the ordinary transport the backend's view (List).
    // The flyweight READ_ARGS_VIEW reads slots through the accessor and leaves it null.
    private Object shapeState;

    // One frame exists per call, so states are bytes and the two outcomes share one reference. An
    // explicit early outcome always wins over the proceed outcome, so only the winner is stored: the
    // early value or throwable once earlyState is set, otherwise the completed proceed CallOutcome.
    private static final byte NOT_CALLED = 0;
    private static final byte RUNNING = 1;
    private static final byte RETURNED = 2;
    private static final byte THREW = 3;
    private byte proceedState;
    private byte earlyState;
    private Object outcome;
    private Throwable observedFatal;

    // After-stage result, initialized from the downstream or early outcome: the value for RETURNED,
    // the throwable for THREW. Kept apart from outcome so that an after callback which reaches the
    // early-outcome methods by casting cannot change the result. Until that stage the state is unused
    // and records a slot write instead, which keeps the frame at its former size.
    private static final byte SLOTS_WRITTEN = 4;
    private byte resultState;
    private Object result;

    /** Ordinary transport through the backend's per-call adapter. */
    InvocationFrame(BoundPlan plan, BackendInvocation backend) {
        this(plan, InvocationAccessor.INSTANCE, backend, backend);
    }

    /** Flyweight transport: the frame reads the framework chain through the backend's accessor. */
    <C> InvocationFrame(BoundPlan plan, ChainAccessor<C> accessor, C chain) {
        this(plan, accessor, chain, null);
    }

    @SuppressWarnings("unchecked")
    private InvocationFrame(BoundPlan plan, ChainAccessor<?> accessor, Object chain, BackendInvocation viewSource) {
        this.plan = plan;
        this.accessor = (ChainAccessor<Object>) accessor;
        this.chain = chain;
        this.owner = Thread.currentThread();
        ParameterAccess access = plan.access();
        if (access == ParameterAccess.READ_ARGS_VIEW) {
            // Only the explicitly read-only shape borrows the adapter's argument view. The flyweight
            // accessor needs no view object: it reads single slots on demand.
            if (viewSource != null) {
                List<?> view = viewSource.readOnlyArguments();
                // Message literals load only on failure: ART may resolve them at run time on every call.
                if (view == null) throw new NullPointerException("readOnlyArguments");
                this.shapeState = view;
            }
        } else if (access == ParameterAccess.READ_ARGS) {
            // The shape exists to read slots, so it materializes at entry: deferring would only add
            // a branch, and keeps the frame easier to scalar-replace for JITs that can.
            this.args = this.accessor.arguments(chain);
        } else if (access == ParameterAccess.ENTRY_SNAPSHOT) {
            // The snapshot is defined at entry, so this shape stays eager. Shallow slot copy: the
            // array is copied, the argument objects are shared.
            Object[] incoming = this.accessor.arguments(chain);
            this.args = incoming;
            this.shapeState = incoming.clone();
        }
        // MUTABLE_ARGS and AROUND obtain the backend array on first slot access (see slots());
        // NO_ARGS never does.
    }

    /** The backend argument array, obtained at most once per frame on the first slot access. */
    private Object[] slots() {
        Object[] current = args;
        return current != null ? current : materializeSlots();
    }

    private Object[] materializeSlots() {
        Object[] materialized;
        try {
            materialized = accessor.arguments(chain);
        } catch (Error failure) {
            // Runs inside a callback: a fatal VM event must stay fatal even if that callback
            // catches it. Ordinary failures surface to the callback that touched the slots.
            rejectFatal(failure);
            throw failure;
        }
        if (materialized == null) throw new NullPointerException("arguments");
        args = materialized;
        return materialized;
    }

    void invalidate() {
        valid = false;
        // Nothing reads the view or the snapshot once the frame is invalid; drop the references.
        shapeState = null;
    }

    /** Runs downstream once with the slots callbacks used, or the incoming ones (see argsForProceed). */
    Object proceedDownstream() throws Throwable {
        return accessor.proceed(chain, args);
    }

    /**
     * Same as {@link #proceedDownstream} when no callback can read the slots afterwards. Unwritten
     * slots still equal the incoming ones, so null keeps those: a framework may do extra work on
     * every call that supplies an array.
     */
    Object proceedDownstreamAsLastReader() throws Throwable {
        return accessor.proceed(chain, resultState == SLOTS_WRITTEN ? args : null);
    }

    private void check() {
        if (!valid) {
            throw new HookContractException("invocation is no longer valid: the callback already returned");
        }
        if (Thread.currentThread() != owner) {
            throw new HookContractException("borrowed invocation used from " + Thread.currentThread().getName()
                    + " instead of " + owner.getName());
        }
    }

    private void requireReadable() {
        check();
        if (plan.access() == ParameterAccess.NO_ARGS) {
            throw new HookContractException("registration " + plan.id() + " declared NO_ARGS; argument access requires another shape");
        }
    }

    private void requireMutable() {
        check();
        ParameterAccess access = plan.access();
        if (access != ParameterAccess.MUTABLE_ARGS && access != ParameterAccess.AROUND) {
            throw new HookContractException("registration " + plan.id() + " declared " + access + "; argument writes require MUTABLE_ARGS or AROUND");
        }
    }

    /**
     * The array callbacks read and wrote, so downstream and every stage observe the same slots. If
     * no MUTABLE_ARGS or AROUND callback touched the slots before downstream runs, null keeps the
     * incoming arguments (always for NO_ARGS and READ_ARGS_VIEW); a later slot access then obtains
     * them from the backend.
     */
    Object[] argsForProceed() {
        return args;
    }

    /** The explicit early outcome: returns the early result or throws the early throwable. */
    Object earlyOutcome() throws Throwable {
        if (earlyState == THREW) throw (Throwable) outcome;
        return outcome;
    }

    void initializeEarlyResult() {
        resultState = earlyState;
        result = outcome;
    }

    /** Internal access after the sole callback's borrowed frame has expired. */
    boolean hasEarlyOutcomeForDispatch() {
        return earlyState != NOT_CALLED;
    }

    /** The completed proceed outcome; only meaningful without an explicit early outcome. */
    CallOutcome proceedOutcome() {
        return (CallOutcome) outcome;
    }

    /** Internal outcome state after the only around callback's borrow has expired. */
    CallOutcome.State proceedStateForDispatch() {
        switch (proceedState) {
            case RUNNING: return CallOutcome.State.RUNNING;
            case RETURNED: return CallOutcome.State.RETURNED;
            case THREW: return CallOutcome.State.THREW;
            default: return CallOutcome.State.NOT_CALLED;
        }
    }

    void initReturned(Object value) {
        resultState = RETURNED;
        result = value;
    }

    void initThrown(Throwable failure) {
        resultState = THREW;
        result = failure;
    }

    /** Internal access to the after-stage result, also after every borrow has expired. */
    Object dispatchValue() throws Throwable {
        if (resultState == THREW) throw (Throwable) result;
        return result;
    }

    DispatchResult dispatchResult() {
        return resultState == THREW
                ? DispatchResult.threw((Throwable) result)
                : DispatchResult.returned(result);
    }

    private boolean resultReturned() {
        check();
        return resultState == RETURNED;
    }

    private boolean resultThrown() {
        check();
        return resultState == THREW;
    }

    private Object resultValue() {
        check();
        return resultState == RETURNED ? result : null;
    }

    private Throwable resultThrowable() {
        check();
        return resultState == THREW ? (Throwable) result : null;
    }

    private void replaceResult(Object value) {
        check();
        TypeChecks.checkResultValue(plan, value);
        initReturned(value);
    }

    private void replaceThrowable(Throwable throwable) {
        check();
        Objects.requireNonNull(throwable, "throwable");
        rejectFatal(throwable);
        initThrown(throwable);
    }

    BorrowedInvocation borrow() {
        check();
        return new BorrowedInvocation();
    }

    /** A distinct lease for one after callback that also serves as that callback's result view. */
    AfterBorrow borrowAfter() {
        // The dispatcher initializes the shared result before the first after callback.
        check();
        return new AfterBorrow(this);
    }

    ResultView resultView() {
        return new ResultView();
    }

    void rethrowObservedFatal() {
        if (observedFatal != null) {
            throw TypeChecks.fatal(observedFatal);
        }
    }

    private void rejectFatal(Throwable throwable) {
        if (TypeChecks.isFatal(throwable)) {
            if (observedFatal == null) {
                observedFatal = throwable;
            }
            throw TypeChecks.fatal(observedFatal);
        }
    }

    @Override
    public HookId id() {
        check();
        return plan.id();
    }

    @Override
    public long generation() {
        check();
        return plan.generation();
    }

    @Override
    public Executable target() {
        check();
        return plan.target();
    }

    @Override
    public Object thisObject() {
        check();
        return plan.isInstanceMethod() ? accessor.thisObject(chain) : null;
    }

    @Override
    public Object constructorReceiver() {
        check();
        return plan.isConstructor() ? accessor.thisObject(chain) : null;
    }

    @Override
    public ParameterAccess access() {
        check();
        return plan.access();
    }

    @Override
    public Thread ownerThread() {
        check();
        return owner;
    }

    @Override
    public int argumentCount() {
        requireReadable();
        return plan.parameterCount();
    }

    @Override
    public Object getArgument(int index) {
        requireReadable();
        if (plan.access() != ParameterAccess.READ_ARGS_VIEW) return slots()[index];
        Object view = shapeState;
        return view != null ? ((List<?>) view).get(index) : accessor.argument(chain, index);
    }

    @Override
    public Class<?> argumentType(int index) {
        requireReadable();
        return plan.parameterType(index);
    }

    @Override
    public Object getEntryArgument(int index) {
        requireReadable();
        if (plan.access() != ParameterAccess.ENTRY_SNAPSHOT) {
            throw new HookContractException("entry snapshot requires ParameterAccess.ENTRY_SNAPSHOT");
        }
        return ((Object[]) shapeState)[index];
    }

    @Override
    public Object[] entrySnapshot() {
        requireReadable();
        if (plan.access() != ParameterAccess.ENTRY_SNAPSHOT) {
            throw new HookContractException("entry snapshot requires ParameterAccess.ENTRY_SNAPSHOT");
        }
        return ((Object[]) shapeState).clone();
    }

    @Override
    public void setArgument(int index, Object value) {
        requireMutable();
        TypeChecks.checkArgumentValue(plan, index, value);
        slots()[index] = value;
        // Only before the after stage: from then on the field holds the result state.
        if (resultState == NOT_CALLED) resultState = SLOTS_WRITTEN;
    }

    @Override
    public void setEarlyResult(Object value) {
        check();
        TypeChecks.checkResultValue(plan, value);
        earlyState = RETURNED;
        outcome = value;
    }

    @Override
    public void setEarlyThrowable(Throwable throwable) {
        check();
        Objects.requireNonNull(throwable, "throwable");
        rejectFatal(throwable);
        earlyState = THREW;
        outcome = throwable;
    }

    @Override
    public boolean hasEarlyOutcome() {
        check();
        return earlyState != NOT_CALLED;
    }

    @Override
    public CallOutcome proceed() {
        check();
        if (plan.access() != ParameterAccess.AROUND) {
            throw new HookContractException("proceed() requires ParameterAccess.AROUND");
        }
        if (proceedState != NOT_CALLED) {
            throw new HookContractException("duplicate proceed(): continuation is at most once per invocation");
        }
        if (earlyState != NOT_CALLED) {
            throw new HookContractException("proceed() cannot follow an explicit early outcome");
        }
        proceedState = RUNNING;
        CallOutcome completed;
        try {
            Object value = accessor.proceed(chain, argsForProceed());
            completed = CallOutcome.returned(value);
            completeProceed(completed, RETURNED);
        } catch (Throwable throwable) {
            completed = CallOutcome.threw(throwable);
            completeProceed(completed, THREW);
            rejectFatal(throwable);
        }
        return completed;
    }

    private void completeProceed(CallOutcome completed, byte state) {
        // Downstream code on this thread can reach the still-valid borrow and set an early outcome
        // while proceed() runs; that outcome wins and must not be overwritten here.
        if (earlyState == NOT_CALLED) outcome = completed;
        proceedState = state;
    }

    @Override
    public CallOutcome.State proceedState() {
        check();
        return proceedStateForDispatch();
    }

    /**
     * A distinct lease for one callback, sharing only the enclosing frame's invocation state. Before
     * callbacks get exactly this type, which never implements {@link InvocationResult}, so a cast
     * cannot reach the result.
     */
    class BorrowedInvocation implements AroundInvocation, EntrySnapshotInvocation, MutableArgsInvocation {
        private boolean active = true;

        final InvocationFrame frame() {
            return InvocationFrame.this;
        }

        final void invalidate() {
            active = false;
        }

        final void checkBorrow() {
            if (!active) {
                // Preserve frame-expired / wrong-thread precedence for an inactive borrow.
                InvocationFrame.this.check();
                throw new HookContractException("invocation is no longer valid: the callback already returned");
            }
            // Every public forwarding method validates the frame in its target method. Avoid a
            // duplicate owner-thread and validity check while this particular borrow is active.
        }

        @Override public HookId id() { checkBorrow(); return InvocationFrame.this.id(); }
        @Override public long generation() { checkBorrow(); return InvocationFrame.this.generation(); }
        @Override public Executable target() { checkBorrow(); return InvocationFrame.this.target(); }
        @Override public Object thisObject() { checkBorrow(); return InvocationFrame.this.thisObject(); }
        @Override public Object constructorReceiver() { checkBorrow(); return InvocationFrame.this.constructorReceiver(); }
        @Override public ParameterAccess access() { checkBorrow(); return InvocationFrame.this.access(); }
        @Override public Thread ownerThread() { checkBorrow(); return InvocationFrame.this.ownerThread(); }
        @Override public int argumentCount() { checkBorrow(); return InvocationFrame.this.argumentCount(); }
        @Override public Object getArgument(int index) { checkBorrow(); return InvocationFrame.this.getArgument(index); }
        @Override public Class<?> argumentType(int index) { checkBorrow(); return InvocationFrame.this.argumentType(index); }
        @Override public Object getEntryArgument(int index) { checkBorrow(); return InvocationFrame.this.getEntryArgument(index); }
        @Override public Object[] entrySnapshot() { checkBorrow(); return InvocationFrame.this.entrySnapshot(); }
        @Override public void setArgument(int index, Object value) { checkBorrow(); InvocationFrame.this.setArgument(index, value); }
        @Override public void setEarlyResult(Object value) { checkBorrow(); InvocationFrame.this.setEarlyResult(value); }
        @Override public void setEarlyThrowable(Throwable throwable) { checkBorrow(); InvocationFrame.this.setEarlyThrowable(throwable); }
        @Override public boolean hasEarlyOutcome() { checkBorrow(); return InvocationFrame.this.hasEarlyOutcome(); }
        @Override public CallOutcome proceed() { checkBorrow(); return InvocationFrame.this.proceed(); }
        @Override public CallOutcome.State proceedState() { checkBorrow(); return InvocationFrame.this.proceedState(); }
    }

    /**
     * After-callback lease passed as both the invocation and the result argument. Merging the two
     * views removes one object per after callback without widening any shape: an after callback
     * already holds the result view, and before, around and frame views never implement
     * {@link InvocationResult}. Both views expire together when the callback returns.
     *
     * <p>Static, so that it does not store a second reference to the frame its superclass holds.
     */
    static final class AfterBorrow extends BorrowedInvocation implements InvocationResult {
        AfterBorrow(InvocationFrame frame) {
            frame.super();
        }

        @Override public boolean hasReturned() { checkBorrow(); return frame().resultReturned(); }
        @Override public boolean hasThrown() { checkBorrow(); return frame().resultThrown(); }
        @Override public Object getResult() { checkBorrow(); return frame().resultValue(); }
        @Override public Throwable getThrowable() { checkBorrow(); return frame().resultThrowable(); }
        @Override public void setResult(Object value) { checkBorrow(); frame().replaceResult(value); }
        @Override public void setThrowable(Throwable throwable) { checkBorrow(); frame().replaceThrowable(throwable); }
    }

    /**
     * Result argument of a sole after callback, whose invocation argument is the frame itself. It is
     * a distinct object implementing only {@link InvocationResult} and lives as long as the frame.
     */
    final class ResultView implements InvocationResult {
        @Override public boolean hasReturned() { return resultReturned(); }
        @Override public boolean hasThrown() { return resultThrown(); }
        @Override public Object getResult() { return resultValue(); }
        @Override public Throwable getThrowable() { return resultThrowable(); }
        @Override public void setResult(Object value) { replaceResult(value); }
        @Override public void setThrowable(Throwable throwable) { replaceThrowable(throwable); }
    }
}
