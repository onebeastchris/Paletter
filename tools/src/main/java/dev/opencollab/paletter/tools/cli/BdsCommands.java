package dev.opencollab.paletter.tools.cli;

import dev.opencollab.paletter.tools.capture.AddonRecord;
import dev.opencollab.paletter.tools.Console;
import dev.opencollab.paletter.tools.Layout;
import dev.opencollab.paletter.tools.Stale;
import dev.opencollab.paletter.tools.acquire.BuildNumber;
import dev.opencollab.paletter.tools.acquire.Http;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.capture.bds.BdsDocGen;
import dev.opencollab.paletter.tools.capture.bds.BdsDump;
import dev.opencollab.paletter.tools.acquire.BdsFetch;
import dev.opencollab.paletter.tools.verify.BdsInventory;
import dev.opencollab.paletter.tools.acquire.BdsRun;
import dev.opencollab.paletter.tools.capture.bds.ScriptApiDump;
import dev.opencollab.paletter.tools.importer.BundledFiles;
import dev.opencollab.paletter.tools.verify.Diff;
import dev.opencollab.paletter.tools.importer.Importer;
import dev.opencollab.paletter.tools.model.Schema;
import dev.opencollab.paletter.tools.model.SchemaExtract;
import dev.opencollab.paletter.tools.verify.whitebox.Rarity;
import dev.opencollab.paletter.tools.verify.whitebox.Whitebox;
import dev.opencollab.paletter.tools.verify.whitebox.WhiteboxCoverage;
import dev.opencollab.paletter.tools.verify.whitebox.WhiteboxDiff;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * The commands that read BDS: its inventory, schema, code and dumps ({@code bds-inventory}, {@code bds-schema},
 * {@code whitebox}, {@code whitebox-coverage}, {@code bds-compare}, {@code script-dump}) and the behaviour data
 * ({@code behaviour}, {@code behaviour-probe}, {@code behaviour-dump}).
 */
final class BdsCommands {
    private BdsCommands() {
    }

    @Command(name = "bds", description = "The BDS zips of a build in the cache: `fetch` downloads what the cache lacks, `cache-key` names the "
        + "workflows' cache entry. Downloading BDS means accepting the Minecraft EULA.", subcommands = {Bds.Fetch.class, Bds.CacheKey.class})
    static final class Bds {

        @Command(name = "fetch", description = "Downloads and verifies the Windows and Linux zips of a build into the cache, nothing else; no "
            + "request when the cached zips are whole and match the recorded sha256. Exit 4: minecraft.net refused (403, 429); 5: the zip is gone (404).")
        static final class Fetch extends Rooted implements Callable<Integer> {
            @Mixin BuildOptions build;
            @Option(names = "--cache", description = BdsOptions.CACHE) Path cache;

            @Override
            public Integer call() throws Exception {
                return BdsFetch.fetch(root(), BdsOptions.cache(cache), BdsFetch.distributions(build.preview(), build.requireVersion()), Http.MINECRAFT);
            }
        }

        @Command(name = "cache-key", description = "Prints the key of the workflows' zip cache of a build (from the sha256 data/bds/builds.json "
            + "records for its Windows zip, `new` without one), and writes it to --output. No network.")
        static final class CacheKey extends Rooted implements Callable<Integer> {
            @Mixin BuildOptions build;
            @Option(names = "--output", description = "File for the key") Path output;

            @Override
            public Integer call() throws Exception {
                String key = BdsFetch.cacheKey(root(), build.preview(), build.requireVersion());
                if (output != null) {
                    Files.writeString(output, key + "\n");
                }
                System.out.println(key);
                return 0;
            }
        }
    }

    @Command(name = "bds-inventory", description = "Reads the docs of BDS's documentation generator (update keeps the ones of a build in the cache, "
        + "docgen/<VERSION>) and writes data/bds/<VERSION>/inventory.json: block and item components with their fields, every Script API "
        + "module version, class, interface and member; prints what changed against the inventory of the previous build. Needs no BDS run.")
    static final class BdsInventoryCommand extends Rooted implements Callable<Integer> {
        @Option(names = "--version", required = true, description = "The BDS build number, e.g. 1.26.63.1") String version;
        @Option(names = "--docs", description = "The docs directory BDS generated (default: the cache's docgen/<VERSION>)") Path docs;
        @Option(names = "--cache", description = BdsOptions.CACHE) Path cache;

