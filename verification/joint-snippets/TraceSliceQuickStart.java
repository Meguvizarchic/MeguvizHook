// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.snippets;

import io.github.jichuo1.meguviz.hook.core.BatchTraceTransport;
import io.github.jichuo1.meguviz.hook.core.CallbackExceptionTracker;
import io.github.jichuo1.meguviz.hook.core.JsonLineTraceTransport;

/** Compose both sides of a synchronous local trace pipeline on a worker. */
public final class TraceSliceQuickStart {
    private TraceSliceQuickStart() { }

    public static int deliverTwoBatches(CallbackExceptionTracker tracker,
            JsonLineTraceTransport.SlicedRecordWriter parser) throws Exception {
        JsonLineTraceTransport.SlicedRecordWriter receive =
                BatchTraceTransport.slicedReceiver(parser, 65_536, 128);
        try (BatchTraceTransport.Session sender = BatchTraceTransport.newSession(receive)) {
            return tracker.deliverBatch(sender, 128) + tracker.deliverBatch(sender, 128);
        }
    }
}
