package com.relang.nodes;

import com.google.protobuf.ByteString;
import com.google.protobuf.Message;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ManagedInboxProtos.*;
import com.relang.proto.ResumableStateProtos.*;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Versioned records inside the managed journal. All integers and length prefixes are big-endian. */
final class JournalCodec {
    private static final int ENVELOPE = 0x524c4531; // RLE1
    private static final int COMMAND = 0x524c4331;  // RLC1

    private JournalCodec() {}

    static ByteString encode(Envelope input) {
        return write(ENVELOPE, out -> {
            out.text(input.executionId());
            out.text(input.eventId());
            out.writeLong(input.timestamp());
            switch (input.event()) {
                case Tick ignored -> throw new IllegalArgumentException("Expected a managed event");
                case NoEffect ignored -> throw new IllegalArgumentException("Expected a managed event");
                case Start e -> {
                    out.writeByte(1);
                    out.writeInt(e.arguments().size());
                    for (var argument : e.arguments()) out.value(argument);
                    out.strings(e.blockers());
                    out.writeBoolean(e.deferred());
                }
                case Resume ignored -> out.writeByte(2);
                case Cancel cancel -> out.writeByte(cancel.byParent() ? 13 : 3);
                case SetBlockers e -> {
                    out.writeByte(4);
                    out.strings(e.blockers());
                }
                case Completion e -> {
                    out.writeByte(5);
                    out.text(e.operationId());
                    out.value(e.value());
                }
                case TimerFired e -> {
                    out.writeByte(6);
                    out.text(e.operationId());
                    out.writeLong(e.firedAt());
                }
                case SignalAccepted e -> {
                    out.writeByte(7);
                    out.text(e.id());
                    out.text(e.type());
                    out.value(e.value());
                }
                case SignalMatched e -> {
                    out.writeByte(8);
                    out.text(e.operationId());
                    out.text(e.signalId());
                }
                case Confirmed e -> {
                    out.writeByte(9);
                    out.text(e.operationId());
                    out.text(e.attemptId());
                    out.value(e.value());
                    out.text(e.receipt());
                }
                case Invalidated e -> {
                    out.writeByte(10);
                    out.text(e.operationId());
                    out.text(e.attemptId());
                    out.text(e.evidence());
                    out.writeBoolean(e.noEffect());
                    out.writeBoolean(e.fenced());
                }
                case ChildReported e -> {
                    out.writeByte(12);
                    out.text(e.operationId());
                    if (e.value() != null) {
                        out.writeByte(1);
                        out.value(e.value());
                    } else if (e.panicId() != null) {
                        out.writeByte(2);
                        out.text(e.panicId());
                    } else {
                        out.writeByte(3);
                        out.writeLong(e.canceledAt());
                    }
                }
                case Withdrawn e -> {
                    out.writeByte(11);
                    out.text(e.operationId());
                    out.text(e.attemptId());
                }
            }
        });
    }

    static Envelope envelope(ByteString bytes) {
        return read(bytes, ENVELOPE, in -> {
            var execution = in.text();
            var id = in.text();
            var timestamp = in.readLong();
            Event event = switch (in.readUnsignedByte()) {
                case 1 -> new Start(execution, in.list(Input::value), in.list(Input::text), in.flag());
                case 2 -> new Resume();
                case 3 -> new Cancel();
                case 4 -> new SetBlockers(in.list(Input::text));
                case 5 -> new Completion(in.text(), in.value());
                case 6 -> new TimerFired(in.text(), in.readLong());
                case 7 -> new SignalAccepted(in.text(), in.text(), in.value());
                case 8 -> new SignalMatched(in.text(), in.text());
                case 9 -> new Confirmed(in.text(), in.text(), in.value(), in.text());
                case 10 -> new Invalidated(in.text(), in.text(), in.text(), in.flag(), in.flag());
                case 11 -> new Withdrawn(in.text(), in.text());
                case 12 -> {
                    var operation = in.text();
                    yield switch (in.readUnsignedByte()) {
                        case 1 -> new ChildReported(operation, in.value(), null, null);
                        case 2 -> new ChildReported(operation, null, in.text(), null);
                        case 3 -> new ChildReported(operation, null, null, in.readLong());
                        default -> throw new IllegalArgumentException("Unknown child outcome");
                    };
                }
                case 13 -> new Cancel(true);
                default -> throw new IllegalArgumentException("Unknown journal event");
            };
            return new Envelope(execution, id, timestamp, event);
        });
    }

