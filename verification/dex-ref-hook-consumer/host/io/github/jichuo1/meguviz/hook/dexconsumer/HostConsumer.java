// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dexconsumer;

import java.nio.file.Files;
import java.nio.file.Path;

public final class HostConsumer {
    private HostConsumer() { }
    public static void main(String[] args) throws Throwable {
        if (args.length != 1) throw new IllegalArgumentException("one self-authored classes.dex path required");
        System.out.println("MEGUVIZ_BRIDGE_OK " + BridgeScenario.run(Files.readAllBytes(Path.of(args[0]))));
    }
}
