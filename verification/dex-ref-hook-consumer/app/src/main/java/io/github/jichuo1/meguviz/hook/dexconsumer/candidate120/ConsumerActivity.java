// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.dexconsumer.candidate120;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import io.github.jichuo1.meguviz.hook.dexconsumer.BridgeScenario;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** Explicit standalone probe: launching this app runs one owned background task. */
public final class ConsumerActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView status = new TextView(this);
        status.setText("正在验证固定 DEX、Ref 绑定与 Hook SDK 合同…");
        status.setPadding(24, 24, 24, 24);
        setContentView(status);
        new Thread(() -> {
            try {
                byte[] dex;
                try (InputStream input = getAssets().open("bridge-fixture.dex");
                     ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                    byte[] block = new byte[4096];
                    int count;
                    while ((count = input.read(block)) != -1) bytes.write(block, 0, count);
                    dex = bytes.toByteArray();
                }
                String report = BridgeScenario.run(dex);
                Log.i("MeguvizBridge120", "MEGUVIZ_BRIDGE_OK " + report);
                runOnUiThread(() -> status.setText("验证通过\n\n" + report));
            } catch (Throwable failure) {
                if (failure instanceof VirtualMachineError) throw (VirtualMachineError) failure;
                if (failure instanceof ThreadDeath) throw (ThreadDeath) failure;
                Log.e("MeguvizBridge120", "MEGUVIZ_BRIDGE_FAILED", failure);
                runOnUiThread(() -> status.setText("验证失败：" + failure.getClass().getSimpleName()));
            }
        }, "meguviz-bridge-probe").start();
    }
}