    static ByteString encode(Issued issued) {
        return write(COMMAND, out -> {
            out.text(issued.id().executionId());
            out.text(issued.id().eventId());
            out.writeInt(issued.id().commandIndex());
            out.text(issued.command().operationId());
            switch (issued.command()) {
                case Dispatch c -> {
                    out.writeByte(1);
                    out.text(c.action());
                    out.value(c.argument());
                    switch (c.policy()) {
                        case External policy -> {
                            if (!policy.equals(new External())) {
                                throw new IllegalArgumentException("Step binding cannot enter a managed journal");
                            }
                            out.writeByte(1);
                        }
                        case Managed p -> {
                            out.writeByte(2);
                            out.text(p.binding());
                            out.writeInt(p.maxAttempts());
                            out.writeLong(p.deadline());
                        }
                    }
                }
                case RegisterTimer c -> {
                    out.writeByte(2);
                    out.writeLong(c.deadline());
                }
                case RegisterReceive c -> {
                    out.writeByte(3);
                    out.text(c.type());
                }
                case Release ignored -> out.writeByte(4);
                case RequestCancellation ignored -> out.writeByte(5);
                case Spawn c -> {
                    out.writeByte(c.timeoutMillis() == null ? 6 : 7);
                    out.text(c.function());
                    out.value(c.argument());
                    var profile = IntegerLimits.validate(c.profile());
                    out.writeInt(profile.getAccountingVersion());
                    out.writeLong(profile.getMagnitudeBits());
                    out.writeLong(profile.getNumericInputBytes());
                    out.writeLong(profile.getSnapshotBytes());
                    if (c.timeoutMillis() != null) {
                        out.writeLong(c.timeoutMillis());
                        out.writeLong(c.deadlineMillis());
                    }
                }
            }
        });
    }

    static Issued issued(ByteString bytes) {
        return read(bytes, COMMAND, in -> {
            var id = new CommandId(in.text(), in.text(), in.readInt());
            var operation = in.text();
            var tag = in.readUnsignedByte();
            Command command = switch (tag) {
                case 1 -> new Dispatch(operation, in.text(), in.value(), switch (in.readUnsignedByte()) {
                    case 1 -> new External();
                    case 2 -> new Managed(in.text(), in.readInt(), in.readLong());
                    default -> throw new IllegalArgumentException("Unknown journal dispatch policy");
                });
                case 2 -> new RegisterTimer(operation, in.readLong());
                case 3 -> new RegisterReceive(operation, in.text());
                case 4 -> new Release(operation);
                case 5 -> new RequestCancellation(operation);
                case 6, 7 -> new Spawn(operation, in.text(), in.value(), IntegerLimits.validate(IntegerProfile.newBuilder()
                        .setAccountingVersion(in.readInt()).setMagnitudeBits(in.readLong())
                        .setNumericInputBytes(in.readLong()).setSnapshotBytes(in.readLong()).build()),
                        tag == 7 ? in.readLong() : null, tag == 7 ? in.readLong() : null);
                default -> throw new IllegalArgumentException("Unknown journal command");
            };
            return new Issued(id, command);
        });
    }

    private interface Writer { void write(Output out) throws IOException; }
    private interface Reader<T> { T read(Input in) throws IOException; }

    private static ByteString write(int header, Writer writer) {
        var bytes = ByteString.newOutput();
        try (var out = new Output(bytes)) {
            out.writeInt(header);
            writer.write(out);
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot encode journal record", e);
        }
        return bytes.toByteString();
    }

    private static <T> T read(ByteString bytes, int header, Reader<T> reader) {
        try (var in = new Input(bytes)) {
            if (in.readInt() != header) throw new IllegalArgumentException("Unexpected journal record type or version");
            var result = reader.read(in);
            if (in.read() != -1) throw new IllegalArgumentException("Trailing journal record data");
            return result;
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid journal record", e);
        }
    }

    private static final class Output extends DataOutputStream {
        Output(ByteString.Output bytes) { super(bytes); }

        void text(String text) throws IOException {
            var bytes = ByteString.copyFromUtf8(text);
            if (!bytes.toStringUtf8().equals(text)) throw new IllegalArgumentException("Invalid journal text");
            writeInt(bytes.size());
            bytes.writeTo(this);
        }

