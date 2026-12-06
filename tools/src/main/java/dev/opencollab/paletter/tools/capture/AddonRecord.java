package dev.opencollab.paletter.tools.capture;

import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.Json;
import dev.opencollab.paletter.tools.Layout;
import dev.opencollab.paletter.tools.Versions;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.acquire.BuildNumber;
import dev.opencollab.paletter.tools.capture.addon.AddonGenerator;
import dev.opencollab.paletter.tools.capture.addon.FixedAddons;
import dev.opencollab.paletter.tools.capture.behaviour.BehaviourProbe;
import dev.opencollab.paletter.tools.capture.client.PaletteIds;
import dev.opencollab.paletter.tools.capture.shape.ShapeAddon;
import dev.opencollab.paletter.tools.capture.shape.ShapeProbe;
import dev.opencollab.paletter.tools.model.Fixtures;
import dev.opencollab.paletter.tools.model.Model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Which add-on made each capture of a build: {@code data/bds/<build>/addons.json} holds, per capture, the sha256 of the add-on as
 * the tools generate it for that build and the tools commit. When today's tools generate another add-on for the build, the
 * capture is stale and the build is recaptured. Files a run derives from the BDS install itself (the potion loot tables of the
 * dump, the format sweep's key evidence, the beta module of the behaviour dump, the anchors of the voxel shape probe) are not
 * part of the hash: they change with the build, not with the tools.
 */
public final class AddonRecord {
    public static final String FILE = "addons.json";

    /** The captures made with an add-on of the tools, by the path of their output in {@code data/bds/<build>}. */
    public enum Kind {
        SPEC("spec"),
        SPEC_EXPERIMENTS(ExperimentOverlay.DIRECTORY),
        SPEC_FORMAT("spec-format"),
        SPEC_GATING("spec-gating"),
        SPEC_KEYS(SpecCaptureOptions.Mode.KEYS.directory()),
        SCRIPT_DUMP("dump.json.gz"),
        EXPERIMENTS("experiments.json"),
        BEHAVIOUR_DUMP("behaviour-dump.json.gz"),
        BEHAVIOUR_PROBE("behaviour-probe"),
        PALETTE_PROBE("vanilla/" + PaletteIds.FILE),
        VOXEL_SHAPES(ShapeProbe.DIRECTORY),
        CREATIVE_PROBE("creative-probe"),
        CREATIVE_LARGE("creative-large"),
        CREATIVE_FILE_ORDER("creative-probe-file-order"),
        OVERRIDE("override"),
        PERMUTATION_TAGS("permutation-tags");

        /** The output of the capture, relative to the build's directory; also its key in {@link #FILE}. */
        public final String path;

        Kind(String path) {
            this.path = path;
        }

        /** The add-on today's tools generate for this capture of a build, as files by their path in the add-on. */
        Map<String, byte[]> addon(Path root, String build) throws IOException {
            Path model = root.resolve(Layout.MODEL);
            return switch (this) {
                case SPEC, SPEC_EXPERIMENTS -> written(out -> spec(model, build).write(out));
                // The format sweep and the key probe add their variants from the BDS install: the base is what the tools give
                case SPEC_FORMAT, SPEC_KEYS -> written(out -> specBase(model, build).write(out));
                case SPEC_GATING -> written(out -> {
                    AddonGenerator generator = specBase(model, build);
                    GatingCapture.plan(generator, specFormat(model, build));
                    generator.write(out);
                });
                case SCRIPT_DUMP, EXPERIMENTS -> files(root.resolve(Layout.DUMP_ADDON));
                case BEHAVIOUR_DUMP -> files(root.resolve(Layout.BEHAVIOUR_DUMP_ADDON));
                case BEHAVIOUR_PROBE -> {
                    Map<String, byte[]> files = files(root.resolve(Layout.PROBE_ADDON));
                    BehaviourProbe.blockFiles(root, build).forEach((path, content) -> files.put(path, content.getBytes(StandardCharsets.UTF_8)));
                    yield files;
                }
                case PALETTE_PROBE -> files(root.resolve(Layout.PALETTE_PROBE_ADDON));
                case VOXEL_SHAPES -> written(out -> {
                    String format = AddonGenerator.formatVersionFor(FixedAddons.FORMAT_VERSION, build);
                    ShapeAddon.write(out, format, "[" + format.replace(".", ", ") + "]");
                });
                case CREATIVE_PROBE -> written(out -> FixedAddons.writeCreative(out, AddonGenerator.formatVersionFor(FixedAddons.FORMAT_VERSION, build)));
                case CREATIVE_LARGE -> written(FixedAddons::writeCreativeLarge);
                case CREATIVE_FILE_ORDER -> written(FixedAddons::writeCreativeFileOrder);
                case OVERRIDE -> packs(root.resolve(Layout.OVERRIDE_ADDON));
                case PERMUTATION_TAGS -> packs(root.resolve(Layout.PERMUTATION_TAGS_ADDON));
            };
        }
    }

    /** One capture's record. */
    public record Entry(String sha256, String commit) {
    }

    /** Why a build is recaptured: the captures without a record and those made with another add-on than today's. */
    public record Stale(String build, List<String> noRecord, List<String> olderAddon) {
        /** The row of the update report. */
        public String reason() {
            List<String> parts = new ArrayList<>();
            if (!olderAddon.isEmpty()) {
                parts.add("captured with an older add-on (" + String.join(", ", olderAddon) + ")");
            }
            if (!noRecord.isEmpty()) {
                parts.add("no add-on record (" + String.join(", ", noRecord) + ")");
            }
            return String.join("; ", parts) + ": recapture";
        }
    }

    private AddonRecord() {
    }

    /**
     * The captures of a build directory that a run wrote: a file under their output modified since the run started, or staged by it
     * (an update stages a capture that came out the same without writing it again).
     *
     * @param staged files the run staged into the directory, absolute
     */
    public static List<Kind> written(Path directory, Instant since, Collection<Path> staged) throws IOException {
        List<Kind> kinds = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            Path output = directory.resolve(kind.path).toAbsolutePath().normalize();
            if (staged.stream().anyMatch(path -> path.toAbsolutePath().normalize().startsWith(output)) || modifiedSince(output, since)) {
                kinds.add(kind);
            }
        }
        return kinds;
    }

    private static boolean modifiedSince(Path output, Instant since) throws IOException {
        if (!Files.exists(output)) {
            return false;
        }
        FileTime time = FileTime.from(since);
        try (Stream<Path> files = Files.walk(output)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                if (Files.getLastModifiedTime(file).compareTo(time) >= 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Records the add-on of the captures a run wrote into a build directory (the build's own in {@code data/bds}, or the directory
     * of a recapture leg), with today's add-on of the build and the tools commit.
     */
    public static void record(Path root, Path directory, String build, Collection<Kind> kinds) throws IOException {
        if (kinds.isEmpty()) {
            return;
        }
        Map<String, Entry> entries = read(directory);
        String commit = commit(root);
        for (Kind kind : kinds) {
            entries.put(kind.path, new Entry(sha256(kind.addon(root, build)), commit));
        }
        write(directory, entries);
        System.out.println("Recorded the add-on of " + kinds.stream().map(k -> k.path).toList() + " in " + directory.resolve(FILE));
    }

    /**
     * Records the add-on a capture was made with when the command was given it ({@code update creative-probe --addon}), rather
     * than generating it.
     *
     * @param addon the add-on's directory
     */
    public static void record(Path root, Path directory, Kind kind, Path addon) throws IOException {
        Map<String, Entry> entries = read(directory);
        entries.put(kind.path, new Entry(sha256(packs(addon)), commit(root)));
        write(directory, entries);
    }

    /** The capture whose output is {@code out}, in the directory of a build; null if it is none of them. */
    public static Kind ofOutput(Path directory, Path out) {
        for (Kind kind : Kind.values()) {
            if (directory.resolve(kind.path).toAbsolutePath().normalize().equals(out.toAbsolutePath().normalize())) {
                return kind;
            }
        }
        return null;
    }

    /** {@link #record} of what a run that started at {@code since} wrote into the build directory. */
    public static void recordWritten(Path root, Path directory, String build, Instant since) throws IOException {
        record(root, directory, build, written(directory, since, List.of()));
    }

    /** {@link #recordWritten} for the build's own directory in {@code data/bds}. */
    public static void recordWritten(Path root, String build, Instant since) throws IOException {
        recordWritten(root, BdsDistribution.inside(root.resolve(Layout.BDS), build), build, since);
    }

    /** The records of a build directory, by capture. */
    public static Map<String, Entry> read(Path directory) throws IOException {
        Map<String, Entry> entries = new TreeMap<>();
        Path file = directory.resolve(FILE);
        if (Files.isRegularFile(file)) {
            JsonObject json = Json.object(file);
            json.entrySet().stream().filter(e -> e.getValue().isJsonObject()).forEach(e -> {
                JsonObject entry = e.getValue().getAsJsonObject();
                entries.put(e.getKey(), new Entry(entry.get("sha256").getAsString(), entry.get("commit").getAsString()));
            });
        }
        return entries;
    }

    private static void write(Path directory, Map<String, Entry> entries) throws IOException {
        JsonObject json = new JsonObject();
        json.addProperty("_generated", "Written by the captures (tools, AddonRecord): the add-on each capture of this build was made with. "
            + "Do not edit by hand");
        new TreeMap<>(entries).forEach((path, entry) -> {
            JsonObject value = new JsonObject();
            value.addProperty("sha256", entry.sha256());
            value.addProperty("commit", entry.commit());
            json.add(path, value);
        });
        Files.createDirectories(directory);
        Files.writeString(directory.resolve(FILE), Json.PRETTY.toJson(json) + "\n");
    }

    /** The builds of {@code data/bds} with a capture that today's tools would make with another add-on, oldest first. */
    public static List<Stale> stale(Path root) throws IOException {
        Path bds = root.resolve(Layout.BDS);
        List<Stale> stale = new ArrayList<>();
        if (!Files.isDirectory(bds)) {
            return stale;
        }
        List<Path> builds;
        try (Stream<Path> dirs = Files.list(bds)) {
            builds = dirs.filter(Files::isDirectory).filter(dir -> BuildNumber.isBuild(dir.getFileName().toString()))
                .sorted((a, b) -> Versions.compare(a.getFileName().toString(), b.getFileName().toString())).toList();
        }
        // The experiment runs of the spec capture use its add-on: generated once
        Map<String, String> hashes = new LinkedHashMap<>();
        for (Path dir : builds) {
            String build = dir.getFileName().toString();
            Map<String, Entry> entries = read(dir);
            List<String> noRecord = new ArrayList<>();
            List<String> older = new ArrayList<>();
            for (Kind kind : Kind.values()) {
                if (!Files.exists(dir.resolve(kind.path))) {
                    continue;
                }
                Entry entry = entries.get(kind.path);
                if (entry == null) {
                    noRecord.add(kind.path);
                } else if (!entry.sha256().equals(sha256(kind == Kind.SPEC_EXPERIMENTS ? Kind.SPEC : kind, root, build, hashes))) {
                    older.add(kind.path);
                }
            }
            if (!noRecord.isEmpty() || !older.isEmpty()) {
                stale.add(new Stale(build, noRecord, older));
            }
        }
        return stale;
    }

    private static String sha256(Kind kind, Path root, String build, Map<String, String> hashes) throws IOException {
        String key = kind + " " + build;
        String hash = hashes.get(key);
        if (hash == null) {
            hash = sha256(kind.addon(root, build));
            hashes.put(key, hash);
        }
        return hash;
    }

    /**
     * The sha256 of an add-on: its files sorted by path, each as its path, its length and its bytes. Line endings count as
     * {@code \n}, so a checkout with CRLF hashes the same.
     */
    static String sha256(Map<String, byte[]> files) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Map.Entry<String, byte[]> file : new TreeMap<>(files).entrySet()) {
                byte[] content = new String(file.getValue(), StandardCharsets.ISO_8859_1).replace("\r\n", "\n").getBytes(StandardCharsets.ISO_8859_1);
                digest.update(file.getKey().getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(Long.toString(content.length).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(content);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The packs of a hand-written add-on ({@code behavior_pack}, {@code resource_pack}), without its README. */
    static Map<String, byte[]> packs(Path addon) throws IOException {
        Map<String, byte[]> files = files(addon);
        files.keySet().removeIf(path -> !path.startsWith("behavior_pack/") && !path.startsWith("resource_pack/"));
        return files;
    }

    /** The files of a directory by their path in it (forward slashes). */
    static Map<String, byte[]> files(Path directory) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (Stream<Path> walk = Files.walk(directory)) {
            for (Path file : walk.filter(Files::isRegularFile).toList()) {
                files.put(directory.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
            }
        }
        return files;
    }

    private interface Writer {
        void write(Path out) throws IOException;
    }

    /** What a writer writes, written into a zip file system: one file instead of thousands, which a virus scanner slows down. */
    private static Map<String, byte[]> written(Writer writer) throws IOException {
        Path directory = Files.createTempDirectory("paletter-addon-");
        Path zip = directory.resolve("addon.zip");
        try {
            try (FileSystem fs = FileSystems.newFileSystem(zip, Map.of("create", "true"))) {
                Path out = fs.getPath("/addon");
                Files.createDirectories(out);
                writer.write(out);
                return files(out);
            }
        } finally {
            BdsDistribution.deleteRecursively(directory);
        }
    }

    private static Fixtures fixtures(Path model, String build) throws IOException {
        return SpecCapture.fixtures(model, build, null);
    }

    private static String specFormat(Path model, String build) throws IOException {
        return AddonGenerator.formatVersionFor(fixtures(model, build).formatVersion, build);
    }

    private static AddonGenerator spec(Path model, String build) throws IOException {
        return new AddonGenerator(Model.read(model.resolve("components.json")), fixtures(model, build), specFormat(model, build));
    }

    private static AddonGenerator specBase(Path model, String build) throws IOException {
        return AddonGenerator.empty(Model.read(model.resolve("components.json")), fixtures(model, build), specFormat(model, build));
    }

    /** The tools commit: the workflow's, else the checkout's HEAD; {@code unknown} outside a git checkout. */
    static String commit(Path root) {
        String sha = System.getenv("GITHUB_SHA");
        if (sha != null && !sha.isBlank()) {
            return sha;
        }
        try {
            Process git = new ProcessBuilder("git", "-C", root.toString(), "rev-parse", "HEAD").redirectErrorStream(true).start();
            String out = new String(git.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            return git.waitFor() == 0 && out.matches("[0-9a-f]{40}") ? out : "unknown";
        } catch (IOException e) {
            return "unknown";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "unknown";
        }
    }
}
