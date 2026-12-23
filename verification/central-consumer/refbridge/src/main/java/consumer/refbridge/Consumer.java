// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package consumer.refbridge;

import io.github.jichuo1.meguviz.hook.core.spi.MemberResolver;
import io.github.jichuo1.meguviz.hook.ref.MeguvizRefMemberResolver;

/** Compile-time Android consumer; never installed or launched by this verification. */
public final class Consumer {
    private Consumer() { }

    public static MemberResolver resolver() {
        return new MeguvizRefMemberResolver();
    }
}
