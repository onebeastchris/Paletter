package dev.opencollab.paletter.tools.verify;

import dev.opencollab.paletter.tools.pipeline.UpdateContext;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.capture.bds.BdsDocGen;
import dev.opencollab.paletter.tools.model.Schema;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** The inventory of the build's docgen output, and the Script API getters the behaviour dump has to know. */
public final class InventoryStage {
    private final UpdateContext ctx;

    public InventoryStage(UpdateContext ctx) {
        this.ctx = ctx;
    }

    /**
     * The inventory of the build ({@link BdsInventory}: block and item components, Script API members) from the docs
     * {@code ScriptApiStage#schema} kept in the cache, and what changed against the inventory of the previous build: new BDS
     * properties show up here before anything reads them.
     *
     * @param schema the schema extracted from this run's docs, null if there is none
     */
    public void inventory(Path cache, BdsDistribution distribution, Schema schema) {
        String build = distribution.version();
        Path target = ctx.bdsData.resolve(build).resolve(BdsInventory.FILE);
        Path docs = BdsDocGen.kept(cache, build);
        try {
            if (schema == null || !Files.isDirectory(docs)) {
                ctx.report.check(Report.Status.SKIP, "BDS inventory", "no docgen output of this build to read (see the BDS schema row)");
                ctx.stageUnchanged(target, "BDS inventory " + build);
                return;
            }
            JsonObject inventory = BdsInventory.read(build, schema, docs);
            // A history check compares with the inventory of the build it is checked against
            String previousBuild = ctx.against != null ? ctx.against : UpdateContext.baseline(build, ctx.committedBuilds(BdsInventory.FILE));
            Path previous = previousBuild == null ? null : ctx.bdsData.resolve(previousBuild).resolve(BdsInventory.FILE);
            if (previous == null || !Files.exists(previous)) {
                ctx.report.check(Report.Status.INFO, "BDS inventory", ctx.against != null ? "not compared: " + ctx.against + " has no " + BdsInventory.FILE
                    : "no inventory of an older build to diff against");
                if (ctx.against != null) {
                    ctx.report.notCompared.add("BDS inventory: " + ctx.against + " has no " + BdsInventory.FILE);
                }
            } else {
                List<String> diff = BdsInventory.diff(BdsInventory.parse(previous), inventory);
                String detail = diff.isEmpty() ? "no new or removed components, fields, Script API classes or members"
                    : diff.size() + " new or removed components, fields, Script API classes or members";
                if (ctx.against != null) {
                    ctx.compared(diff.isEmpty(), "BDS inventory vs " + previousBuild, detail);
                } else {
                    ctx.report.check(diff.isEmpty() ? Report.Status.PASS : Report.Status.INFO, "BDS inventory vs " + previousBuild, detail);
                }
                if (!diff.isEmpty()) {
                    ctx.report.evidence("New or removed since " + previousBuild, table(diff));
                }
                // Only getters the behaviour dump reads need a decision; the rest of the inventory is for reference
                List<String> added = new ArrayList<>();
                List<String> removed = new ArrayList<>();
                for (String line : diff) {
                    String getter = behaviourGetter(line);
                    if (getter != null) {
                        (line.startsWith("+") ? added : removed).add(getter);
                    }
                }
                if (!added.isEmpty() || !removed.isEmpty()) {
                    ctx.compared(false, "Script API getters", (added.isEmpty() ? "" : added.size() + " new")
                        + (added.isEmpty() || removed.isEmpty() ? "" : ", ") + (removed.isEmpty() ? "" : removed.size() + " removed")
                        + " value getters of blocks, items or their components (the behaviour dump reads them)");
                    List<String> lines = new ArrayList<>();
                    added.forEach(getter -> lines.add("- new `" + getter + "`"));
                    removed.forEach(getter -> lines.add("- removed `" + getter + "`"));
                    ctx.report.action("give each a behaviour key or an ignored entry", "Getters", lines);
                }
            }
            ctx.stage(target, BdsInventory.json(inventory).getBytes(StandardCharsets.UTF_8), "BDS inventory " + build);
        } catch (Exception e) {
            ctx.report.fail("BDS inventory", e);
        }
    }

