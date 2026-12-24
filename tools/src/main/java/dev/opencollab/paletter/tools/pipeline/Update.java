package dev.opencollab.paletter.tools.pipeline;

import dev.opencollab.paletter.tools.acquire.BuildHistory;
import dev.opencollab.paletter.tools.acquire.BuildTable;
import dev.opencollab.paletter.tools.Versions;
import dev.opencollab.paletter.tools.capture.AddonRecord;
import dev.opencollab.paletter.tools.capture.BehaviourStage;
import dev.opencollab.paletter.tools.capture.CaptureStage;
import dev.opencollab.paletter.tools.capture.PinnedProbes;
import dev.opencollab.paletter.tools.capture.bds.BdsDocGen;
import dev.opencollab.paletter.tools.capture.Runs;
import dev.opencollab.paletter.tools.capture.SpecStage;
import dev.opencollab.paletter.tools.capture.Staging;
import dev.opencollab.paletter.tools.capture.VoxelShapesStage;
import dev.opencollab.paletter.tools.generate.BlocksStage;
import dev.opencollab.paletter.tools.generate.ConstantsStage;
import dev.opencollab.paletter.tools.importer.ExperimentReportStage;
import dev.opencollab.paletter.tools.importer.NetworkDataStage;
import dev.opencollab.paletter.tools.importer.ScriptApiStage;
import dev.opencollab.paletter.tools.verify.AddonChecksStage;
import dev.opencollab.paletter.tools.verify.InventoryStage;
import dev.opencollab.paletter.tools.verify.ProtocolSchemaCheck;
import dev.opencollab.paletter.tools.verify.Report;
import dev.opencollab.paletter.tools.verify.WhiteboxStage;
import dev.opencollab.paletter.tools.verify.whitebox.Rarity;
import dev.opencollab.paletter.tools.verify.WireShapesStage;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.capture.bds.BdsDump;
import dev.opencollab.paletter.tools.capture.bds.ScriptApiDump;
import dev.opencollab.paletter.tools.acquire.CapturePlatform;
import dev.opencollab.paletter.tools.Layout;
import dev.opencollab.paletter.tools.capture.addon.AddonGenerator;
import dev.opencollab.paletter.tools.model.Fixtures;
import dev.opencollab.paletter.tools.importer.RecipeImport;
import dev.opencollab.paletter.tools.generate.shape.ShapeImport;
import dev.opencollab.paletter.tools.capture.client.Capture;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

/**
 * {@code update}: pulls the newest BDS of a channel, runs the Script API dump and the network captures, compares the
 * result with the committed data and either updates the repository or (with {@code --verify-only}) only reports.
 * See docs/data-pipeline.md, "Updating for a new BDS build".
 */
public final class Update {
    private final UpdateContext ctx;
    /** The build this run captures ({@link #begin}). */
    private BdsDistribution distribution;
    private Integer protocol;
    /** When the run started: the captures written since are its own ({@link AddonRecord#written}). */
    private java.time.Instant started;

    /** The report of an update, in {@code data/bds/<build>/}. */
    public static final String REPORT = "update-report.md";
    /** The exit code of an update that wrote everything but left decisions (the report's "Needs attention" list). */
    public static final int EXIT_DECISIONS = 2;

    public Update(Path root, UpdateOptions options) {
        this.ctx = new UpdateContext(root, options);
    }

    /** What the stages of the run share; for the tests of a single stage. */
    public UpdateContext context() {
        return ctx;
    }

    /** The report of the run ({@link #begin}). */
    public Report report() {
        return ctx.report;
    }

    /** The protocol of the build this run captured, null if no capture worked. */
    public Integer protocol() {
        return protocol;
    }

    /**
     * Whether a history check ({@code --against}) found anything that differs from the build it was compared with: any
     * check that compared something and found it changed. Checks against the bundled data instead are not comparisons
     * of the two builds ({@link #notCompared}).
     */
    public boolean changed() {
        return !ctx.report.changes().isEmpty();
    }

    /** What a history check could not compare with the other build: the report's "Not compared" list. */
    public List<String> notCompared() {
        return List.copyOf(ctx.report.notCompared);
    }

    /** Whether a step of the run failed. */
    public boolean failed() {
        return ctx.report.failed();
    }

