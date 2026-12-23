package dev.opencollab.paletter.tools.model.infer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FindingsTest {
    @Test
    void differingBitsWithTheTopBitSetAreRead(@TempDir Path root) throws Exception {
        // FormatSweep writes Long.toBinaryString, which gives 64 digits for a negative xor (the format sweep of BDS 1.26.71.1)
        Path sweep = root.resolve(dev.opencollab.paletter.tools.Layout.BDS).resolve("1.0.0.0/spec-format/format-sweep.json");
        Files.createDirectories(sweep.getParent());
        Files.writeString(sweep, "{\"components\":{\"c\":{\"k\":{\"formats\":{\"1.21.0\":{\"differs\":{\"a.leaf\":{\"differingBits\":\""
            + Long.toBinaryString(-2L) + "\"}}}}}}}}");
        assertEquals(Map.of("c leaf", -2L), Findings.formatDependentBits(root));
    }
}