    /** The rows of the table of a diff: what is new and what is gone, per kind, with the first few names. */
    private static final List<String[]> ROWS = List.of(
        new String[]{"Block components", "block component [^ ]+"},
        new String[]{"Block component fields", "block component [^ ]+ field .+"},
        new String[]{"Item components", "item component [^ ]+"},
        new String[]{"Item component fields", "item component [^ ]+ field .+"},
        new String[]{"Script API module versions", "Script API [^ ]+ version .+"},
        new String[]{"Script API classes", "Script API [^ ]+ (?:class|interface) .+"},
        new String[]{"Script API members", "Script API [^ ]+ (?:interface )?[A-Za-z0-9_]+[.].+ since .+"});

    /** @return the lines of a markdown table: per kind the number of new and removed entries and a few examples */
    static List<String> table(List<String> diff) {
        List<String> table = new ArrayList<>(List.of("| | New | Removed | Examples |", "|---|---|---|---|"));
        for (String[] row : ROWS) {
            List<String> added = diff.stream().filter(l -> l.startsWith("+ ") && l.substring(2).matches(row[1])).map(l -> l.substring(2)).toList();
            List<String> removed = diff.stream().filter(l -> l.startsWith("- ") && l.substring(2).matches(row[1])).map(l -> l.substring(2)).toList();
            if (!added.isEmpty() || !removed.isEmpty()) {
                List<String> examples = new ArrayList<>(added.stream().limit(2).toList());
                examples.addAll(removed.stream().limit(1).toList());
                table.add("| " + row[0] + " | " + added.size() + " | " + removed.size() + " | "
                    + examples.stream().map(e -> "`" + e.replace("|", "&#124;") + "`").collect(java.util.stream.Collectors.joining(", ")) + " |");
            }
        }
        return table;
    }

    /** Script API classes whose getters the behaviour dump reads: the block, its permutation and type, the item stack. */
    private static final Set<String> BEHAVIOUR_TYPES = Set.of("Block", "BlockPermutation", "BlockType", "ItemStack");
    /** Component classes of runtime state, not of the block or item type or state: containers, recipes, stored entities. */
    private static final java.util.regex.Pattern RUNTIME_TYPES = java.util.regex.Pattern.compile("Recipe|Crafting|Inventory|Container"
        + "|EntityStorage|DynamicProperties|ItemActor");
    /**
     * Members that are no value of the type or state: ids, validity, live objects (dimension, location, entities, players,
     * items, blocks, permutations, the type object).
     */
    private static final java.util.regex.Pattern NOT_A_VALUE = java.util.regex.Pattern.compile("^(isValid|dimension|location|typeId|type"
        + "|permutation|container|x|y|z)$|Dimension|Location|Entit|Player|Container|ItemStack|Record|Context|Permutation"
        + "|DynamicProperty|^getType[(][)]$|^getItem[(][)]$|^getComponents[(][)]$");
    /** A line of {@link BdsInventory#diff} about a member of a class: {@code + Script API @minecraft/server Block.isAir since 1.0.0}. */
    private static final java.util.regex.Pattern MEMBER = java.util.regex.Pattern.compile(
        "^[+-] Script API [^ ]+ ([A-Za-z0-9_]+)[.](.+?) since [^ ]+$");

    /**
     * The getter of a {@link BdsInventory#diff} line that the behaviour dump ({@code data/addons/behaviour-dump}) reads or
     * would read, e.g. {@code BlockPermutation.getAllStates()} for {@code + Script API @minecraft/server BlockPermutation.getAllStates()
     * since 1.0.0}: a property, or a {@code get} function without arguments, of {@link #BEHAVIOUR_TYPES} or of a block or item
     * component that returns a value of the type or state ({@link #RUNTIME_TYPES} and {@link #NOT_A_VALUE} are left out). A new one
     * needs a behaviour key or an ignored entry, or the key table generation fails.
     *
     * @return {@code Type.member}, or null for any other line
     */
    public static String behaviourGetter(String line) {
        java.util.regex.Matcher match = MEMBER.matcher(line);
        if (!match.matches()) {
            return null;
        }
        String type = match.group(1);
        String member = match.group(2);
        boolean component = (type.startsWith("Block") || type.startsWith("Item") || type.endsWith("ItemComponent"))
            && type.contains("Component") && !type.contains("CustomComponent") && !type.endsWith("Registry");
        boolean getter = !member.contains("(") ? !member.startsWith("const ") : member.startsWith("get") && member.endsWith("()");
        if (!(BEHAVIOUR_TYPES.contains(type) || component) || !getter || RUNTIME_TYPES.matcher(type).find()
            || NOT_A_VALUE.matcher(member).find()) {
            return null;
        }
        return type + "." + member;
    }
}