        @Override
        public Integer call() throws Exception {
            String bds = BuildNumber.require(version);
            Path source = docs != null ? docs : BdsDocGen.kept(BdsOptions.cache(cache), bds);
            JsonObject inventory = BdsInventory.read(bds, Schema.of(SchemaExtract.extract(source, bds)), source);
            Path file = root().resolve(Layout.BDS).resolve(bds).resolve(BdsInventory.FILE);
            Files.createDirectories(file.getParent());
            Path previous = Layout.previousBuildWith(root().resolve(Layout.BDS), bds, BdsInventory.FILE);
            List<String> diff = previous == null ? null : BdsInventory.diff(BdsInventory.parse(previous), inventory);
            Files.writeString(file, BdsInventory.json(inventory));
            System.out.println("Wrote " + file);
            if (diff != null) {
                System.out.println(diff.size() + " changes against " + previous + (diff.isEmpty() ? "" : ":"));
                diff.forEach(System.out::println);
            }
            return 0;
        }
    }

    @Command(name = "bds-schema", description = "Extracts data/bds/<VERSION>/schema.json (keys, types, enums, limits of every item and block "
        + "component) from the json_schemas of BDS's documentation generator; --docs is its docs directory (update keeps the one of a build "
        + "in the cache, docgen/<VERSION>). Prints what changed against the schema of the previous build. Needs no BDS run.")
    static final class BdsSchemaCommand extends Rooted implements Callable<Integer> {
        @Option(names = "--version", required = true, description = "The BDS build number, e.g. 1.26.63.1") String version;
        @Option(names = "--docs", required = true, description = "The docs directory BDS generated") Path docs;

        @Override
        public Integer call() throws Exception {
            String bds = BuildNumber.require(version);
            Path bdsData = root().resolve(Layout.BDS);
            Schema previous = Schema.newest(bdsData, bds);
            Path file = bdsData.resolve(bds).resolve(Schema.FILE);
            SchemaExtract.write(docs, bds, file);
            Schema schema = Schema.read(file);
            System.out.println(file + ": " + schema.summary());
            if (previous != Schema.NONE) {
                List<String> diff = Schema.diff(previous, schema);
                System.out.println(diff.size() + " changes against the schema of " + previous.build() + ":");
                diff.forEach(System.out::println);
            }
            return 0;
        }
    }

    @Command(name = "whitebox", description = "Reads the code of the server binary of a BDS build (downloaded into the cache, not run) and writes "
        + "data/bds/<VERSION>/whitebox.json: every registered item and block component, whether it is sent to the client, whether reflection or "
        + "hand-written code writes it, the NBT keys the code mentions, the envelopes and the traits; prints what changed against the previous "
        + "build. Downloading BDS means accepting the Minecraft EULA.")
    static final class WhiteboxCommand extends Rooted implements Callable<Integer> {
        enum Platform {
            LINUX, WINDOWS
        }

        @Mixin BuildOptions build;
        @Option(names = "--platform", defaultValue = "LINUX", description = "${COMPLETION-CANDIDATES}: linux (default: the build that names its classes "
            + "and shows the tag types) or windows (a cross-check, written to whitebox.windows.json)") Platform platform;
        @Option(names = "--binary", description = "The server binary or a BDS zip, instead of downloading") Path binary;
        @Option(names = "--cache", description = BdsOptions.CACHE) Path cache;

