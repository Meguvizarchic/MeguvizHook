// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dsl

import io.github.jichuo1.meguviz.hook.api.HookId
import io.github.jichuo1.meguviz.hook.api.MatchPolicy
import io.github.jichuo1.meguviz.hook.api.ParameterAccess
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt
import io.github.jichuo1.meguviz.hook.api.TargetInstallReceipt
import io.github.jichuo1.meguviz.hook.core.HookEnvironment
import io.github.jichuo1.meguviz.hook.core.HookInstallException
import io.github.jichuo1.meguviz.hook.core.spi.MemberResolver
import io.github.jichuo1.meguviz.hook.testing.FakeBackend
import io.github.jichuo1.meguviz.hook.testing.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallAllDslTest {
    private val add = Fixtures::class.java.getMethod("add", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)

    @Test
    fun requiredInstallCarriesActivePartialRegistration() {
        val backend = FakeBackend.create().withFailingNextInstall()
        HookEnvironment.create(backend).use { environment ->
            val target = method(Fixtures::class.java.name, "overloaded") { match(MatchPolicy.ALL) }
            val failure = assertThrows(HookInstallException::class.java) {
                environment.forOwner("dsl-required").installRequired("dsl.required.partial", target) { before { } }
            }
            val receipt = failure.receipt()
            assertEquals(RegistrationReceipt.Status.PARTIALLY_INSTALLED, receipt.status())
            assertEquals(2, receipt.targets().size)
            val installed = receipt.targets().single { it.status() == TargetInstallReceipt.Status.INSTALLED }.target()
            assertTrue(backend.isHooked(installed))
            assertTrue(requireNotNull(receipt.registration()).close().newCallbacksRejected())
            assertFalse(backend.isHooked(installed))
        }
    }

    @Test
    fun receiptCallbackKeepsCompletedPrefixWhenLaterResolverThrows() {
        val backend = FakeBackend.create()
        val expected = IllegalStateException("fixture resolver failed")
        HookEnvironment.create(backend, MemberResolver { _, _ -> throw expected }).use { environment ->
            val receipts = mutableListOf<RegistrationReceipt>()
            val failure = assertThrows(IllegalStateException::class.java) {
                environment.forOwner("dsl-batch").installAll(onReceipt = { receipts += it }) {
                    hook("dsl.batch.prefix", add) { before { } }
                    hook("dsl.batch.resolver", method(Fixtures::class.java.name, "add")) { before { } }
                    hook("dsl.batch.unreached", add) { before { } }
                }
            }
            assertSame(expected, failure)
            assertEquals(HookId.of("dsl.batch.prefix"), receipts.single().id())
            assertEquals(1, backend.installCount())
            assertTrue(backend.isHooked(add))
            assertTrue(requireNotNull(receipts.single().registration()).close().newCallbacksRejected())
            assertFalse(backend.isHooked(add))
        }
    }

    @Test
    fun installAllBuildsEverySpecThenInstallsInOrder() {
        val backend = FakeBackend.create()
        backend.onTarget(add) { _, args -> (args[0] as Int) + (args[1] as Int) }
        HookEnvironment.create(backend).use { environment ->
            val receipts = environment.forOwner("dsl-batch").installAll {
                hook("dsl.batch.add", add) { beforeArgs { require(it.argumentCount() == 2) } }
                hook("dsl.batch.concat", method(Fixtures::class.java.name, "concat") {
                    parameters("java.lang.String", "java.lang.String")
                }) { before { } }
                hook("dsl.batch.missing", method(Fixtures::class.java.name, "absent")) { before { } }
            }
            assertEquals(
                listOf(
                    RegistrationReceipt.Status.INSTALLED,
                    RegistrationReceipt.Status.INSTALLED,
                    RegistrationReceipt.Status.TARGET_MISSING,
                ),
                receipts.map { it.status() },
            )
            assertEquals(3, backend.call(add, null, 1, 2))
        }
    }

    @Test
    fun configurationErrorInstallsNothing() {
        val backend = FakeBackend.create()
        HookEnvironment.create(backend).use { environment ->
            val failure = runCatching {
                environment.forOwner("dsl-batch").installAll {
                    hook("dsl.batch.ok", add) { before { } }
                    hook("dsl.batch.bad", add) { access(ParameterAccess.NO_ARGS); beforeArgs { } }
                }
            }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertEquals(0, backend.installCount())
        }
    }

    @Test
    fun escapedCollectorRejectsLateHooks() {
        HookEnvironment.create(FakeBackend.create()).use { environment ->
            var escaped: HookBatchDsl? = null
            environment.forOwner("dsl-batch").installAll { escaped = this }
            val failure = runCatching { escaped!!.hook("dsl.batch.late", add) { before { } } }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
        }
    }
}