    /** @return the process exit code */
    public int run() throws Exception {
        started = java.time.Instant.now();
        Path cache = ctx.options.bds().cache();
        BdsDistribution distribution = ctx.options.bds().distribution();
        Exception probe = null;
        try {
            String importBuild = hotfixOf(cache, distribution);
            if (importBuild != null) {
                ctx.hotfixOf(importBuild);
            }
        } catch (Exception e) {
            probe = e;
        }
        begin(distribution);
        if (ctx.hotfixOf != null) {
            ctx.report.header.put("Hotfix", "speaks the protocol of " + ctx.hotfixOf + ", the build its data version was imported from: "
                + "checked against it as `builds check` would, recorded in data/bds/builds.json, never re-imported");
        }
        Path work = distribution.runDirectory(cache, "");
        BdsDistribution.deleteRecursively(work);
        Files.createDirectories(work);

        try {
            if (probe != null) {
                ctx.report.fail("Protocol before the run", probe);
            } else if (samePlatform()) {
                pipeline(cache, distribution, work);
            }
        } catch (Exception e) {
            ctx.report.fail("pipeline", e);
        }
        if (ctx.against == null && ctx.captureOnly == null && !ctx.verifyOnly && !ctx.report.failed()) {
            // New captures of a bundled build change what the record says per data version
            UpdateContext.track(ctx.report, ctx.root, List.of(ctx.resources.resolve(BuildTable.RESOURCE), ctx.bdsData.resolve(BuildTable.TABLE)), "build table",
                () -> BuildTable.run(ctx.root, false));
        }
        return finish(work);
    }

    /**
     * Whether a release update is a hotfix of a bundled build: a build without captures that speaks the protocol of the
     * build a data version was imported from, and is newer. Then it is checked against that build, like {@code builds
     * check} checks the builds in between ({@link UpdateContext#hotfixOf}): never re-imported, never the new source of the
     * data version, whose import build holds evidence the library's tests pin. The protocol is the one BDS's documentation
     * generator stamps into its protocol schemas ({@link BdsDocGen#stamp}); its docs are kept for the run's step 1.
     *
     * @return the import build, or null for an update as usual
     */
    private String hotfixOf(Path cache, BdsDistribution distribution) throws Exception {
        if (ctx.against != null || ctx.captureOnly != null || ctx.preview) {
            return null;
        }
        String build = distribution.version();
        if (Files.isDirectory(BdsDistribution.inside(ctx.bdsData, build))) {
            // A build with captures is verified against its own
            return null;
        }
        Path server = distribution.extract(cache, ctx.root, !ctx.keepServer);
        int protocol = BdsDocGen.stamp(BdsDocGen.docs(server, cache, build, distribution.runDirectory(cache, "protocol-").resolve("bds-docgen.log"),
            ctx.timeout, ctx.port)).protocol();
        String importBuild = BuildTable.importBuildOf(ctx.root, protocol);
        if (importBuild == null || Versions.compare(importBuild, build) >= 0) {
            System.out.println("BDS " + build + " speaks protocol " + protocol + (importBuild == null ? ", which no bundled data version was imported from"
                : ", like " + importBuild + ", which is not older") + ": an update as usual");
            return null;
        }
        System.out.println("BDS " + build + " speaks protocol " + protocol + " like " + importBuild + ", the build its data version was "
            + "imported from: a history check against it");
        return importBuild;
    }

    /** The docs' protocol stamp, reported; null (a FAIL row) when the docs have none or disagree. */
    private BdsDocGen.Stamp protocolStamp(Path docs) {
        try {
            BdsDocGen.Stamp stamp = BdsDocGen.stamp(docs);
            ctx.report.check(Report.Status.INFO, "Protocol", stamp.protocol() + " (" + stamp.minecraftVersion() + "), from BDS's protocol schemas");
            return stamp;
        } catch (IOException | RuntimeException e) {
            ctx.report.check(Report.Status.FAIL, "Protocol", "BDS's protocol schemas: " + e.getMessage());
            return null;
        }
    }