        @Override
        public Integer call() throws Exception {
            String bds = build.requireVersion();
            boolean linux = platform == Platform.LINUX;
            Path source = binary != null ? binary
                : BdsDistribution.resolve(linux, build.preview(), bds).zip(BdsOptions.cache(cache), root());
            JsonObject facts = Whitebox.discover(source, bds);
            String name = Whitebox.file(facts.get("platform").getAsString());
            Path file = root().resolve(Layout.BDS).resolve(bds).resolve(name);
            Files.createDirectories(file.getParent());
            Files.writeString(file, Whitebox.json(facts));
            System.out.println("Wrote " + file);
            facts.getAsJsonArray("notes").forEach(note -> Console.inform(note.getAsString()));
            Path previous = Layout.previousBuildWith(root().resolve(Layout.BDS), bds, name);
            if (previous != null) {
                List<String> diff = WhiteboxDiff.diff(Whitebox.parse(previous), facts);
                System.out.println(diff.size() + " changes against " + previous + (diff.isEmpty() ? "" : ":"));
                diff.forEach(System.out::println);
            }
            return 0;
        }
    }

    @Command(name = "rarity", description = "Reads the rarity of every item from the Windows server binary of a BDS build (downloaded into the cache, "
        + "not run) and writes data/bds/<VERSION>/rarity.json, with the items of the build's Script API dump (dump.json.gz). Downloading BDS "
        + "means accepting the Minecraft EULA.")
    static final class RarityCommand extends Rooted implements Callable<Integer> {
        @Mixin BuildOptions build;
        @Option(names = "--binary", description = "The Windows server binary or a Windows BDS zip, instead of downloading") Path binary;
        @Option(names = "--cache", description = BdsOptions.CACHE) Path cache;

        @Override
        public Integer call() throws Exception {
            String bds = build.requireVersion();
            Path data = root().resolve(Layout.BDS).resolve(bds);
            Path source = binary != null ? binary : BdsDistribution.resolve(false, build.preview(), bds).zip(BdsOptions.cache(cache), root());
            JsonObject rarity = Rarity.read(source, Rarity.items(data), bds);
            Files.writeString(data.resolve(Rarity.FILE), Rarity.json(rarity));
            System.out.println("Wrote " + data.resolve(Rarity.FILE) + ": " + rarity.getAsJsonObject("base").size() + " items, "
                + rarity.getAsJsonArray("unknown").size() + " without a name static (unknown)");
            return 0;
        }
    }

    @Command(name = "whitebox-coverage", description = "Compares what the code of a build can send (whitebox.json) with what its captures show and "
        + "writes data/bds/<VERSION>/whitebox-coverage.md: the network components and keys no capture has.")
    static final class WhiteboxCoverageCommand extends Rooted implements Callable<Integer> {
        @Option(names = "--version", description = "The BDS build number (default: every build with a whitebox.json)") String version;
        @Option(names = "--check", description = "Write nothing; exit with 1 if a committed report differs from what the committed data gives") boolean check;
        @Option(names = "--strict", description = "Exit with 1 if any gap is left") boolean strict;

        @Override
        public Integer call() throws Exception {
            List<String> builds = new ArrayList<>();
            if (version != null) {
                builds.add(BuildNumber.require(version));
            } else {
                try (var list = Files.list(root().resolve(Layout.BDS))) {
                    list.filter(build -> Files.isRegularFile(build.resolve(Whitebox.FILE))).map(build -> build.getFileName().toString()).sorted().forEach(builds::add);
                }
            }
            boolean failed = false;
            for (String build : builds) {
                Path report = root().resolve(Layout.BDS).resolve(build).resolve(WhiteboxCoverage.FILE);
                String committed = Files.isRegularFile(report) ? Files.readString(report) : null;
                if (check) {
                    String now = WhiteboxCoverage.report(root(), build);
                    if (!now.equals(committed)) {
                        Stale.print(root().relativize(report).toString().replace('\\', '/'), "whitebox-coverage and review what changed");
                        failed = true;
                    }
                    continue;
                }
                List<WhiteboxCoverage.Gap> gaps = WhiteboxCoverage.write(root(), build);
                System.out.println(build + ": " + gaps.size() + " gaps, written to " + report);
                failed |= strict && !gaps.isEmpty();
            }
            return failed ? 1 : 0;
        }
    }

