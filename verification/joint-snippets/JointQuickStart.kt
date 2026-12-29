// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.snippets

import io.github.jichuo1.dexmeguviz.NativeEngine
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt
import io.github.jichuo1.meguviz.hook.api.TargetSpec
import io.github.jichuo1.meguviz.hook.core.BatchTraceTransport
import io.github.jichuo1.meguviz.hook.core.CallbackExceptionTracker
import io.github.jichuo1.meguviz.hook.core.HookEnvironment
import io.github.jichuo1.meguviz.hook.core.JsonLineTraceTransport
import io.github.jichuo1.meguviz.hook.core.spi.BackendContext
import io.github.jichuo1.meguviz.hook.dex.DexRefHookBridge
import io.github.jichuo1.meguviz.hook.dsl.forOwner
import io.github.jichuo1.meguviz.hook.ref.MeguvizRefResolverSession
import java.lang.reflect.Executable
import java.lang.reflect.Method

/** Kotlin application code selects the DSL explicitly; it is not required by Java core. */
object JointQuickStartKotlin {
    fun knownMember(environment: HookEnvironment, selectedMethod: Method): RegistrationReceipt =
        environment.forOwner("my-module").install("feature.title", selectedMethod) {
            replaceConstant("replacement") // selectedMethod must have a compatible return type
        }

    fun cachedAndRaw(context: BackendContext, target: TargetSpec.DescriptorTarget): List<Executable> {
        val loader = context.classLoader()
        MeguvizRefResolverSession.open(context).use { cached ->
            cached.resolve(target, loader)
            cached.resolve(target, loader)
        }
        return MeguvizRefResolverSession.open(
            context,
            MeguvizRefResolverSession.WaiterInterruptionPolicy.RETIRE_SESSION,
            MeguvizRefResolverSession.ResolutionMode.RAW_IF_AVAILABLE,
        ).use { raw -> raw.resolve(target, loader) }
    }

    fun locate(snapshot: NativeEngine.Snapshot, rules: Array<ByteArray>, currentHostLoader: ClassLoader):
        DexRefHookBridge.QueryBatch =
        DexRefHookBridge.queryAndBindBatch(snapshot, rules, currentHostLoader, 128)

    fun installSelected(environment: HookEnvironment, selected: DexRefHookBridge.CandidateBinding): RegistrationReceipt {
        require(selected.status() == DexRefHookBridge.Status.BOUND)
        return environment.install(selected.hook("feature.located", "my-module").before { }.build())
    }

    fun deliverTwoBatches(tracker: CallbackExceptionTracker, writer: JsonLineTraceTransport.RecordWriter): Int =
        BatchTraceTransport.newSession(writer, false, 0, 16 * 1024, 32).use { session ->
            tracker.deliverBatch(session, 32) + tracker.deliverBatch(session, 32)
        }
}
