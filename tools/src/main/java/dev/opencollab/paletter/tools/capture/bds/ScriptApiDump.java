package dev.opencollab.paletter.tools.capture.bds;

import dev.opencollab.paletter.tools.acquire.BdsRunner;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.Layout;
import dev.opencollab.paletter.tools.importer.BundledFiles;
import dev.opencollab.paletter.tools.importer.VariantNames;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Runs the Script API dump add-on ({@code data/addons/dump}) on an extracted BDS. The add-on finds the aux value of a
 * tipped arrow through loot tables, one {@code set_potion} table per potion effect, so this first runs BDS's own
 * documentation generator ({@link BdsDocGen}, {@code vanilladata_modules/mojang-potion-effects.json}) and installs the tables with
 * the add-on. No effect is listed by hand.
 */
public final class ScriptApiDump {
    private static final String EFFECTS_FILE = "vanilladata_modules/mojang-potion-effects.json";

    private ScriptApiDump() {
    }

    /**
     * Runs the add-on; its console goes to {@code log}.
     *
     * @param docs the build's docgen output ({@link BdsDocGen#docs}), or null to generate it here
     * @return BDS's {@code docs} directory ({@code docs}, or the one generated in the server), or null if the documentation generator failed
     */
    public static Path run(Path root, Path server, Path log, int timeout, int port, Path docs) throws IOException, InterruptedException {
        List<String> effects;
        try {
            if (docs == null) {
                docs = BdsDocGen.generate(server, log.resolveSibling("bds-docgen.log"), timeout, port);
            }
            effects = potionEffects(docs);
        } catch (IOException | RuntimeException e) {
            // The dump still runs: without the loot tables the add-on reports an error per effect, and tipped arrows stay unnamed
            System.out.println("No potion effect list from BDS's documentation generator, so no tipped arrows are dumped: " + e.getMessage());
            effects = List.of();
        }
        BdsRunner runner = new BdsRunner(root.resolve(Layout.DUMP_ADDON)).withPackFiles(lootTables(effects));
        runner.run(server, log, timeout, port, false);
        withEducation(runner, server, log, timeout, port);
        return docs != null && Files.isDirectory(docs) ? docs : null;
    }

    /**
     * Writes the dump of a console log as {@code data/bds/<build>/dump.json.gz}, and its variant names into
     * {@code data/model/variant_names.txt} for the bundled version it belongs to, if there is one (what {@code update} does as
     * part of a run).
     *
     * @param build the BDS build, e.g. {@code 1.26.63.1} (a preview prints another version than its download name)
     * @param dataVersion the name of the bundled version of the build, e.g. {@code 26.60}
     */
    /**
     * The BDS version and the JSON of a dump's console log, with the items of the education dump next to it (if it ran).
     */
    public static String[] json(Path log) throws IOException {
        String[] json = BdsDump.json(log);
        if (Files.exists(educationLog(log))) {
            json[1] = withItemsOf(json[1], BdsDump.json(educationLog(log))[1]);
        }
        return json;
    }

    /**
     * Runs the dump once more with Education Edition content on, into {@link #educationLog}. Without it the education
     * items stay out of the dump; the rest of it is complete.
     */
    public static void withEducation(BdsRunner runner, Path server, Path log, int timeout, int port) throws InterruptedException {
        try {
            runner.rerunWithEducation(server, educationLog(log), timeout, port);
        } catch (IOException e) {
            System.out.println("No dump with Education Edition content: " + e.getMessage());
        }
    }

    /**
     * The items only the dump with Education Edition content lists (the ones {@link #withItemsOf} adds): empty when that
     * dump did not run.
     *
     * @param marker the add-on's marker ({@code PALETTER} for this dump)
     */
    public static java.util.Set<String> educationOnly(Path log, String marker) throws IOException {
        if (!Files.exists(educationLog(log))) {
            return java.util.Set.of();
        }
        JsonObject base = JsonParser.parseString(BdsDump.json(log, marker)[1]).getAsJsonObject().getAsJsonObject("items");
        JsonObject education = JsonParser.parseString(BdsDump.json(educationLog(log), marker)[1]).getAsJsonObject().getAsJsonObject("items");
        return educationOnly(base, education);
    }

    /** The keys of {@code education} that {@code base} lacks, sorted. */
    static java.util.Set<String> educationOnly(JsonObject base, JsonObject education) {
        java.util.Set<String> only = new java.util.TreeSet<>(education.keySet());
        only.removeAll(base.keySet());
        return only;
    }

    /**
     * Whether a committed dump was captured before the dumps ran once more with Education Edition content on: it lists
     * none of the items only that run lists. Such a dump is compared without them.
     */
    public static boolean predatesEducation(java.util.Collection<String> committedItems, java.util.Set<String> educationOnly) {
        return !educationOnly.isEmpty() && educationOnly.stream().noneMatch(committedItems::contains);
    }

    /** The console log of the dump with Education Edition content, next to the dump's own. */
    public static Path educationLog(Path log) {
        return log.resolveSibling("education-" + log.getFileName());
    }

    /** The dump with the items only the education dump has added: BDS lists the education items only with it on. */
    public static String withItemsOf(String dump, String education) {
        JsonObject merged = JsonParser.parseString(dump).getAsJsonObject();
        JsonObject items = merged.getAsJsonObject("items");
        JsonParser.parseString(education).getAsJsonObject().getAsJsonObject("items").entrySet()
            .forEach(item -> {
                if (!items.has(item.getKey())) {
                    items.add(item.getKey(), item.getValue());
                }
            });
        return merged.toString();
    }

    public static Path write(Path root, Path log, String build, String dataVersion) throws IOException {
        String[] json = json(log);
        BdsDump dump = BdsDump.parse(json[1], build);
        Path file = root.resolve(Layout.BDS).resolve(build).resolve("dump.json.gz");
        Files.createDirectories(file.getParent());
        try (java.io.OutputStream out = new GZIPOutputStream(Files.newOutputStream(file))) {
            out.write(BdsDump.canonicalJson(json[1]).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        Path data = root.resolve("paletter/src/main/resources/paletter");
        if (Files.exists(data.resolve(dataVersion + ".nbt"))) {
            Path names = root.resolve(VariantNames.FILE);
            List<String> versions = VariantNames.versions(data);
            Map<String, List<VariantNames.Entry>> all = VariantNames.read(names, versions);
            VariantNames.update(all, dataVersion, dump, BundledFiles.read(data.resolve(dataVersion + ".nbt")));
            Files.writeString(names, VariantNames.render(all, versions));
        }
        return file;
    }

    /** The loot tables of the add-on: one arrow with {@code set_potion} per effect, by path inside the pack. */
    static Map<String, String> lootTables(List<String> effects) {
        Map<String, String> tables = new LinkedHashMap<>();
        for (String effect : effects) {
            String path = effect.substring(effect.indexOf(':') + 1);
            tables.put("loot_tables/paletter/arrow_" + path + ".json", "{\"pools\": [{\"rolls\": 1, \"entries\": [{\"type\": \"item\", "
                + "\"name\": \"minecraft:arrow\", \"functions\": [{\"function\": \"set_potion\", \"id\": \"" + path + "\"}]}]}]}");
        }
        return tables;
    }

    /** The potion effect identifiers in the documentation BDS generated. */
    static List<String> potionEffects(Path docs) throws IOException {
        List<String> effects = new ArrayList<>();
        String json = Files.readString(docs.resolve(EFFECTS_FILE));
        for (JsonElement item : JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("data_items")) {
            effects.add(item.getAsJsonObject().get("name").getAsString());
        }
        return effects;
    }
}