        void strings(List<String> strings) throws IOException {
            writeInt(strings.size());
            for (var string : strings) text(string);
        }

        void value(LocalValue value) throws IOException {
            var bytes = value.toByteString();
            if (!checkedValue(bytes).equals(value)) throw new IllegalArgumentException("Lossy journal value");
            writeInt(bytes.size());
            bytes.writeTo(this);
        }
    }

    private static final class Input extends DataInputStream {
        Input(ByteString bytes) { super(bytes.newInput()); }

        boolean flag() throws IOException {
            return switch (readUnsignedByte()) {
                case 0 -> false;
                case 1 -> true;
                default -> throw new IllegalArgumentException("Invalid journal flag");
            };
        }

        ByteString bytes() throws IOException {
            int size = readInt();
            if (size < 0 || size > available()) throw new IllegalArgumentException("Invalid journal field size");
            return ByteString.copyFrom(readNBytes(size));
        }

        String text() throws IOException {
            var bytes = bytes();
            if (!bytes.isValidUtf8()) throw new IllegalArgumentException("Invalid journal UTF-8");
            return bytes.toStringUtf8();
        }

        LocalValue value() throws IOException { return checkedValue(bytes()); }

        <T> List<T> list(Reader<T> reader) throws IOException {
            int count = readInt();
            // Even an empty element needs its four-byte length prefix.
            if (count < 0 || count > available() / Integer.BYTES) throw new IllegalArgumentException("Invalid list size");
            var values = new ArrayList<T>();
            for (int i = 0; i < count; i++) values.add(reader.read(this));
            return values;
        }
    }

    private static LocalValue checkedValue(ByteString bytes) throws IOException {
        var value = LocalValue.parseFrom(bytes);
        checkFields(value);
        if (!value.toByteString().equals(bytes)) throw new IllegalArgumentException("Noncanonical journal value");
        return value;
    }

    static void checkFields(Message message) {
        if (!message.getUnknownFields().asMap().isEmpty()) throw new IllegalArgumentException("Unknown journal field");
        // Generated accessors also work in standalone images without protobuf reflection metadata.
        switch (message) {
            case Inbox inbox -> {
                checkFields(inbox.getPrevious());
                if (inbox.hasPrepared()) checkFields(inbox.getPrepared());
            }
            case Ledger ledger -> {
                if (ledger.hasPosition()) checkFields(ledger.getPosition());
                if (ledger.hasPending()) checkFields(ledger.getPending());
                ledger.getConsumedList().forEach(JournalCodec::checkFields);
            }
            case Prepared change -> {
                checkFields(change.getTarget());
                if (change.hasEntry()) checkFields(change.getEntry());
                if (change.hasImported()) checkFields(change.getImported());
            }
            case Entry entry -> {
                checkFields(entry.getInput());
                entry.getCommandsList().forEach(JournalCodec::checkFields);
            }
            case LocalValue value -> {
                if (value.hasMapValue()) checkFields(value.getMapValue());
                if (value.hasListValue()) checkFields(value.getListValue());
                if (value.hasProductValue()) checkFields(value.getProductValue());
                if (value.hasRecordValue()) checkFields(value.getRecordValue());
                if (value.hasFailure()) checkFields(value.getFailure());
            }
            case MapValue map -> {
                if (map.getKeyKind() != MapValue.KeyKind.INT && map.getKeyKind() != MapValue.KeyKind.STRING) {
                    throw new IllegalArgumentException("Invalid journal map key kind");
                }
                map.getEntriesList().forEach(JournalCodec::checkFields);
            }
            case MapValue.Entry entry -> {
                checkFields(entry.getKey());
                checkFields(entry.getValue());
            }
            case ListValue list -> list.getElementsList().forEach(JournalCodec::checkFields);
            case ProductValue product -> product.getComponentsList().forEach(JournalCodec::checkFields);
            case RecordValue record -> record.getFieldsList().forEach(JournalCodec::checkFields);
            case RecordField field -> checkFields(field.getValue());
            case Position ignored -> {}
            case com.relang.proto.ManagedInboxProtos.Input ignored -> {}
            case Publication ignored -> {}
            default -> throw new IllegalArgumentException("Unexpected journal message");
        }
    }
}
