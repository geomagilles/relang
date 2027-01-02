package com.relang.worker;

import com.relang.launcher.LaunchTarget;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.ResourceDiagnostic;
import com.relang.proto.StepProtos.StepResponse;
import org.postgresql.ds.PGSimpleDataSource;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Set;

import static java.lang.System.currentTimeMillis;

/** One trusted module per database and destination pair. */
public final class WorkerLauncher {
    private static final String HELP = """
            relang-worker start FILE --id ID --database DB
            relang-worker run FILE --database DB [--echo] [--once]
            relang-worker inspect ID --database DB

            DB: sqlite:PATH or postgresql (set RELANG_POSTGRES_URL to a JDBC URL)
            start/run: [--queue sqlite|pgmq|kafka|rabbitmq] [--prefix NAME] [--entry NAME] [--root DIR]
            Kafka uses RELANG_KAFKA_BOOTSTRAP. RabbitMQ uses RELANG_RABBITMQ_URI.
            --echo consumes commands locally for echo-only demonstrations.
            --once performs one polling cycle and exits (unavailable with Kafka).""";

    private WorkerLauncher() {}

    public static void main(String[] args) {
        try {
            if (args.length == 1 && Set.of("-h", "--help").contains(args[0])) {
                System.out.println(HELP);
                return;
            }
            execute(args);
        } catch (Exception error) {
            System.err.println("relang-worker: " + error.getMessage());
            System.exit(1);
        }
    }

    private static String environment(String key) {
        var value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Set " + key);
        return value;
    }

