package dev.opencollab.paletter.internal.vanilla;

import org.junit.jupiter.api.Test;

import java.lang.ref.SoftReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

/** The generated block definitions are built once, however many versions load them at the same time. */
class VanillaBlocksTest {
    private static final int THREADS = 8;

    @Test
    void parallelCallersShareOneBuild() throws Exception {
        Field cache = VanillaBlocks.class.getDeclaredField("cache");
        cache.setAccessible(true);
        cache.set(null, new SoftReference<>(null));
        CyclicBarrier start = new CyclicBarrier(THREADS);
        List<Callable<Map<String, BlockDefinitions>>> calls = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            calls.add(() -> {
                start.await();
                return VanillaBlocks.all();
            });
        }
        try (ExecutorService executor = Executors.newFixedThreadPool(THREADS)) {
            List<Future<Map<String, BlockDefinitions>>> results = executor.invokeAll(calls);
            Map<String, BlockDefinitions> first = results.getFirst().get();
            assertFalse(first.isEmpty(), "the generated definitions are on the test classpath");
            for (Future<Map<String, BlockDefinitions>> result : results) {
                assertSame(first, result.get());
            }
        }
    }
}
