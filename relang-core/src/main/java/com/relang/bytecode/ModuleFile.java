package com.relang.bytecode;

import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.bytecode.BytecodePlan.BinaryOperator;
import com.relang.bytecode.BytecodePlan.Operator;
import com.relang.bytecode.BytecodePlan.RecordShape;
import com.relang.bytecode.BytecodePlan.Site;
import com.relang.bytecode.BytecodePlan.Slot;
import com.relang.diagnostics.SourceRange;
import com.relang.nodes.StateValueCodec;
import com.relang.parser.ReLangType;
import com.relang.proto.ResumableStateProtos.LocalValue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Trusted compiler output. Truffle serializes instructions, ReLang serializes constants and resume layouts. */
record ModuleFile(String id, BytecodeCompiler.Program program) {
    private static final String VERSION = "ReLang-step/2/truffle-25.6.5.1";

    static byte[] encode(String source, BytecodeCompiler.Program program) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeUTF(VERSION);
            // Keep one copy for diagnostic source sections. Loading never parses or type-checks it.
            writeBytes(out, source.getBytes(StandardCharsets.UTF_8));
            out.writeInt(program.roots().size());
            for (var entry : new TreeMap<>(program.roots()).entrySet()) {
                out.writeUTF(entry.getKey());
                var body = new ByteArrayOutputStream();
                var root = (DurableRoot) entry.getValue().getRootNode();
                root.getRootNodes().serialize(new DataOutputStream(body),
                        (ctx, data, constant) -> writeConstant(data, constant));
                out.writeInt(body.size());
                body.writeTo(out);
            }
            out.writeInt(program.points().size());
            for (var entry : new TreeMap<>(program.points()).entrySet()) {
                var point = entry.getValue();
                out.writeInt(entry.getKey());
                out.writeUTF(point.function());
                out.writeUTF(point.callee() == null ? "" : point.callee());
                out.writeBoolean(point.checkpoint());
                var span = point.site().span();
                out.writeInt(span.startLine());
                out.writeInt(span.startColumn());
                out.writeInt(span.endLine());
                out.writeInt(span.endColumn());
                out.writeInt(point.site().saved().size());
                for (var slot : point.site().saved()) {
                    out.writeInt(slot.index());
                    out.writeUTF(slot.name() == null ? "" : slot.name());
                    writeType(out, slot.type());
                }
            }
        }
        return bytes.toByteArray();
    }

    static ModuleFile decode(byte[] bytes) throws IOException {
        var in = reader(bytes);
        if (!VERSION.equals(in.readUTF())) throw new IOException("Incompatible module format");
        var source = Source.newBuilder("relang", new String(readBytes(in), StandardCharsets.UTF_8), "module.re").build();
        var roots = new HashMap<String, RootCallTarget>();
        var count = readCount(in);
        for (int i = 0; i < count; i++) {
            var name = in.readUTF();
            var body = readBytes(in);
            var nodes = DurableRootGen.deserialize(null, BytecodeConfig.DEFAULT,
                    () -> reader(body), (ctx, data) -> readConstant(data, source));
            if (nodes.count() != 1 || roots.put(name, nodes.getNode(0).getCallTarget()) != null) {
                throw new IOException("Invalid root");
            }
        }
        if (!roots.containsKey(BytecodePlan.ENTRY)) throw new IOException("Missing entry");
        var points = new HashMap<Integer, BytecodeCompiler.ResumePoint>();
        var sites = readCount(in);
        for (int i = 0; i < sites; i++) {
            var id = in.readInt();
            var fn = in.readUTF();
            var callee = in.readUTF();
            var checkpoint = in.readBoolean();
            var span = new SourceRange(in.readInt(), in.readInt(), in.readInt(), in.readInt());
            var slots = new ArrayList<Slot>();
            for (int j = readCount(in); j > 0; j--) {
                var index = in.readInt();
                var name = in.readUTF();
                slots.add(new Slot(index, name.isEmpty() ? null : name, readType(in)));
            }
            var site = new Site(id, span, List.copyOf(slots));
            var point = new BytecodeCompiler.ResumePoint(fn, callee.isEmpty() ? null : callee, site, checkpoint);
            if (id <= 0 || !roots.containsKey(fn) || (!callee.isEmpty() && !roots.containsKey(callee))
                    || points.put(id, point) != null) throw new IOException("Invalid resume point");
        }
        if (in.available() != 0) throw new IOException("Trailing data");
        try {
            var id = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            return new ModuleFile(id, new BytecodeCompiler.Program(Map.copyOf(roots), Map.copyOf(points)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void writeConstant(DataOutput out, Object value) throws IOException {
        switch (value) {
            case Integer i -> { out.writeByte(1); out.writeInt(i); }
            case DurableRoot.Manual ignored -> out.writeByte(2);
            case Operator op -> { out.writeByte(3); out.writeUTF(op.name()); }
            case BinaryOperator op -> {
                out.writeByte(4);
                out.writeUTF(op.symbol());
                out.writeBoolean(op.location() != null);
                if (op.location() != null) writeLocation(out, op.location());
            }
            case SourceSection section -> { out.writeByte(5); writeLocation(out, section); }
            case RecordShape shape -> {
                out.writeByte(6);
                out.writeUTF(shape.name());
                out.writeInt(shape.fields().size());
                for (var name : shape.fields()) out.writeUTF(name);
            }
            case Source ignored -> out.writeByte(8); // All roots share the module's source.
            default -> {
                out.writeByte(7);
                writeBytes(out, StateValueCodec.toProto(value).toByteArray());
            }
        }
    }

    private static Object readConstant(DataInput in, Source source) throws IOException {
        return switch (in.readUnsignedByte()) {
            case 1 -> in.readInt();
            case 2 -> DurableRoot.Manual.INSTANCE;
            case 3 -> Operator.valueOf(in.readUTF());
            case 4 -> new BinaryOperator(in.readUTF(), in.readBoolean() ? readLocation(in, source) : null);
            case 5 -> readLocation(in, source);
            case 6 -> {
                var name = in.readUTF();
                var fields = new ArrayList<String>();
                for (int i = readCount(in); i > 0; i--) fields.add(in.readUTF());
                yield new RecordShape(name, List.copyOf(fields));
            }
            case 7 -> StateValueCodec.fromProto(LocalValue.parseFrom(readBytes(in)), null);
            case 8 -> source;
            default -> throw new IOException("Invalid constant type");
        };
    }

    private static void writeLocation(DataOutput out, SourceSection location) throws IOException {
        out.writeInt(location.getCharIndex());
        out.writeInt(location.getCharLength());
    }

    private static SourceSection readLocation(DataInput in, Source source) throws IOException {
        return source.createSection(in.readInt(), in.readInt());
    }

    private static void writeType(DataOutput out, ReLangType type) throws IOException {
        switch (type) {
            case ReLangType.UserType t -> { out.writeUTF("Record"); out.writeUTF(t.name()); }
            case ReLangType.OptionalType t -> { out.writeUTF("Optional"); writeType(out, t.inner()); }
            case ReLangType.AwaitableType t -> { out.writeUTF("Awaitable"); writeType(out, t.inner()); }
            case ReLangType.ListType t -> { out.writeUTF("List"); writeType(out, t.element()); }
            case ReLangType.ProductType t -> { out.writeUTF("Product"); writeTypes(out, t.components()); }
            case ReLangType.UnionType t -> { out.writeUTF("Union"); writeTypes(out, t.alternatives()); }
            default -> out.writeUTF(type.displayName());
        }
    }

    private static ReLangType readType(DataInput in) throws IOException {
        return switch (in.readUTF()) {
            case "Int" -> new ReLangType.IntType();
            case "Float" -> new ReLangType.FloatType();
            case "Bool" -> new ReLangType.BoolType();
            case "String" -> new ReLangType.StringType();
            case "Unit" -> new ReLangType.UnitType();
            case "None" -> new ReLangType.NoneType();
            case "Bytes" -> new ReLangType.BytesType();
            case "Duration" -> new ReLangType.DurationType();
            case "Timestamp" -> new ReLangType.TimestampType();
            case "Json" -> new ReLangType.JsonType();
            case "Failure" -> new ReLangType.FailureType();
            case "Unknown" -> new ReLangType.UnknownType();
            case "Record" -> new ReLangType.UserType(in.readUTF());
            case "Optional" -> new ReLangType.OptionalType(readType(in));
            case "Awaitable" -> new ReLangType.AwaitableType(readType(in));
            case "List" -> new ReLangType.ListType(readType(in));
            case "Product" -> new ReLangType.ProductType(readTypes(in));
            case "Union" -> new ReLangType.UnionType(readTypes(in));
            default -> throw new IOException("Invalid saved slot type");
        };
    }

    private static void writeTypes(DataOutput out, List<ReLangType> types) throws IOException {
        out.writeInt(types.size());
        for (var type : types) writeType(out, type);
    }

    private static List<ReLangType> readTypes(DataInput in) throws IOException {
        var types = new ArrayList<ReLangType>();
        for (int i = readCount(in); i > 0; i--) types.add(readType(in));
        return List.copyOf(types);
    }

    private static DataInputStream reader(byte[] bytes) {
        return new DataInputStream(new ByteArrayInputStream(bytes));
    }

    private static int readCount(DataInput in) throws IOException {
        var count = in.readInt();
        if (count < 0 || count > 100_000) throw new IOException("Invalid module count");
        return count;
    }

    private static void writeBytes(DataOutput out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static byte[] readBytes(DataInput in) throws IOException {
        var size = in.readInt();
        if (size < 0 || size > 16 * 1024 * 1024) throw new IOException("Invalid module field size");
        var bytes = new byte[size];
        in.readFully(bytes);
        return bytes;
    }
}