    /** Starts the report of a run of {@code distribution} and checks where it may write. */
    public void begin(BdsDistribution distribution) {
        ctx.report = new Report(ctx.against != null ? "Paletter build check: BDS " + distribution.version() + " against " + ctx.against
            : "Paletter data " + (ctx.verifyOnly ? "verification" : "update") + ": BDS " + distribution.version() + (ctx.preview ? " (preview)" : ""));
        ctx.report.against = ctx.against;
        ctx.buildDirectory = BdsDistribution.inside(ctx.bdsData, distribution.version());
        if (ctx.against != null && !Files.isDirectory(BdsDistribution.inside(ctx.bdsData, ctx.against))) {
            throw new IllegalArgumentException("--against " + ctx.against + ": no captures in " + ctx.relative(ctx.bdsData.resolve(ctx.against)));
        }
        if (ctx.against != null && !ctx.verifyOnly && ctx.captureOnly == null && Files.exists(ctx.buildDirectory)) {
            throw new IllegalArgumentException(ctx.root.relativize(ctx.buildDirectory) + " exists: a history check only adds builds (use --verify-only)");
        }
        ctx.report.header.put("Date", LocalDate.now().toString());
        ctx.report.header.put("Mode", ctx.captureOnly != null ? "capture only" + (ctx.against != null ? " (compared with " + ctx.against + ")" : "")
            + ": captures go to a directory of the recapture job, nothing is written into the repository" : ctx.against != null ? "history check against " + ctx.against + (ctx.verifyOnly ? " (nothing written)"
            : " (captures written to data/bds/" + distribution.version() + " only if they differ)") : ctx.verifyOnly ? "verify only (nothing written)" : "update");
        ctx.report.header.put("BDS", distribution.version() + " " + distribution.platform() + " (" + distribution.url() + ")");
        this.distribution = distribution;
    }

    /** Notes the protocols, keeps a history check's captures when they differ and writes the report. */
    private int finish(Path work) throws IOException {
        if (ctx.against != null && protocol != null) {
            // Protocols are version stamps to the comparison, but builds of the same data under two protocols are worth saying
            Integer againstProtocol = BuildHistory.protocol(ctx.bdsData.resolve(ctx.against));
            if (againstProtocol != null && againstProtocol.intValue() != protocol) {
                ctx.report.againstNotes.add("this build speaks protocol " + protocol + ", " + ctx.against + " protocol " + againstProtocol
                    + "; the comparison leaves protocols aside");
            }
        }

        // A history check keeps the captures of a build only if they differ from the build it was compared with
        boolean kept = ctx.captureOnly != null ? !ctx.report.failed() : ctx.against != null && !ctx.verifyOnly && !ctx.report.failed() && changed();
        if (kept) {
            ctx.keep(work);
        }
        if (ctx.hotfixOf != null && !ctx.verifyOnly && !ctx.report.failed() && protocol != null) {
            recordHotfix(distribution.version());
        }
        addons(kept);
        if (ctx.captureOnly != null && !ctx.report.failed() && !Files.isRegularFile(ctx.captureOnly.resolve("spec/capture.json"))) {
            // A recapture leg is its spec capture above all: without it there is nothing to stage
            ctx.report.check(Report.Status.FAIL, "Capture only", "no spec capture in " + ctx.captureOnly);
        }
        // An update keeps its report with the data of its build, so a later run can be diffed against it; an update that
        // changed no data file keeps the committed report, so the report is never the only change. A history check keeps
        // its report with the captures of a kept build
        Path reportFile = ctx.options.report() != null ? ctx.options.report()
            : ctx.captureOnly != null ? work.resolve("report.md")
            : ctx.against != null ? (kept ? ctx.buildDirectory.resolve(REPORT) : work.resolve("report.md"))
            : ctx.verifyOnly || ctx.report.repoChanges.isEmpty() ? work.resolve("report.md") : ctx.bdsData.resolve(distribution.version()).resolve(REPORT);
        ctx.report.generatedBy = command(distribution);
        ctx.report.write(reportFile);
        if (!reportFile.startsWith(work)) {
            ctx.report.write(work.resolve("report.md"));
        }
        System.out.println("Report: " + reportFile.toAbsolutePath());
        if (ctx.captureOnly != null) {
            // Differences from the committed captures are the point of a recapture, never a failure; decisions are the gathering job's
            int code = ctx.report.failed() ? 1 : 0;
            System.out.println(ctx.report.failed() ? "FAILED" : "CAPTURED into " + ctx.captureOnly);
            return code;
        }
        if (ctx.against != null) {
            System.out.println(ctx.report.failed() ? "FAILED" : changed() ? "DIFFERS FROM " + ctx.against + (kept ? " (kept)" : "") : "IDENTICAL TO " + ctx.against);
            if (ctx.hotfixOf != null && !ctx.report.failed() && !ctx.verifyOnly) {
                // An update: a hotfix that sends other data leaves a decision, like an update does
                return exitCode(ctx.report, false);
            }
            return ctx.report.failed() || (ctx.verifyOnly && changed()) ? 1 : 0;
        }
        System.out.println(ctx.report.failed() ? "FAILED" : ctx.report.differs() ? (ctx.verifyOnly ? "DIFFERENCES (verify failed)" : "UPDATED") : "IDENTICAL");
        return exitCode(ctx.report, ctx.verifyOnly);
    }

