package dev.opencollab.paletter.recipes;

import dev.opencollab.paletter.Palette;
import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.vanilla.BedrockItems;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.ref.Reference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Memory guard of the recipes (as {@code MemoryBaselineTest} is Paletter's): what the recipes of one version retain while
 * held, what a {@link CraftingData} of them keeps, and that {@link VanillaRecipes#of} does not pin them once nobody holds
 * them. Measured as the heap in use after a full collection, in a JVM of its own with a serial collector that clears soft
 * references at every collection ({@code -XX:SoftRefLRUPolicyMSPerMB=0}), so what other tests loaded does not count. The
 * numbers are printed as {@code MEMORY} lines ({@code ./gradlew :paletter-recipes:test --tests '*RecipesMemoryTest' -i}).
 */
class RecipesMemoryTest {
    /**
     * The recipes of the newest version while held. Measured 3.8 MB (3,780,256 bytes) before the reader interned equal
     * values; raise only for a reason, and say so in the commit.
     */
    private static final long MAX_HELD_BYTES = 4_200_000;
    /**
     * A {@link CraftingData} of the newest version's recipes and mixes, kept once the {@link VanillaRecipes} are dropped: the
     * recipes it was given and the encoded packet. Not measured yet (estimated 5 to 6 MB): set it about 10% above the first
     * {@code MEMORY} line.
     */
    private static final long MAX_KEPT_BYTES = 8_000_000;
    /** What stays once every version was read and dropped: nothing but noise of the collector. */
    private static final long MAX_PINNED_BYTES = 500_000;

    @Test
    void recipesAreSmallAndNotPinned() throws IOException, InterruptedException {
        List<String> command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Xmx512m", "-XX:+UseSerialGC", "-XX:SoftRefLRUPolicyMSPerMB=0", "-cp", System.getProperty("java.class.path"),
            Measure.class.getName());
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try {
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            assertTrue(process.waitFor(120, TimeUnit.SECONDS), "the measuring JVM did not finish");
            if (process.exitValue() != 0) {
                fail("the measuring JVM failed: " + output);
            }
            String[] numbers = output.lines().reduce((first, second) -> second).orElseThrow().split(" ");
            long held = Long.parseLong(numbers[0]);
            long kept = Long.parseLong(numbers[1]);
            long pinned = Long.parseLong(numbers[2]);
            System.out.println("MEMORY recipes of the newest version held bytes=" + held + " (limit " + MAX_HELD_BYTES + ")");
            System.out.println("MEMORY a CraftingData of them kept bytes=" + kept + " (limit " + MAX_KEPT_BYTES + ")");
            System.out.println("MEMORY recipes of every version after they were dropped bytes=" + pinned + " (limit " + MAX_PINNED_BYTES + ")");
            assertTrue(held <= MAX_HELD_BYTES, "held " + held);
            assertTrue(kept <= MAX_KEPT_BYTES, "kept " + kept);
            assertTrue(pinned <= MAX_PINNED_BYTES, "pinned " + pinned);
        } finally {
            process.destroyForcibly();
        }
    }

    /**
     * The measuring JVM: prints the bytes the newest version's recipes retain while held, what a {@link CraftingData} of
     * them keeps, and what stays once all are dropped.
     */
    public static final class Measure {
        public static void main(String[] args) {
            // What is shared with everything else is loaded before the baseline: the data source's version index, the
            // vanilla constants the recipes' items are (linked to the newest data, about 8 MB, for the life of the JVM), and a
            // palette to encode them for, with what a first encoding builds in it
            List<DataVersion> versions = VanillaRecipes.versions();
            BedrockItems.STICK.variants();
            DataVersion newest = versions.getLast();
            Palette palette = Paletter.builder().behaviour(false).protocols(newest.protocolVersion()).build().palette(newest.protocolVersion());
            craftingData(palette, VanillaRecipes.of(newest));
            long base = used();
            VanillaRecipes held = VanillaRecipes.of(newest);
            long withHeld = used();
            if (held.recipes().isEmpty()) {
                throw new IllegalStateException("no recipes");
            }
            CraftingData kept = craftingData(palette, held);
            held = null;
            long withKept = used();
            if (kept.recipe(1) == null) {
                throw new IllegalStateException("no recipe encoded");
            }
            kept = null;
            for (DataVersion version : versions) {
                VanillaRecipes.of(version);
            }
            // A soft reference is cleared by a collection after the one that saw it last used: what is left is pinned
            long after = used();
            Reference.reachabilityFence(palette);
            System.out.println((withHeld - after) + " " + (withKept - after) + " " + Math.max(0, after - base));
        }

        private static CraftingData craftingData(Palette palette, VanillaRecipes recipes) {
            return CraftingData.builder(palette).recipes(recipes.recipes()).potionMixes(recipes.potionMixes())
                .containerMixes(recipes.containerMixes()).build();
        }

        private static long used() {
            for (int i = 0; i < 4; i++) {
                System.gc();
            }
            Runtime runtime = Runtime.getRuntime();
            return runtime.totalMemory() - runtime.freeMemory();
        }
    }
}
