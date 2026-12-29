// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package android.os;

import java.io.FileDescriptor;

/** Host-test stand-in for a local Binder call. The calling UID is whatever the test sets. */
public class Binder implements IBinder {
    public static int testCallingUid;

    public static int getCallingUid() { return testCallingUid; }

    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        return false;
    }

    @Override public final boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (data != null) data.setDataPosition(0);
        boolean handled = onTransact(code, data, reply, flags);
        if (reply != null) reply.setDataPosition(0);
        return handled;
    }

    @Override public String getInterfaceDescriptor() { return null; }
    @Override public boolean pingBinder() { return true; }
    @Override public boolean isBinderAlive() { return true; }
    @Override public IInterface queryLocalInterface(String descriptor) { return null; }
    @Override public void dump(FileDescriptor fd, String[] args) { }
    @Override public void dumpAsync(FileDescriptor fd, String[] args) { }
    @Override public void linkToDeath(DeathRecipient recipient, int flags) { }
    @Override public boolean unlinkToDeath(DeathRecipient recipient, int flags) { return true; }
}
