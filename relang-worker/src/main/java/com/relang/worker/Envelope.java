package com.relang.worker;

import com.google.protobuf.ByteString;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** RFC 029. A logical message has the same bytes across all transport attempts. */
public record Envelope(Kind kind, String executionId, String messageId, String operationId, ByteString payload) {
    public enum Kind { EVENT, COMMAND }

    public static final int MAX_FRAME_BYTES = 64 * 1024 * 1024;
    private static final int MAGIC = 0x524c4d31; // RLM1
    private static final int FIXED_BYTES = Integer.BYTES + 1 + 4 * Integer.BYTES;

    public Envelope {
        if (kind == null || executionId == null || messageId == null || operationId == null || payload == null) {
            throw new IllegalArgumentException("Missing envelope field");
        }
        WorkerStore.checkId(executionId);
        WorkerStore.checkId(messageId);
        if (!operationId.isEmpty()) WorkerStore.checkId(operationId);
        if (payload.size() > MAX_FRAME_BYTES - headerSize(executionId, messageId, operationId)) {
            throw new IllegalArgumentException("Worker envelope exceeds 64 MiB");
        }
    }

    private static int headerSize(String execution, String message, String operation) {
        return FIXED_BYTES + execution.getBytes(StandardCharsets.UTF_8).length
                + message.getBytes(StandardCharsets.UTF_8).length + operation.getBytes(StandardCharsets.UTF_8).length;
    }

    public ByteString encode() {
        var header = ByteBuffer.allocate(headerSize(executionId, messageId, operationId));
        header.putInt(MAGIC).put((byte) switch (kind) {
            case EVENT -> 1;
            case COMMAND -> 2;
        });
        putId(header, executionId);
        putId(header, messageId);
        putId(header, operationId);
        header.putInt(payload.size());
        return ByteString.copyFrom(header.flip()).concat(payload);
    }

    private static void putId(ByteBuffer header, String id) {
        var bytes = id.getBytes(StandardCharsets.UTF_8);
        header.putInt(bytes.length).put(bytes);
    }

    public static Envelope decode(ByteString frame) {
        if (frame == null || frame.size() > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("Missing or oversized worker envelope");
        }
        try (var input = new DataInputStream(frame.newInput())) {
            if (input.readInt() != MAGIC) throw new IllegalArgumentException("Unsupported worker envelope version");
            var kind = switch (input.readUnsignedByte()) {
                case 1 -> Kind.EVENT;
                case 2 -> Kind.COMMAND;
                default -> throw new IllegalArgumentException("Unknown worker message kind");
            };
            var execution = readId(input);
            var message = readId(input);
            var operation = readId(input);
            int length = input.readInt();
            int offset = headerSize(execution, message, operation);
            if (length != frame.size() - offset) throw new IllegalArgumentException("Invalid worker payload length");
            return new Envelope(kind, execution, message, operation, frame.substring(offset));
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated worker envelope", e);
        }
    }

    private static String readId(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > 1024) throw new IllegalArgumentException("Invalid worker ID length");
        var bytes = new byte[length];
        input.readFully(bytes);
        var id = ByteString.copyFrom(bytes);
        if (!id.isValidUtf8()) throw new IllegalArgumentException("Invalid UTF-8 worker ID");
        return id.toStringUtf8();
    }
}
