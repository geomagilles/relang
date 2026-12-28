import com.relang.bytecode.BytecodeExperiment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

class BenchmarkSyntaxTest {
    @Test
    void generatedBranchesParseAndResume(@TempDir Path directory) throws Exception {
        // Exercise the generated programs without asserting timing or requiring a native launcher.
        for (var workload : new String[]{"dispatch", "branches"}) {
            BackendBenchmark.main(new String[]{workload, "1", "0", directory.resolve(workload + ".pb").toString()});
        }
        BytecodeExperiment.main(new String[]{"dispatch", "1"});
    }
}
