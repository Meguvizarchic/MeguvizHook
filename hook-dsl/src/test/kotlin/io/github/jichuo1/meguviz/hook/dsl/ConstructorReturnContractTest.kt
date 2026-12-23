// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dsl

import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt
import io.github.jichuo1.meguviz.hook.core.HookEnvironment
import io.github.jichuo1.meguviz.hook.testing.FakeBackend
import io.github.jichuo1.meguviz.hook.testing.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Test

class ConstructorReturnContractTest {
    @Test
    fun constructorReturnTypeUsesTheSameJvmVoidContract() {
        for (returnType in listOf(null, "void", "int", "java.lang.Void")) {
            val backend = FakeBackend.create()
            HookEnvironment.create(backend).use { environment ->
                val target = constructor(Fixtures.Constructed::class.java.name) {
                    parameters("int")
                    if (returnType != null) returning(returnType)
                }
                val receipt = environment.install("constructor.dsl", "conformance", target) {
                    before { }
                }
                val matches = returnType == null || returnType == "void"
                assertEquals(
                    if (matches) RegistrationReceipt.Status.INSTALLED else RegistrationReceipt.Status.TARGET_MISSING,
                    receipt.status(),
                )
                assertEquals(if (matches) 1 else 0, backend.installCount())
            }
        }
    }
}
