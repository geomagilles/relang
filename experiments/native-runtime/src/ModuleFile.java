package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.relang.nodes.ReLangUnit;
import java.io.*;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/** Demo data format. Use matching trusted compiler and runtime builds. */
record ModuleFile(String id, BytecodeCompiler.Program program) {
    private static final String VERSION = "ReLang-demo/1/6e3b379/truffle-25.6.5.1";

    static byte[] encode(BytecodeCompiler.Program program) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeUTF(VERSION);
            out.writeInt(program.roots().size());
            for (var entry : new TreeMap<>(program.roots()).entrySet()) {
                out.writeUTF(entry.getKey());
                var body = new ByteArrayOutputStream();
                entry.getValue().getRootNodes().serialize(new DataOutputStream(body),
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
                out.writeInt(point.slotCount());
            }
        }
        return bytes.toByteArray();
    }

    private static void writeConstant(DataOutput out, Object value) throws IOException {
        switch (value) {
            case Long l -> { out.writeByte(1); out.writeLong(l); }
            case Integer i -> { out.writeByte(2); out.writeInt(i); }
            case Boolean b -> { out.writeByte(3); out.writeBoolean(b); }
            case String s -> { out.writeByte(4); out.writeUTF(s); }
            case ReLangUnit ignored -> out.writeByte(5);
            default -> throw new IOException("Unsupported constant " + value);
        }
    }

    private static Object readConstant(DataInput in) throws IOException {
        return switch (in.readUnsignedByte()) {
            case 1 -> in.readLong();
            case 2 -> in.readInt();
            case 3 -> in.readBoolean();
            case 4 -> in.readUTF();
            case 5 -> ReLangUnit.SINGLETON;
            default -> throw new IOException("Invalid constant type");
        };
    }

    private static DataInputStream reader(byte[] bytes) {
        return new DataInputStream(new ByteArrayInputStream(bytes));
    }

    static ModuleFile decode(byte[] bytes) throws Exception {
        var id = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        var in = reader(bytes);
        if (!VERSION.equals(in.readUTF())) throw new IOException("Incompatible module format");
        var roots = new HashMap<String, DurableRoot>();
        var count = in.readInt();
        if (count < 1 || count > 10000) throw new IOException("Invalid root count");
        for (var i = 0; i < count; i++) {
            var name = in.readUTF();
            var size = in.readInt();
            if (size <= 0 || size > in.available()) throw new IOException("Invalid function size");
            var body = in.readNBytes(size);
            var nodes = DurableRootGen.deserialize(null, BytecodeConfig.DEFAULT,
                    () -> reader(body), (ctx, data) -> readConstant(data));
            if (nodes.count() != 1 || roots.put(name, nodes.getNode(0)) != null) {
                throw new IOException("Invalid root");
            }
        }
        if (!roots.containsKey(BytecodeCompiler.ENTRY)) throw new IOException("Missing entry");
        var points = new HashMap<Integer, BytecodeCompiler.ResumePoint>();
        var sites = in.readInt();
        if (sites < 0 || sites > 100000) throw new IOException("Invalid site count");
        for (var i = 0; i < sites; i++) {
            var site = in.readInt();
            var fn = in.readUTF();
            var callee = in.readUTF();
            var slots = in.readInt();
            var point = new BytecodeCompiler.ResumePoint(fn, callee.isEmpty() ? null : callee, slots);
            if (site <= 0 || !roots.containsKey(fn) || slots < 0 || slots > 65535 ||
                    points.put(site, point) != null) throw new IOException("Invalid resume point");
        }
        if (in.available() != 0) throw new IOException("Trailing data");
        return new ModuleFile(id, new BytecodeCompiler.Program(Map.copyOf(roots), Map.copyOf(points)));
    }
}