    private static WorkerDatabase database(String url, boolean inspect) {
        if (url.equals("postgresql")) {
            var source = new PGSimpleDataSource();
            source.setURL(environment("RELANG_POSTGRES_URL"));
            return new WorkerDatabase(source);
        }
        if (!url.startsWith("sqlite:") || url.length() == 7) throw new IllegalArgumentException(HELP);
        var path = Path.of(url.substring(7)).toAbsolutePath();
        if (inspect && !Files.isRegularFile(path)) throw new IllegalArgumentException("Missing database");
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + path);
        return new WorkerDatabase(source);
    }

    private record Queues(WorkerDatabase db, String type, String prefix) {
        Transport open(String destination) throws Exception {
            var name = prefix + "_" + destination;
            var visibility = Duration.ofSeconds(30);
            return switch (type) {
                case "sqlite" -> new SqliteTransport(db, name, visibility, 8);
                case "pgmq" -> new PgmqTransport(db, name, visibility, 8);
                case "kafka" -> new KafkaTransport(environment("RELANG_KAFKA_BOOTSTRAP"), name, name, 8);
                case "rabbitmq" -> new RabbitTransport(environment("RELANG_RABBITMQ_URI"), name, 8);
                default -> throw new IllegalArgumentException(HELP);
            };
        }
    }

    static void execute(String[] args) throws Exception {
        if (args.length < 2 || args[1].startsWith("-")) throw new IllegalArgumentException(HELP);
        var allowed = switch (args[0]) {
            case "start" -> Set.of("--database", "--id", "--queue", "--prefix", "--entry", "--root");
            case "run" -> Set.of("--database", "--queue", "--prefix", "--entry", "--root", "--echo", "--once");
            case "inspect" -> Set.of("--database");
            default -> throw new IllegalArgumentException(HELP);
        };
        var options = new HashMap<String, String>();
        for (int i = 2; i < args.length; i++) {
            var option = args[i];
            if (!allowed.contains(option) || options.containsKey(option)) throw new IllegalArgumentException(HELP);
            if (option.equals("--once") || option.equals("--echo")) {
                options.put(option, "true");
            } else {
                if (++i == args.length || args[i].startsWith("-") || args[i].isBlank())
                    throw new IllegalArgumentException(HELP);
                options.put(option, args[i]);
            }
        }
        var url = options.getOrDefault("--database", "");
        boolean inspect = args[0].equals("inspect");
        if (inspect) {
            var db = database(url, true);
            var report = db.transaction(connection -> {
                var text = new StringBuilder();
                WorkerJournal.check(connection);
                var saved = new WorkerStore(db).load(connection, args[1]);
                if (saved.isPresent()) {
                    var state = saved.get().state();
                    text.append("%s revision=%d status=%s%n".formatted(args[1], saved.get().revision(), state.getPositionCase()));
                    text.append(blockers(args[1], saved.get()));
                    if (state.hasResult()) text.append(state.getResult());
                }
                text.append(diagnose(connection, args[1], null));
                if (text.isEmpty()) {
                    throw new IllegalArgumentException("No committed execution for this ID");
                }
                return text;
            });
            System.out.print(report);
            return;
        }
        boolean sqlite = url.startsWith("sqlite:");
        var type = options.getOrDefault("--queue", sqlite ? "sqlite" : "pgmq");
        var prefix = options.getOrDefault("--prefix", "relang");
        if (!(sqlite ? type.equals("sqlite") : Set.of("pgmq", "kafka", "rabbitmq").contains(type))
                || !prefix.matches("[a-z][a-z0-9_]{0,37}")) throw new IllegalArgumentException(HELP);
        if (type.equals("kafka") && options.containsKey("--once")) {
            throw new IllegalArgumentException("Kafka requires a continuous listener. Remove --once.");
        }
        var id = options.get("--id");
        if (args[0].equals("start") && id == null) throw new IllegalArgumentException(HELP);
        if (id != null && WorkerChildren.reservedId(id)) {
            throw new IllegalArgumentException("Reserved child execution identity");
        }
        var file = Path.of(args[1]);
        var module = LaunchTarget.resolve(file, options.get("--root"), options.get("--entry")).compileStep(file);
        var db = database(url, false);
        db.migrate();
        var loop = new WorkerLoop(db, module);
        var queues = new Queues(db, type, prefix);
        try (var events = queues.open("events")) {
            if (id != null) {
                var start = WorkerLoop.event(id, "start", StepRequest.newBuilder().setStart(id).build());
                events.publish(id, start.encode());
                System.out.println("Queued Start for " + id);
                return;
            }
            try (var commands = queues.open("commands")) {
                do {
                    cycle(db, loop, events, commands, options.containsKey("--echo"));
                } while (!options.containsKey("--once") && !Thread.currentThread().isInterrupted());
            }
        }
    }

    private static String limit(String id, ResourceDiagnostic reason) {
        return "%s ResourceLimit kind=%s bound=%s disposition=%s%n".formatted(id, reason.getKind(),
                Long.toUnsignedString(reason.getBound()), reason.getDisposition());
    }

    private static String blockers(String id, WorkerStore.Snapshot saved) {
        var blockers = saved.state().getBlockersList();
        return blockers.isEmpty() ? "" : "%s blockers=%s%n".formatted(id, blockers);
    }

    /** Report a selected input once, or all retained refusals during inspection. */
    private static String diagnose(Connection connection, String id, String record)
            throws SQLException {
        var query = """
                SELECT i.record_id, 'REJECTED', q.reason
                FROM worker_inbox i JOIN worker_quarantine q ON i.payload = q.frame
                WHERE i.execution_id = ? AND i.rejected = 1
                UNION ALL
                SELECT record_id, 'STALLED', reason FROM worker_stalled WHERE execution_id = ?
                """;
        var text = new StringBuilder();
        try (var sql = connection.prepareStatement(query)) {
            sql.setString(1, id);
            sql.setString(2, id);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) {
                    if (record != null && !record.equals(rows.getString(1))) continue;
                    text.append("%s input=%s %s %s%n".formatted(
                            id, rows.getString(1), rows.getString(2), rows.getString(3)));
                }
            }
        }
        WorkerJournal.limit(connection, id).ifPresent(reason -> text.append(limit(id, reason)));
        WorkerPolicy.error(connection, id).ifPresent(error -> text.append(
                "%s InvalidPolicy family=%s operation=%s setting=%s%n".formatted(
                        id, error.getFamily(), error.getOperation(), error.getSetting())));
        return text.toString();
    }

    private static void cycle(WorkerDatabase db, WorkerLoop loop, Transport events, Transport commands, boolean echo) throws Exception {
        var delivery = events.poll(Duration.ofMillis(100));
        if (delivery.isPresent()) {
            var digest = WorkerJournal.digest(delivery.get().frame());
            loop.receive(delivery.get(), currentTimeMillis());
            // Admission can quarantine malformed frames before they have an execution or inbox row.
            String reason = db.transaction(c -> {
                try (var sql = c.prepareStatement("SELECT reason FROM worker_quarantine WHERE digest = ?")) {
                    sql.setString(1, digest);
                    try (var rows = sql.executeQuery()) {
                        return rows.next() ? rows.getString(1) : null;
                    }
                }
            });
            if (reason != null) System.err.printf("Quarantined frame %s: %s%n", digest, reason);
        }
        loop.enqueueDue(currentTimeMillis(), 100);
        for (var id : loop.pendingExecutions()) {
            var selected = loop.select(id, currentTimeMillis());
            if (selected.isPresent()) {
                var response = loop.advanceSelected(id, selected.get());
                if (response.isEmpty() || response.get().hasResourceLimit() || response.get().hasInvalidPolicy()
                        || response.get().getState().getBlockersCount() > 0) {
                    String report = db.transaction(c -> diagnose(c, id, selected.get().id())
                            + new WorkerStore(db).load(c, id).map(saved -> blockers(id, saved)).orElse(""));
                    System.err.print(report);
                    response.filter(StepResponse::hasResourceLimit)
                            .ifPresent(step -> System.err.print(limit(id, step.getResourceLimit())));
                }
            }
            loop.children().poll(id, currentTimeMillis());
            loop.enqueueMatch(id, currentTimeMillis());
            loop.relay(id, commands, currentTimeMillis());
        }
        if (echo) {
            var command = commands.poll(Duration.ofMillis(50));
            if (command.isPresent()) {
                var reply = WorkerLoop.echo(Envelope.decode(command.get().frame()));
                events.publish(reply.executionId(), reply.encode());
                command.get().ack();
            }
        }
    }
}