    @Command(name = "bds-compare", description = "Cross-checks a BDS dump with a bundled version: block states and defaults against the block palette, "
        + "items and stack sizes, item tags against the bundled ones (and against --item-tags, e.g. Geyser's item_tags.json).")
    static final class BdsCompareCommand extends Rooted implements Callable<Integer> {
        @Option(names = "--bds-dump", required = true, description = "The BDS dump to check (a dump.json.gz of data/bds)") Path bdsDump;
        @Option(names = "--data-version", required = true, description = "The bundled data version to check it against, e.g. 26.60") String dataVersion;
        @Option(names = "--item-tags", description = "An item tags file to check the bundled tags against too, e.g. Geyser's item_tags.json") Path itemTags;

        @Override
        public Integer call() throws Exception {
            Map<String, Map<String, List<String>>> tagSources = new LinkedHashMap<>();
            VanillaData data = BundledFiles.read(resources().resolve(dataVersion + ".nbt"));
            tagSources.put("the bundled " + data.version().name() + " tags", data.itemTags());
            if (itemTags != null) {
                tagSources.put(itemTags.toString(), Importer.readItemTags(itemTags));
            }
            Diff.bdsDump(BdsDump.read(bdsDump), data, tagSources).print(System.out);
            return 0;
        }
    }

    @Command(name = "script-dump", description = "Runs the Script API dump add-on (data/addons/dump) on BDS (--version BUILD, extracted into the cache) "
        + "and writes data/bds/<BDS version>/dump.json.gz and the variant names of the bundled version (what update does as its first step). "
        + "Downloading BDS means accepting the Minecraft EULA.")
    static final class ScriptDumpCommand extends Rooted implements Callable<Integer> {
        @Mixin BdsOptions bds;

        @Override
        public Integer call() throws Exception {
            String build = bds.requireVersion();
            java.time.Instant started = java.time.Instant.now();
            BdsRun run = bds.run(19297, 600, false);
            Path log = run.cache().resolve("runs").resolve("script-dump-" + build + ".log");
            run.distribution().onServer(run.cache(), root(), server -> ScriptApiDump.run(root(), server, log, run.timeout(), run.port(), null));
            System.out.println("Wrote " + ScriptApiDump.write(root(), log, build, BuildNumber.parse(build).dataVersion()));
            AddonRecord.recordWritten(root(), build, started);
            return 0;
        }
    }

    static final class BehaviourCommand {

        @Command(name = "behaviour", description = "Reads the git history of the dump sources and the Script API dumps of data/bds, "
            + "writes data/behaviour/captures.nbt, the generated behaviour data and data/behaviour/REPORT.md")
        static final class Import extends Rooted implements Callable<Integer> {
            @Option(names = "--cloudburst-data", description = "Checkout of https://github.com/CloudburstMC/Data") Path cloudburstData;
            @Option(names = "--fetch-sources", description = "Instead of --cloudburst-data: an empty directory the third-party behaviour "
                + "dumps are cloned into, at the pins of data/behaviour/sources.json") Path fetchSources;

            @Override
            public Integer call() throws Exception {
                Path cloudburst = cloudburstData;
                if (fetchSources != null) {
                    cloudburst = dev.opencollab.paletter.tools.importer.behaviour.BehaviourSources.fetch(root(),
                        java.nio.file.Files.createDirectories(fetchSources), dev.opencollab.paletter.tools.importer.behaviour.BehaviourSources.GIT)
                        .get("CloudburstMC/Data");
                }
                dev.opencollab.paletter.tools.importer.behaviour.BehaviourImport.run(root(), cloudburst);
                return 0;
            }
        }

        @Command(name = "behaviour", description = "Writes the generated behaviour data (paletter internal.behaviour.vanilla) from the "
            + "committed capture store and the bundled palettes")
        static final class Generate extends Rooted implements Callable<Integer> {
            @Override
            public Integer call() throws Exception {
                return dev.opencollab.paletter.tools.generate.behaviour.BehaviourGenerator.run(root(), false);
            }
        }

