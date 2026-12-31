package com.relang.nodes;

import com.relang.proto.ResumableStateProtos.SnapshotHeader;

public final class SnapshotException extends IllegalArgumentException {
    private final boolean unsupportedVersion;

    public SnapshotException(SnapshotHeader header, String reason) {
        this(header, reason, false);
    }

    static SnapshotException unsupportedVersion(SnapshotHeader header, String reason) {
        return new SnapshotException(header, reason, true);
    }

    boolean isUnsupportedVersion() { return unsupportedVersion; }

    private SnapshotException(SnapshotHeader header, String reason, boolean unsupportedVersion) {
        super("[RL3006] " + reason + (header == null ? "" : " (execution " + header.getExecutionId()
                + ", revision " + header.getStateVersion() + ")")
                + ". Restore an intact checkpoint with the original executable and bindings.");
        this.unsupportedVersion = unsupportedVersion;
    }
}
