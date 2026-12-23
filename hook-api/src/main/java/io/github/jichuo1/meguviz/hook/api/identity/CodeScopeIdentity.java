// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.hook.api.identity;

import java.util.Objects;

/**
 * Code scope: which package and which actual class loader a plan is bound to. Two loaders with the
 * same {@code toString()} are different scopes; identity comparison uses the loader reference.
 */
public final class CodeScopeIdentity {
    private final String packageName;
    private final ClassLoader loader;

    public CodeScopeIdentity(String packageName, ClassLoader loader) {
        this.packageName = Objects.requireNonNull(packageName, "packageName");
        this.loader = Objects.requireNonNull(loader, "loader");
    }

    public String packageName() {
        return packageName;
    }

    public ClassLoader loader() {
        return loader;
    }

    public boolean isSameLoader(CodeScopeIdentity other) {
        return other != null && loader == other.loader;
    }

    @Override
    public String toString() {
        return "CodeScopeIdentity[" + packageName + " loader@" + Integer.toHexString(System.identityHashCode(loader)) + "]";
    }
}
