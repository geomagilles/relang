package com.relang.nodes;

import com.relang.proto.ResumableStateProtos.SnapshotHeader;

public final class SnapshotException extends IllegalArgumentException {
    public SnapshotException(SnapshotHeader header, String reason) {
        super("[RL3006] " + reason + (header == null ? "" : " (execution " + header.getExecutionId()
                + ", revision " + header.getStateVersion() + ")")
                + ". Restore an intact checkpoint with the original build, bindings and backend.");
    }
}
