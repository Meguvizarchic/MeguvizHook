// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.core;

import io.github.jichuo1.meguviz.hook.api.HookId;
import io.github.jichuo1.meguviz.hook.api.RegistrationReceipt;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public final class HookInstallExceptionTest {
    @Test public void serializationKeepsTheMessageButNotTheReceipt() throws Exception {
        RegistrationReceipt receipt = RegistrationReceipt.of(HookId.of("required.missing"),
                RegistrationReceipt.Status.FAILED, "test", 0L, "not found");
        HookInstallException failure = new HookInstallException(receipt);
        assertSame(receipt, failure.receipt());

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) { output.writeObject(failure); }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            HookInstallException copy = (HookInstallException) input.readObject();
            assertEquals(failure.getMessage(), copy.getMessage());
            assertNull(copy.receipt());
        }
    }
}
