package dev.opencollab.paletter.tools.capture.bds;

import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.acquire.BdsRunner;
import dev.opencollab.paletter.tools.acquire.BdsServer;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * BDS's documentation generator: with a {@code test_config.json} next to the executable BDS writes its metadata ({@code docs/}:
 * the JSON schemas of every data-driven file, vanilla data lists, Script API modules) after it starts, and stops by itself.
 * See {@code docs/data-pipeline.md}.
 */
public final class BdsDocGen {
    private BdsDocGen() {
    }

    /** Runs the generator on the extracted server (a start of its own, because BDS stops) and returns the {@code docs} directory. */
    public static Path generate(Path server, Path log, int timeout, int port) throws IOException, InterruptedException {
        BdsRunner.configure(server, port);
        Path config = server.resolve("test_config.json");
        try (BdsServer bds = new BdsServer(server, false)) {
            Files.writeString(config, "{\"generate_documentation\": true}");
            bds.start(log);
            if (bds.await(line -> line.contains("Server stop requested."), timeout) == null) {
                throw new IOException("BDS did not generate its documentation within " + timeout + "s; see " + log);
            }
        } finally {
            // The file makes BDS stop right after it starts
            Files.deleteIfExists(config);
        }
        return server.resolve("docs");
    }

    /**
     * The docs of a build: the ones kept in the cache ({@link #kept}), else generated on the extracted server and kept. The
     * generator's output depends on the build alone, so a kept tree stands for another run.
     */
    public static Path docs(Path server, Path cache, String build, Path log, int timeout, int port) throws IOException, InterruptedException {
        Path kept = kept(cache, build);
        return Files.isDirectory(kept) ? kept : keep(generate(server, log, timeout, port), cache, build);
    }

    /**
     * The protocol and game version BDS stamps into every file of {@code json_schemas/protocol} ({@code "x-protocol-version": 2259,
     * "x-minecraft-version": "1.26.70-beta.26"}). Each equals the protocol the build speaks: checked against the captures of
     * 1.26.36.1 (1001), 1.26.45.1 (2169), 1.26.52.3 (2193), 1.26.63.1 (2225) and 1.26.70.26 (2259), {@code spec/capture.json}.
     *
     * @throws IOException when the directory has no such file, a file has no stamp, or two files disagree
     */
    public static Stamp stamp(Path docs) throws IOException {
        Path dir = docs.resolve("json_schemas").resolve("protocol");
        if (!Files.isDirectory(dir)) {
            throw new IOException("BDS's documentation generator wrote no " + docs.relativize(dir));
        }
        List<Path> files;
        try (Stream<Path> list = Files.list(dir)) {
            files = list.filter(file -> file.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        Stamp stamp = null;
        for (Path file : files) {
            JsonObject json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!json.has("x-protocol-version") || !json.has("x-minecraft-version")) {
                throw new IOException(file.getFileName() + " has no x-protocol-version or x-minecraft-version");
            }
            Stamp own = new Stamp(json.get("x-protocol-version").getAsInt(), json.get("x-minecraft-version").getAsString());
            if (stamp != null && !stamp.equals(own)) {
                throw new IOException("the protocol schemas disagree: " + stamp + " and " + own + " (" + file.getFileName() + ")");
            }
            stamp = own;
        }
        if (stamp == null) {
            throw new IOException("no protocol schema in " + dir);
        }
        return stamp;
    }

    /** What the docs of a build say it is ({@link #stamp}). */
    public record Stamp(int protocol, String minecraftVersion) {
    }

    /** Where {@link #keep} puts the docs of a build. */
    public static Path kept(Path cache, String build) {
        return cache.resolve("docgen").resolve(build);
    }

    /**
     * Moves the generated tree out of the server directory into {@code <cache>/docgen/<build>}: the raw tree stays in the cache
     * (it has Mojang's text, 64 MB); only the extract of its facts is committed.
     */
    public static Path keep(Path docs, Path cache, String build) throws IOException {
        Path kept = kept(cache, build);
        if (docs.toAbsolutePath().normalize().equals(kept.toAbsolutePath().normalize())) {
            return kept;
        }
        BdsDistribution.deleteRecursively(kept);
        Files.createDirectories(kept.getParent());
        Files.move(docs, kept);
        return kept;
    }
}
