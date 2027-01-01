package com.relang.bytecode;

import com.relang.module.EntryContract;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.bytecode.BytecodePlan.BinaryKind;
import com.relang.bytecode.BytecodePlan.BinaryOperator;
import com.relang.bytecode.BytecodePlan.Operator;
import com.relang.bytecode.BytecodePlan.RecordShape;
import com.relang.bytecode.BytecodePlan.Site;
import com.relang.bytecode.BytecodePlan.Slot;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.NumericRequirements;
import com.relang.parser.ReLangType;
import com.relang.parser.TransferRules;
import com.relang.parser.ReLangTypeChecker.DeclarationKind;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;
import com.relang.proto.ResumableStateProtos.LocalValue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Trusted compiler output. Truffle serializes instructions, ReLang serializes constants and resume layouts. */
record ModuleFile(String id, BytecodeCompiler.Program program, EntryContract entry, Map<String, String> sources,
                  ReLangType resultType, Map<String, SpawnContract> children, NumericRequirements requirements) {
    private static final String VERSION = "ReLang-step/18/truffle-25.6.5.1";

    record BindingType(ReLangType type, Map<String, UserTypeInfo> declarations) {}

    // Keep the type description in an existing String constant. Its type references use
    // the same encoding as saved slot types, independent of the source parser at runtime.
    static String encodeBindingType(ReLangType type, Map<String, UserTypeInfo> declarations) {
        return encodeType(type, declarations, false);
    }

    static String encodeDecoderType(ReLangType type, Map<String, UserTypeInfo> declarations) {
        return encodeType(type, declarations, true);
    }

    private static String encodeType(ReLangType type, Map<String, UserTypeInfo> declarations, boolean decoder) {
        var records = new TreeMap<String, UserTypeInfo>();
        collectRecords(type, declarations, records);
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            writeType(out, type);
            writeDeclarations(out, records, decoder);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    static BindingType decodeBindingType(String value) {
        try {
            return readBindingType(value);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static BindingType readBindingType(String value) throws IOException {
        try (var in = reader(Base64.getDecoder().decode(value))) {
            var type = readType(in);
            return new BindingType(type, readDeclarations(in));
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Malformed binding descriptor", malformed);
        }
    }

    private static void writeDeclarations(DataOutput out, Map<String, UserTypeInfo> records,
                                          boolean decoder) throws IOException {
        out.writeInt(records.size());
        for (var record : records.values()) {
            out.writeUTF(record.name());
            out.writeUTF(record.kind().name());
            out.writeUTF(""); // Reserved declaration slot in ReLang-step/18.
            // Only the decoder operand constructs records. Saved declarations stay sorted.
            var fields = decoder ? record.fields() : new TreeMap<>(record.fields());
            out.writeInt(fields.size());
            for (var field : fields.entrySet()) {
                out.writeUTF(field.getKey());
                writeType(out, field.getValue());
            }
        }
    }

    private static Map<String, UserTypeInfo> readDeclarations(DataInput in) throws IOException {
        var declarations = new HashMap<String, UserTypeInfo>();
        for (int i = readCount(in); i > 0; i--) {
            var name = in.readUTF();
            DeclarationKind kind;
            try {
                kind = DeclarationKind.valueOf(in.readUTF());
            } catch (IllegalArgumentException unknown) {
                throw new IOException("Unknown declaration kind", unknown);
            }
            if (!in.readUTF().isEmpty()) throw new IOException("Unexpected declaration metadata");
            var fields = new LinkedHashMap<String, ReLangType>();
            for (int j = readCount(in); j > 0; j--) fields.put(in.readUTF(), readType(in));
            declarations.put(name, new UserTypeInfo(name, kind, java.util.Collections.unmodifiableMap(fields), null));
        }
        return Map.copyOf(declarations);
    }

    private static void collectRecords(ReLangType type, Map<String, UserTypeInfo> all,
                                       Map<String, UserTypeInfo> records) {
        var pending = new ArrayList<ReLangType>();
        pending.add(type);
        while (!pending.isEmpty()) {
            switch (pending.removeLast()) {
                case ReLangType.UserType nominal -> {
                    var declaration = all.get(nominal.name());
                    if (declaration == null || records.putIfAbsent(nominal.name(), declaration) != null) continue;
                    pending.addAll(declaration.fields().values());
                }
                case ReLangType.UnknownType(var candidates, var ignored) -> pending.addAll(candidates);
                case ReLangType.OptionalType optional -> pending.add(optional.inner());
                case ReLangType.AwaitableType awaitable -> pending.add(awaitable.inner());
                case ReLangType.ListType list -> pending.add(list.element());
                case ReLangType.MapType map -> pending.add(map.value());
                case ReLangType.ProductType product -> pending.addAll(product.components());
                case ReLangType.UnionType union -> pending.addAll(union.alternatives());
                default -> {}
            }
        }
    }

    static byte[] encode(Map<String, String> sources, BytecodeCompiler.Program program, EntryContract contract,
                         ReLangType resultType, Map<String, SpawnContract> children, NumericRequirements requirements) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeUTF(VERSION);
            out.writeUTF(com.relang.RuntimeIdentity.VERSION);
            out.writeBoolean(contract != null);
            if (contract != null) {
                out.writeUTF(contract.module());
                out.writeUTF(contract.selector());
                out.writeUTF(contract.function());
                out.writeInt(contract.parameters().size());
                for (var param : contract.parameters()) {
                    out.writeBoolean(param.hasDefault());
                    writeBytes(out, encodeBindingType(param.type(), param.declarations()).getBytes(StandardCharsets.US_ASCII));
                }
            }
            // Keep one copy for diagnostic source sections. Loading never parses or type-checks it.
            out.writeInt(sources.size());
            for (var file : new TreeMap<>(sources).entrySet()) {
                out.writeUTF(file.getKey());
                writeBytes(out, file.getValue().getBytes(StandardCharsets.UTF_8));
            }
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
                out.writeBoolean(false); // Reserved manual-stop bit in ReLang-step/18.
                writeLocation(out, point.site().location());
                out.writeInt(point.site().saved().size());
                for (var slot : point.site().saved()) {
                    out.writeInt(slot.index());
                    out.writeUTF(slot.name() == null ? "" : slot.name());
                    writeType(out, slot.type());
                }
            }
            // /10 keeps every linked declaration, including types reachable only from host
            // values, followed by the selected result type and then the numeric requirements.
            writeDeclarations(out, new TreeMap<>(program.declarations()), false);
            writeType(out, resultType);
            out.writeInt(children.size());
            for (var child : new TreeMap<>(children).entrySet()) {
                out.writeUTF(child.getKey());
                writeType(out, child.getValue().resultType());
                out.writeBoolean(child.getValue().deadlineSafe());
                var parameters = child.getValue().entry().parameters();
                out.writeInt(parameters.size());
                for (var parameter : parameters) {
                    writeType(out, parameter.type());
                    out.writeBoolean(parameter.hasDefault());
                }
            }
            out.writeInt(requirements.literals().size());
            for (var literal : requirements.literals()) {
                out.writeUTF(literal.file());
                out.writeInt(literal.offset());
                out.writeInt(literal.bytes());
                out.writeInt(literal.bits());
            }
        }
        return bytes.toByteArray();
    }

    static ModuleFile decode(byte[] bytes) throws IOException {
        var in = reader(bytes);
        if (!VERSION.equals(in.readUTF())) throw new IOException("Incompatible module format");
        if (!com.relang.RuntimeIdentity.VERSION.equals(in.readUTF())) {
            throw new IOException("IncompatibleCode: compiled build changed");
        }
        EntryContract contract = null;
        var sourceName = "module.re";
        if (in.readBoolean()) {
            var module = in.readUTF();
            var selector = in.readUTF();
            if (!selector.startsWith(module + ".") || selector.length() == module.length() + 1) {
                throw new IOException("Invalid module selector");
            }
            var function = in.readUTF();
            var parameters = new ArrayList<EntryContract.Parameter>();
            for (int i = readCount(in); i > 0; i--) {
                boolean hasDefault = in.readBoolean();
                var binding = readBindingType(new String(readBytes(in), StandardCharsets.US_ASCII));
                parameters.add(new EntryContract.Parameter(binding.type(), hasDefault, binding.declarations()));
            }
            contract = new EntryContract(module, selector, function, parameters);
            sourceName = module.replace('.', '/') + ".relang";
        }
        var files = new HashMap<String, Source>();
        for (int i = readCount(in); i > 0; i--) {
            var name = in.readUTF();
            var text = new String(readBytes(in), StandardCharsets.UTF_8);
            if (files.put(name, Source.newBuilder("relang", text, name).build()) != null) {
                throw new IOException("Duplicate module source " + name);
            }
        }
        if (!files.containsKey(sourceName)) throw new IOException("Missing root source");
        var roots = new HashMap<String, RootCallTarget>();
        var count = readCount(in);
        for (int i = 0; i < count; i++) {
            var name = in.readUTF();
            var body = readBytes(in);
            var nodes = DurableRootGen.deserialize(null, BytecodeConfig.DEFAULT,
                    () -> reader(body), (ctx, data) -> readConstant(data, files));
            if (nodes.count() != 1 || roots.put(name, nodes.getNode(0).getCallTarget()) != null) {
                throw new IOException("Invalid root");
            }
        }
        if (!roots.containsKey(BytecodePlan.ENTRY)) throw new IOException("Missing entry");
        if (contract != null && !roots.containsKey(contract.function())) throw new IOException("Missing entry function");
        var points = new HashMap<Integer, BytecodeCompiler.ResumePoint>();
        var sites = readCount(in);
        for (int i = 0; i < sites; i++) {
            var id = in.readInt();
            var fn = in.readUTF();
            var callee = in.readUTF();
            if (in.readBoolean()) throw new IOException("Manual resume point is reserved");
            var location = readLocation(in, files);
            var slots = new ArrayList<Slot>();
            for (int j = readCount(in); j > 0; j--) {
                var index = in.readInt();
                var name = in.readUTF();
                slots.add(new Slot(index, name.isEmpty() ? null : name, readType(in)));
            }
            var site = new Site(id, location, List.copyOf(slots));
            var point = new BytecodeCompiler.ResumePoint(fn, callee.isEmpty() ? null : callee, site);
            if (id <= 0 || !roots.containsKey(fn) || (!callee.isEmpty() && !roots.containsKey(callee))
                    || points.put(id, point) != null) throw new IOException("Invalid resume point");
        }
        var savedDeclarations = readDeclarations(in);
        var resultType = readType(in);
        if (!(contract == null ? TransferRules.transferablePayload(resultType, savedDeclarations)
                : TransferRules.transferable(resultType, savedDeclarations))) {
            throw new IOException("Nontransferable result type");
        }
        var children = new HashMap<String, SpawnContract>();
        for (int i = readCount(in); i > 0; i--) {
            var name = in.readUTF();
            var result = readType(in);
            boolean safe = in.readBoolean();
            if (!roots.containsKey(name) || children.containsKey(name)
                    || !TransferRules.transferable(result, savedDeclarations)) throw new IOException("Invalid child entry");
            var parameters = new ArrayList<EntryContract.Parameter>();
            for (int j = readCount(in); j > 0; j--) {
                parameters.add(new EntryContract.Parameter(readType(in), in.readBoolean(), savedDeclarations));
            }
            children.put(name, new SpawnContract(new EntryContract("", name, name, parameters), result, safe));
        }
        var literals = new ArrayList<NumericRequirements.Literal>();
        for (int i = readCount(in); i > 0; i--) {
            var file = in.readUTF();
            var offset = in.readInt();
            var source = files.get(contract == null ? sourceName : file);
            if ((contract == null && !file.isEmpty()) || source == null || offset < 0 || offset >= source.getLength()) {
                throw new IOException("Invalid numeric literal location");
            }
            literals.add(new NumericRequirements.Literal(file, offset, in.readInt(), in.readInt()));
        }
        if (in.available() != 0) throw new IOException("Trailing data");
        try {
            var id = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            var sources = new TreeMap<String, String>();
            files.forEach((name, file) -> sources.put(name, file.getCharacters().toString()));
            return new ModuleFile(id, new BytecodeCompiler.Program(Map.copyOf(roots), Map.copyOf(points), savedDeclarations), contract,
                    Map.copyOf(sources), resultType, Map.copyOf(children), new NumericRequirements(literals));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void writeConstant(DataOutput out, Object value) throws IOException {
        switch (value) {
            case Integer i -> { out.writeByte(1); out.writeInt(i); }
            case Operator op -> { out.writeByte(3); out.writeUTF(op.name()); }
            case BinaryOperator op -> {
                out.writeByte(4);
                out.writeUTF(op.kind().name());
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
            case Source file -> { out.writeByte(8); out.writeUTF(file.getName()); }
            default -> {
                out.writeByte(7);
                writeBytes(out, StateValueCodec.toProto(value).toByteArray());
            }
        }
    }

    static Object readConstant(DataInput in, Map<String, Source> files) throws IOException {
        return switch (in.readUnsignedByte()) {
            case 1 -> in.readInt();
            case 2 -> throw new IOException("Manual suspension constant is reserved");
            case 3 -> Operator.valueOf(in.readUTF());
            case 4 -> {
                var kind = BinaryKind.valueOf(in.readUTF());
                var location = in.readBoolean() ? readLocation(in, files) : null;
                yield new BinaryOperator(kind, location);
            }
            case 5 -> readLocation(in, files);
            case 6 -> {
                var name = in.readUTF();
                var fields = new ArrayList<String>();
                for (int i = readCount(in); i > 0; i--) fields.add(in.readUTF());
                yield new RecordShape(name, List.copyOf(fields));
            }
            case 7 -> StateValueCodec.fromProto(LocalValue.parseFrom(readBytes(in)), null);
            case 8 -> readSource(in, files);
            default -> throw new IOException("Invalid constant type");
        };
    }

    private static void writeLocation(DataOutput out, SourceSection location) throws IOException {
        out.writeUTF(location.getSource().getName());
        out.writeInt(location.getCharIndex());
        out.writeInt(location.getCharLength());
    }

    private static Source readSource(DataInput in, Map<String, Source> files) throws IOException {
        var file = files.get(in.readUTF());
        if (file == null) throw new IOException("Unknown module source");
        return file;
    }

    private static SourceSection readLocation(DataInput in, Map<String, Source> files) throws IOException {
        var source = readSource(in, files);
        var start = in.readInt();
        var length = in.readInt();
        if (start < 0 || length < 0 || start > source.getLength() - length) {
            throw new IOException("Invalid module source range");
        }
        return source.createSection(start, length);
    }

    private static void writeType(DataOutput out, ReLangType type) throws IOException {
        switch (type) {
            case ReLangType.UnknownType(var candidates, var success) when success && candidates.isEmpty() ->
                    out.writeUTF("SuccessfulUnknown");
            case ReLangType.UnknownType(var candidates, var ignored) when !candidates.isEmpty() -> {
                out.writeUTF("Union");
                writeTypes(out, candidates);
            }
            case ReLangType.UserType t -> { out.writeUTF("Record"); out.writeUTF(t.name()); }
            case ReLangType.OptionalType t -> { out.writeUTF("Optional"); writeType(out, t.inner()); }
            case ReLangType.AwaitableType t -> { out.writeUTF("Awaitable"); writeType(out, t.inner()); }
            case ReLangType.ListType t -> { out.writeUTF("List"); writeType(out, t.element()); }
            case ReLangType.MapType t -> { out.writeUTF("Map"); writeType(out, t.key()); writeType(out, t.value()); }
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
            case "SuccessfulUnknown" -> new ReLangType.UnknownType(List.of(), true);
            case "Record" -> new ReLangType.UserType(in.readUTF());
            case "Optional" -> new ReLangType.OptionalType(readType(in));
            case "Awaitable" -> new ReLangType.AwaitableType(readType(in));
            case "List" -> new ReLangType.ListType(readType(in));
            case "Map" -> {
                var key = readType(in);
                if (!(key instanceof ReLangType.IntType || key instanceof ReLangType.StringType)) {
                    throw new IOException("Invalid map key type");
                }
                yield new ReLangType.MapType(key, readType(in));
            }
            case "Product" -> {
                var parts = readTypes(in);
                if (parts.size() != 2) throw new IOException("Expected two product component types");
                yield new ReLangType.ProductType(parts);
            }
            case "Union" -> ReLangType.union(readTypes(in));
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
