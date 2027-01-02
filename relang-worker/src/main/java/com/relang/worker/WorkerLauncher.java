package com.relang.worker;

import com.relang.launcher.LaunchTarget;
import com.relang.proto.StepProtos.StepRequest;
import org.postgresql.ds.PGSimpleDataSource;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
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
            --once performs one polling cycle and exits.""";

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
        var db = database(url, inspect);
        if (inspect) {
            var saved = new WorkerStore(db).load(args[1]).orElseThrow(() ->
                    new IllegalArgumentException("No committed execution for this ID"));
            var state = saved.state();
            System.out.printf("%s revision=%d status=%s%n", args[1], saved.revision(), state.getPositionCase());
            if (state.hasResult()) System.out.print(state.getResult());
            return;
        }
        boolean sqlite = url.startsWith("sqlite:");
        var type = options.getOrDefault("--queue", sqlite ? "sqlite" : "pgmq");
        var prefix = options.getOrDefault("--prefix", "relang");
        if (!(sqlite ? type.equals("sqlite") : Set.of("pgmq", "kafka", "rabbitmq").contains(type))
                || !prefix.matches("[a-z][a-z0-9_]{0,37}")) throw new IllegalArgumentException(HELP);
        var id = options.get("--id");
        if (args[0].equals("start") && id == null) throw new IllegalArgumentException(HELP);
        var file = Path.of(args[1]);
        var module = LaunchTarget.resolve(file, options.get("--root"), options.get("--entry")).compileStep(file);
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
                    cycle(loop, events, commands, options.containsKey("--echo"));
                } while (!options.containsKey("--once") && !Thread.currentThread().isInterrupted());
            }
        }
    }

    private static void cycle(WorkerLoop loop, Transport events, Transport commands, boolean echo) throws Exception {
        var delivery = events.poll(Duration.ofMillis(100));
        if (delivery.isPresent()) loop.receive(delivery.get(), currentTimeMillis());
        loop.enqueueDue(currentTimeMillis(), 100);
        for (var id : loop.pendingExecutions()) {
            loop.advance(id, currentTimeMillis());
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