    /**
     * Records the add-on of the captures this run wrote ({@link AddonRecord}), where they went, and adds a row for every build
     * whose captures today's tools would make with another add-on.
     */
    private void addons(boolean kept) {
        try {
            Path directory = ctx.captureOnly != null ? (kept ? ctx.captureOnly : null)
                : ctx.against != null ? (kept ? ctx.buildDirectory : null)
                : ctx.verifyOnly ? null : ctx.buildDirectory;
            if (directory != null && Files.isDirectory(directory)) {
                java.util.Set<Path> staged = new java.util.HashSet<>();
                // A recapture leg stages into the build's directory and writes into its own
                ctx.staged.forEach(path -> staged.add(path.startsWith(ctx.buildDirectory)
                    ? directory.resolve(ctx.buildDirectory.relativize(path).toString()) : path));
                AddonRecord.record(ctx.root, directory, distribution.version(), AddonRecord.written(directory, started, staged));
            }
            if (ctx.captureOnly == null) {
                for (AddonRecord.Stale stale : AddonRecord.stale(ctx.root)) {
                    ctx.report.check(Report.Status.INFO, "Add-on of " + stale.build(), stale.reason());
                }
            }
        } catch (Exception e) {
            ctx.report.check(Report.Status.INFO, "Add-on record", "not written: " + e);
        }
    }

    /**
     * Records the outcome of an update that ran as a history check ({@link UpdateContext#hotfixOf}) in
     * {@code data/bds/builds.json} and the build table, as {@code builds check} would: identical to the import build (the
     * library then lists the build as verified for its data version), or kept with its captures as a gap.
     */
    private void recordHotfix(String build) throws IOException {
        boolean differs = changed();
        try {
            UpdateContext.track(ctx.report, ctx.root, List.of(ctx.bdsData.resolve(BuildHistory.RECORD), ctx.bdsData.resolve(BuildTable.TABLE),
                ctx.resources.resolve(BuildTable.RESOURCE)), "build record", () -> {
                    BuildHistory.recordHotfix(ctx.root, ctx.options.bds().cache(), build, ctx.against,
                        new BuildHistory.Outcome(protocol, false, differs, notCompared()), BuildHistory.FROM_LINKS_API);
                    return BuildTable.run(ctx.root, false);
                });
        } catch (Exception e) {
            ctx.report.fail("Build record", e);
            return;
        }
        ctx.report.check(Report.Status.INFO, "Build record", differs
            ? "kept with its captures: it sends other data than " + ctx.against + ", the build its data version was imported from"
            : "recorded identical to " + ctx.against + ", the build its data version was imported from: verified to send its data");
        if (differs) {
            ctx.report.decision("BDS " + build + " speaks the protocol of " + ctx.against + " but sends other data (the changes above): "
                + "it is a gap of the bundled data version (see data/bds/builds.md). Give it a data version of its own, or re-import "
                + "the version from it (`import network`, docs/updating.md)");
        }
    }

    /**
     * Whether this machine captures on the platform of the committed captures ({@link CapturePlatform}); else the run is
     * a FAIL that says so, and nothing is captured or compared.
     */
    private boolean samePlatform() throws IOException {
        String committed;
        try {
            committed = CapturePlatform.single(ctx.bdsData);
        } catch (IllegalStateException e) {
            ctx.report.check(Report.Status.FAIL, "Capture platform", e.getMessage());
            return false;
        }
        String mismatch = committed == null ? null : CapturePlatform.mismatch("The committed data (" + Layout.BDS + ")", committed, CapturePlatform.host());
        ctx.report.check(mismatch == null ? Report.Status.PASS : Report.Status.FAIL, "Capture platform",
            mismatch == null ? CapturePlatform.host() + (committed == null ? " (no committed captures yet)" : ", like the committed captures") : mismatch);
        return mismatch == null;
    }

