package dev.opencollab.paletter.tools.pipeline;

import dev.opencollab.paletter.tools.acquire.ZipChecksums;
import dev.opencollab.paletter.tools.acquire.BuildHistory;
import dev.opencollab.paletter.tools.verify.Report;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.importer.Importer;
import dev.opencollab.paletter.tools.acquire.BuildNumber;
import dev.opencollab.paletter.tools.Layout;
import dev.opencollab.paletter.tools.Versions;
import dev.opencollab.paletter.tools.capture.client.Capture;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * What a run of {@link Update} shares between its stages: where it reads and writes, its options, the report and what it
 * would write ({@link #stage}), which is compared with the repository or copied into it at the end.
 */
public final class UpdateContext {
    public final Path root;
    public final Path resources;
    public final Path bdsData;
    public final UpdateOptions options;
    public final boolean preview;
    public final boolean verifyOnly;
    final boolean keepServer;
    public final int port;
    public final int timeout;
    /**
     * {@code --against <build>}: a history check of an earlier or later build ({@link BuildHistory}). Its captures are
     * compared with the committed captures of that build instead of the newest ones, and only {@code data/bds/<this
     * build>} is written (when anything differs); bundled data, constants, the content log and the model stay as they are.
     * Set by {@link #hotfixOf} too.
     */
    public String against;
    /**
     * The build a release {@code update} turned into a history check against ({@link #hotfixOf}), null if it did not. Such a
     * run also records its outcome in {@code data/bds/builds.json}, as {@code builds check} would.
     */
    public String hotfixOf;
    /**
     * {@code --capture-only <dir>}: the capture half of a full recapture (see docs/data-pipeline.md, "Full recapture"). The
     * run captures and compares as usual, but writes nothing into the repository: every file of {@code data/bds/<build>} (the
     * captures, the white-box facts and the probes pinned to the build, {@code PinnedProbes}) goes to this directory, with the
     * same relative paths, unchanged captures included; the rest of the update (bundled data, constants, the model, the build
     * table) is left to the job that gathers the captures of every build. Works for releases and previews, with or without
     * {@code --against}.
     */
    public final Path captureOnly;
    /**
     * Turns a release {@code update} of a build into a history check against {@code importBuild}: the build speaks the
     * protocol of a bundled data version and is newer than the build that version was imported from, so it is a hotfix
     * of that build. Like {@code builds check}, it is recorded identical to it, or kept with its captures when it differs
     * (see docs/data-pipeline.md, "Every release build"); it never becomes the source of the data version.
     */
    public void hotfixOf(String importBuild) {
        if (against != null || captureOnly != null || preview) {
            throw new IllegalStateException("Only a release update turns into a history check");
        }
        this.against = BuildNumber.require(importBuild);
        this.hotfixOf = against;
    }

    /** In a history check: what this run would write into {@code data/bds/<build>}, written only when it differs. */
    private final Map<Path, byte[]> pending = new LinkedHashMap<>();
    /** Every file this run staged, written or not (a capture that came out the same is not written again): which captures it made. */
    public final Set<Path> staged = new java.util.HashSet<>();
    /** The build this run captures ({@link Update#begin}); set with the report. */
    public Path buildDirectory;
    public Report report;

    UpdateContext(Path root, UpdateOptions options) {
        // Normalised, so that every path built from it compares with startsWith
        root = root.toAbsolutePath().normalize();
        this.root = root;
        this.resources = root.resolve("paletter/src/main/resources/paletter");
        this.bdsData = root.resolve(Layout.BDS);
        this.options = options;
        this.preview = options.bds().preview();
        this.verifyOnly = options.verifyOnly();
        this.keepServer = options.bds().keepServer();
        this.port = options.bds().port();
        this.timeout = options.bds().timeout();
        this.against = options.against() != null ? BuildNumber.require(options.against()) : null;
        if (against != null && preview) {
            throw new IllegalArgumentException("--against checks release builds only");
        }
        this.captureOnly = options.captureOnly() != null ? options.captureOnly().toAbsolutePath().normalize() : null;
        if (captureOnly != null && (verifyOnly || captureOnly.startsWith(bdsData) || bdsData.startsWith(captureOnly))) {
            throw new IllegalArgumentException("--capture-only writes the captures into a directory of its own (not data/bds, not with --verify-only)");
        }
    }

    /**
     * The committed build a capture of {@code build} is compared with: its own when it has one, so an already bundled
     * build is verified against what was committed for it; else the newest older build that has one, so a build not
     * bundled yet shows what changed since (and only then do differences hint at new protocol windows).
     *
     * @param committed the builds with such a capture
     * @return the build, or null if no build qualifies
     */
    public static String baseline(String build, Collection<String> committed) {
        if (committed.contains(build)) {
            return build;
        }
        return committed.stream().filter(other -> Versions.compare(other, build) < 0).max(Versions.ORDER).orElse(null);
    }

    /** The builds in {@code data/bds} that have {@code relative}; a release run leaves out the bundled preview's. */
    public Set<String> committedBuilds(String relative) throws IOException {
        Set<String> builds = new TreeSet<>();
        if (!Files.isDirectory(bdsData)) {
            return builds;
        }
        Set<String> skip = previewBuilds();
        try (Stream<Path> dirs = Files.list(bdsData)) {
            dirs.filter(dir -> Files.exists(dir.resolve(relative))).map(dir -> dir.getFileName().toString())
                .filter(build -> !skip.contains(build)).forEach(builds::add);
        }
        return builds;
    }

    public void stage(Path target, byte[] content, String what) throws IOException {
        staged.add(target.toAbsolutePath().normalize());
        if (captureOnly != null) {
            // Only what belongs to the captures of this build; the rest is derived data that the gathering job regenerates
            Path normalized = target.toAbsolutePath().normalize();
            if (normalized.startsWith(buildDirectory) && !normalized.equals(buildDirectory)) {
                pending.put(normalized, content);
            } else {
                System.out.println("Capture only: not staged (" + what + ")");
            }
            return;
        }
        if (against != null) {
            // A history check writes only the captures of its build, and only when the build is kept (keep())
            Path normalized = target.toAbsolutePath().normalize();
            if (!normalized.startsWith(buildDirectory) || normalized.equals(buildDirectory)) {
                throw new IllegalStateException("A history check writes only into " + relative(buildDirectory) + ", not " + what
                    + " to " + normalized);
            }
            pending.put(normalized, content);
            return;
        }
        byte[] existing = Files.exists(target) ? Files.readAllBytes(target) : null;
        if (existing != null && Arrays.equals(existing, content)) {
            return;
        }
        String relative = root.relativize(target).toString().replace('\\', '/');
        report.repoChanges.add((verifyOnly ? "would " : "") + (existing == null ? "add" : "update") + " `" + relative + "` (" + what + ")");
        if (!verifyOnly) {
            Files.createDirectories(target.getParent());
            Files.write(target, content);
        }
    }

    public void stageCopy(Path target, Path source, String what) throws IOException {
        stage(target, Files.readAllBytes(source), what);
    }

    /**
     * A capture that came out the same as the committed one of the build ({@code target}): a recapture leg hands over the
     * committed bytes, as its captures replace the build's directory (a random UUID or a timestamp is no change); other runs
     * leave the file as it is.
     */
    public void stageUnchanged(Path target, String what) throws IOException {
        if (captureOnly != null && Files.isRegularFile(target)) {
            stageCopy(target, target, what);
        }
    }

    /**
     * Runs {@code action}, which writes into the repository itself, and adds a repository change for every file under
     * {@code paths} (files or directories) that it added, updated or removed. A file rewritten with the same bytes is no change.
     */
    public static <T> T track(Report report, Path root, List<Path> paths, String what, Callable<T> action) throws Exception {
        Map<String, String> before = digests(root, paths);
        T result;
        try {
            result = action.call();
        } catch (Exception | Error e) {
            // Also what a failed action wrote; a failure to read it back never hides the action's own
            try {
                recordChanges(report, root, paths, what, before);
            } catch (IOException | RuntimeException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
        recordChanges(report, root, paths, what, before);
        return result;
    }

    private static void recordChanges(Report report, Path root, List<Path> paths, String what, Map<String, String> before) throws IOException {
        Map<String, String> after = digests(root, paths);
        Set<String> files = new TreeSet<>(before.keySet());
        files.addAll(after.keySet());
        for (String file : files) {
            String old = before.get(file);
            String now = after.get(file);
            if (!Objects.equals(old, now)) {
                report.repoChanges.add((old == null ? "add" : now == null ? "remove" : "update") + " `" + file + "` (" + what + ")");
            }
        }
    }

    /** The SHA-256 of every regular file under {@code paths}, by repository path; a missing path has none. */
    private static Map<String, String> digests(Path root, List<Path> paths) throws IOException {
        Map<String, String> digests = new TreeMap<>();
        for (Path path : paths) {
            if (!Files.exists(path)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(path)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    digests.put(root.relativize(file).toString().replace('\\', '/'), ZipChecksums.sha256(file));
                }
            }
        }
        return digests;
    }

    /**
     * A check that compares this build with committed data, or with what BDS itself says elsewhere. In a history check,
     * any difference (any {@link Report.Status#DIFF}) is a change against the build it is checked against: the build is
     * kept.
     */
    public void compared(boolean same, String name, String detail) {
        report.check(same ? Report.Status.PASS : Report.Status.DIFF, name, detail);
    }

    /**
     * A history check: a check against the bundled data version of the window rather than the build compared with
     * (an INFO, never a change), listed in the report as not compared. Outside a history check it is a {@link #compared}
     * check.
     *
     * @param instead how the same thing is compared build to build, if it is
     */
    public void notCompared(boolean same, String name, String detail, String instead) {
        if (against == null) {
            compared(same, name, detail);
            return;
        }
        report.check(same ? Report.Status.PASS : Report.Status.INFO, name, detail);
        if (!same) {
            report.notCompared.add(name + ": " + detail + (instead == null ? "" : "; " + instead));
        }
    }

    /** Writes the captures of a kept build (history check) into {@code data/bds/<build>}. */
    public void keep(Path work) throws IOException {
        // A recapture leg writes into its own directory (the gathering job replaces the build's directory with it); a history
        // check replaces the build's directory
        Path base = captureOnly != null ? captureOnly : buildDirectory;
        if (captureOnly == null) {
            BdsDistribution.deleteRecursively(buildDirectory);
        }
        for (Map.Entry<Path, byte[]> file : pending.entrySet()) {
            Path target = base.resolve(buildDirectory.relativize(file.getKey()).toString());
            Files.createDirectories(target.getParent());
            Files.write(target, file.getValue());
        }
        for (String capture : List.of("spec", "spec-format")) {
            Path spec = work.resolve(capture);
            if (Files.isDirectory(spec)) {
                Path target = base.resolve(capture);
                Files.createDirectories(target);
                for (Path file : BuildHistory.files(spec)) {
                    Files.copy(file, target.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        // The experiment runs of the spec capture: a directory per toggle
        Path runs = work.resolve(dev.opencollab.paletter.tools.capture.ExperimentOverlay.DIRECTORY);
        if (Files.isDirectory(runs)) {
            try (java.util.stream.Stream<Path> toggles = Files.list(runs)) {
                for (Path toggle : toggles.filter(Files::isDirectory).toList()) {
                    Path target = base.resolve(dev.opencollab.paletter.tools.capture.ExperimentOverlay.DIRECTORY).resolve(toggle.getFileName().toString());
                    Files.createDirectories(target);
                    for (Path file : BuildHistory.files(toggle)) {
                        Files.copy(file, target.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
        if (captureOnly == null) {
            report.repoChanges.add("add `" + root.relativize(buildDirectory).toString().replace('\\', '/') + "` (captures of this build)");
        }
    }

    /** A path of the repository as the report shows it (forward slashes on every platform). */
    public String relative(Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    /**
     * The bundled release whose window holds a protocol: the newest one not newer than it (a hotfix with a protocol bump
     * is served the data version of its release), null if every bundled version is newer.
     */
    public String containingVersion(int protocol) throws IOException {
        String name = null;
        for (Importer.IndexEntry entry : Importer.readIndex(resources)) {
            if (!entry.preview() && entry.protocol() <= protocol) {
                name = entry.name();
            }
        }
        return name;
    }

    /**
     * The bundled version a build belongs to, null if it is of a new one: see
     * {@link #bundledName(List, int, String, boolean)}.
     */
    public String bundledName(int protocol, String build) throws IOException {
        return bundledName(Importer.readIndex(resources), protocol, build, preview);
    }

    /**
     * The bundled version whose protocol window holds a build's protocol: the newest one not newer than it, as the library
     * serves it ({@code 1.26.45.1} is served {@code 26.40}, not the version of the next protocol). Past the newest version
     * the window is open, so a build there belongs to it only if it is of its line; else it is of a new version (null).
     * The release of a bundled preview is of a new version too, even with the same data: importing it replaces the preview.
     *
     * @param index the bundled versions, by protocol
     * @param preview whether the build is a preview
     */
    static String bundledName(List<Importer.IndexEntry> index, int protocol, String build, boolean preview) {
        Importer.IndexEntry holder = null;
        for (Importer.IndexEntry entry : index) {
            if (entry.protocol() <= protocol) {
                holder = entry;
            }
        }
        if (holder == null) {
            return null;
        }
        boolean newest = holder == index.get(index.size() - 1);
        boolean inLine = BuildNumber.isBuild(build) && BuildNumber.parse(build).inLine(holder.name());
        if (newest && holder.protocol() != protocol && !inLine) {
            return null;
        }
        if (holder.preview() && !preview && inLine) {
            return null;
        }
        return holder.name();
    }

    /**
     * The builds in {@code data/bds} of the bundled preview (their version name is marked {@code preview} in
     * {@code versions.txt}). A release run does not compare against them; a preview run does (none are skipped).
     */
    public Set<String> previewBuilds() throws IOException {
        if (preview || !Files.isDirectory(bdsData)) {
            return Set.of();
        }
        Set<String> names = new TreeSet<>();
        Importer.readIndex(resources).stream().filter(Importer.IndexEntry::preview).forEach(entry -> names.add(entry.name()));
        try (Stream<Path> dirs = Files.list(bdsData)) {
            return dirs.map(d -> d.getFileName().toString()).filter(build -> BuildNumber.isBuild(build) && names.contains(BuildNumber.parse(build).dataVersion()))
                .collect(java.util.stream.Collectors.toSet());
        }
    }

    public static byte[] gzip(String text) throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (OutputStream out = new GZIPOutputStream(bytes)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    public static String readGzipText(Path file) throws IOException {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(Files.readAllBytes(file)))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