        @Command(name = "behaviour", description = "Fails if regenerating the behaviour data from the committed capture store and palettes yields a diff")
        static final class Check extends Rooted implements Callable<Integer> {
            @Override
            public Integer call() throws Exception {
                return dev.opencollab.paletter.tools.generate.behaviour.BehaviourGenerator.run(root(), true);
            }
        }
    }

    @Command(name = "behaviour-probe", description = "Runs data/addons/probe on BDS (--version BUILD, extracted into the cache, or --server DIR) and "
        + "writes what it measured to data/bds/<BDS version>/behaviour-probe/ (probe.log, capture.json; input of behaviour import). "
        + "With --from-log it measures a console log of an earlier run instead of starting BDS. Downloading BDS means accepting the Minecraft EULA.")
    static final class BehaviourProbeCommand extends Rooted implements Callable<Integer> {
        @Mixin BdsOptions bds;
        @Option(names = "--server", description = "An extracted BDS of that version, instead of the cache") Path server;
        @Option(names = "--log", description = "Where the console of the run goes (default: <cache>/runs/behaviour-probe-<VERSION>.log)") Path log;
        @Option(names = "--from-log", description = "Measure this console log, do not start BDS") Path fromLog;

        @Override
        public Integer call() throws Exception {
            Path console = fromLog;
            java.time.Instant started = java.time.Instant.now();
            if (console == null) {
                String build = bds.requireVersion();
                BdsRun run = bds.run(19290, 900, false);
                console = log != null ? log : run.cache().resolve("runs").resolve("behaviour-probe-" + build + ".log");
                dev.opencollab.paletter.tools.capture.behaviour.BehaviourProbe.run(root(), build, run.preview(), server, run.cache(), run.port(), run.timeout(), console);
            }
            dev.opencollab.paletter.tools.capture.behaviour.BehaviourProbe.write(root(), console);
            if (fromLog == null) {
                // A log of an earlier run says nothing of the add-on it ran: its capture stays without a record
                AddonRecord.recordWritten(root(), bds.requireVersion(), started);
            }
            return 0;
        }
    }

    @Command(name = "behaviour-dump", description = "Runs data/addons/behaviour-dump on BDS (--version BUILD, extracted into the cache, or --server DIR) "
        + "with the Beta APIs and writes what the Script API says about every block state and item to data/bds/<BDS version>/behaviour-dump.json.gz "
        + "(input of behaviour import and of the behaviour key check). With --from-log it reads a console log of an earlier run instead of "
        + "starting BDS. Downloading BDS means accepting the Minecraft EULA.")
    static final class BehaviourDumpCommand extends Rooted implements Callable<Integer> {
        @Mixin BdsOptions bds;
        @Option(names = "--server", description = "An extracted BDS of that version, instead of the cache") Path server;
        @Option(names = "--log", description = "Where the console of the run goes (default: <cache>/runs/behaviour-dump-<VERSION>.log)") Path log;
        @Option(names = "--from-log", description = "Read this console log, do not start BDS") Path fromLog;

        @Override
        public Integer call() throws Exception {
            Path console = fromLog;
            java.time.Instant started = java.time.Instant.now();
            if (console == null) {
                String build = bds.requireVersion();
                BdsRun run = bds.run(19294, 1800, false);
                console = log != null ? log : run.cache().resolve("runs").resolve("behaviour-dump-" + build + ".log");
                dev.opencollab.paletter.tools.capture.behaviour.BehaviourDump.run(root(), build, run.preview(),
                    dev.opencollab.paletter.tools.capture.bds.ScriptModules.betaVersion(dev.opencollab.paletter.tools.capture.bds.ScriptModules.versions(root().resolve(Layout.BDS), build)),
                    server, run.cache(), run.port(), run.timeout(), console);
            }
            dev.opencollab.paletter.tools.capture.behaviour.BehaviourDump.write(root(), console);
            if (fromLog == null) {
                AddonRecord.recordWritten(root(), bds.requireVersion(), started);
            }
            return 0;
        }
    }
}