    /** The command line of this run, without the options that only say where things go. */
    private String command(BdsDistribution distribution) {
        StringBuilder args = new StringBuilder("update --channel " + (ctx.preview ? "preview" : "release") + " --version " + distribution.version());
        UpdateOptions o = ctx.options;
        if (o.against() != null) {
            args.append(" --against ").append(o.against());
        }
        if (o.verifyOnly()) {
            args.append(" --verify-only");
        }
        if (o.dataVersion() != null) {
            args.append(" --data-version ").append(o.dataVersion());
        }
        if (o.experiments() != null) {
            args.append(" --experiments ").append(String.join(",", o.experiments()));
        }
        if (o.attribution() != UpdateOptions.Attribution.EACH) {
            args.append(" --experiment-attribution ").append(o.attribution().text());
        }
        return "./gradlew :tools:run --args=\"" + args + "\"";
    }

    private void pipeline(Path cache, BdsDistribution distribution, Path work) throws Exception {
        Path server = distribution.extract(cache, ctx.root, !ctx.keepServer);
        ScriptApiStage scriptApi = new ScriptApiStage(ctx);
        AddonChecksStage addonChecks = new AddonChecksStage(ctx);
        CaptureStage captures = new CaptureStage(ctx);
        BdsDump dump;
        Runs runs = new Runs();
        runs.bdsVersion = distribution.version();
        runs.formatVersion = AddonGenerator.formatVersionFor(Fixtures.read(ctx.root.resolve(Layout.MODEL)).formatVersion, distribution.version());
        try {
            // Step 1 of docs/data-pipeline.md ("Updating for a new BDS build"): the Script API dump
            Path dumpLog = work.resolve("bds-dump.log");
            Path docs;
            try {
                docs = BdsDocGen.docs(server, cache, distribution.version(), work.resolve("bds-docgen.log"), ctx.timeout, ctx.port);
            } catch (IOException e) {
                // The one FAIL of the missing docgen output is the "BDS schema" row
                System.out.println("BDS's documentation generator failed: " + e.getMessage());
                docs = null;
            }
            BdsDocGen.Stamp stamp = docs == null ? null : protocolStamp(docs);
            docs = ScriptApiDump.run(ctx.root, server, dumpLog, ctx.timeout, ctx.port, docs);
            scriptApi.scriptModules(distribution, docs, runs);
            runs.schema = scriptApi.schema(cache, distribution, docs);
            String[] json = ScriptApiDump.json(dumpLog);
            dump = BdsDump.parse(json[1], json[0]);
            Files.writeString(work.resolve("bds-dump.json"), json[1]);
            runs.dumpLog = dumpLog;
            runs.dumpJson = BdsDump.canonicalJson(json[1]);
            runs.educationOnly = ScriptApiDump.educationOnly(dumpLog, "PALETTER");
            ctx.report.check(dump.errors().isEmpty() ? Report.Status.PASS : Report.Status.FAIL, "Script API dump",
                "BDS reports " + json[0] + "; " + dump.items().size() + " items, " + dump.blockDefaults().size() + " blocks, "
                    + dump.itemTags().size() + " item tags" + (dump.errors().isEmpty() ? "" : "; addon errors: " + dump.errors()));

            // Steps 2 to 5: the network captures (vanilla, experiments and the creative order probe, hashed and sequential block ids)
            // and the checks of the assumptions the library relies on
            captures.captures(server, work, dump, runs);
            protocol = runs.protocol;
            if (stamp != null && runs.protocol != null && stamp.protocol() != runs.protocol) {
                ctx.report.check(Report.Status.FAIL, "Protocol", "the captures speak protocol " + runs.protocol + ", BDS's protocol schemas say "
                    + stamp.protocol() + " (" + stamp.minecraftVersion() + ")");
            }
            if (runs.codecProtocol != null && runs.protocol != null) {
                // The captures were decoded with another protocol's codec: BDS's own packet schemas say whether that is safe
                ProtocolSchemaCheck.report(ctx.report, cache.resolve("docgen"), runs.codecProtocol, runs.protocol);
            }

            // Also on this server: the voxel shapes, the packet of the vanilla world, of the probe add-on and of the anchors
            if (runs.vanilla != null) {
                new VoxelShapesStage(ctx).voxelShapes(distribution, server, work, runs);
            } else {
                ctx.report.check(Report.Status.SKIP, "Voxel shapes", "no capture of this build");
            }

            // The behaviour dump, behaviour probe and Education Edition capture, on this server (before the spec capture removes it)
            new BehaviourStage(ctx).behaviour(distribution, server, work, runs);
        } finally {
            // With a capture, the spec capture runs on this server too (reuseServer) and removes it
            if (!ctx.keepServer && runs.protocol == null) {
                try {
                    BdsDistribution.deleteRecursively(server);
                } catch (IOException e) {
                    System.out.println("Could not remove " + server + ": " + e);
                }
            }
        }

        // Steps 6 and 7: compare with the committed data and update it
        scriptApi.scriptApi(distribution, dump, runs);
        new InventoryStage(ctx).inventory(cache, distribution, runs.schema);
        Staging staging = new Staging(ctx, work.resolve("staging"));
        NetworkDataStage networkData = new NetworkDataStage(ctx);
        if (runs.vanilla != null) {
            networkData.networkData(distribution, dump, runs, staging);
        } else {
            networkData.missingNetworkData(distribution, dump);
        }
        new ExperimentReportStage(ctx).experimentsReport(distribution, runs, staging);
        addonChecks.creativeOrder(runs);
        if (runs.imported != null) {
            new WireShapesStage(ctx).vanillaShapes(runs);
        }
        SpecStage spec = new SpecStage(ctx, captures);
        if (ctx.against != null || ctx.captureOnly != null) {
            // A history check (and the capture half of a recapture) leaves the repository's bundled data, constants and model alone
            if (runs.protocol != null) {
                spec.specCapture(distribution, work, runs);
            }
            if (ctx.captureOnly != null) {
                // A recapture leg writes the whole directory of its build: the white-box facts and the probes pinned to it too
                new WhiteboxStage(ctx).whitebox(cache, distribution);
                new WhiteboxStage(ctx).rarity(cache, distribution,
                    Rarity.items(dump.items().keySet(), dump.blockStates().keySet(), dump.blockItems()));
                if (runs.protocol != null) {
                    new PinnedProbes(ctx).run(distribution, work, runs);
                }
            }
            return;
        }
        new ConstantsStage(ctx).constants(staging);
        BlocksStage blocks = new BlocksStage(ctx);
        blocks.blocks(staging.resources);
        // The version files go in with their block states: what follows reads them in this process
        staging.apply();
        try {
            // After the data is in place: the inference puts each capture into the window of its bundled version
            if (runs.protocol != null) {
                spec.specCapture(distribution, work, runs);
                // The release of a preview takes over the probes pinned to its data version, which went with the preview's directory
                new PinnedProbes(ctx).run(distribution, work, runs);
            }
            // After the captures, which the white-box facts are checked against and compared with
            new WhiteboxStage(ctx).whitebox(cache, distribution);
            new WhiteboxStage(ctx).rarity(cache, distribution,
                Rarity.items(dump.items().keySet(), dump.blockStates().keySet(), dump.blockItems()));
            if (runs.voxelShapesWritten) {
                // After the data of the version is in place: the import reads the block names of the bundled versions
                ShapeImport.run(ctx.root);
            }
            if (runs.vanilla != null) {
                // The recipe bundles of paletter-recipes follow the recipe captures, the new build's among them
                RecipeImport.run(ctx.root);
            }
        } finally {
            // Last: the block states leave the version files, the staged definitions give them
            blocks.slim();
        }
    }

    /**
     * The process exit code of a run with {@code report}: 1 for a failure (or a difference in a verification), {@link #EXIT_DECISIONS}
     * for decisions left, else 0. {@code ./gradlew :tools:run} turns every non-zero exit into 1; the launcher of
     * {@code ./gradlew :tools:installDist} ({@code tools/build/install/tools/bin/tools}) passes it on, which the workflows use.
     */
    static int exitCode(Report report, boolean verifyOnly) {
        return report.failed() || (verifyOnly && report.differs()) ? 1 : !verifyOnly && report.hasDecisions() ? EXIT_DECISIONS : 0;
    }
}
