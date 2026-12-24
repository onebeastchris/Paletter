package dev.opencollab.paletter.tools.verify.whitebox;

import com.github.icedland.iced.x86.Code;
import com.github.icedland.iced.x86.FlowControl;
import com.github.icedland.iced.x86.Instruction;
import com.github.icedland.iced.x86.Mnemonic;
import com.github.icedland.iced.x86.OpKind;
import com.github.icedland.iced.x86.Register;
import com.github.icedland.iced.x86.dec.Decoder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The rarity of every vanilla item, read from the public Windows server binary without running it and without symbols:
 * {@code data/bds/<build>/rarity.json}. Every step is anchored on the binary's own strings and structure and fails with
 * {@link Unexpected} when it does not find exactly what it expects; nothing falls back to "common".
 * <ol>
 *     <li>The item and block names are static {@code HashedString}s that an initializer sets up: a 64-bit FNV-1 hash next to
 *     the name, so each is checked against its text ({@link #nameStatics}).</li>
 *     <li>{@code Item::getRarity} is the virtual function that mentions the {@code "ench"} tag and the enchanted book's
 *     name: it calls {@code getBaseRarity} (a slot of the table) and upgrades an enchanted stack by a table of three
 *     ({@link #getRarity}).</li>
 *     <li>{@code getBaseRarity} in every table with {@code getRarity} returns one field ({@link #field}).</li>
 *     <li>The function that names items and stores constants into that field registers the items; a store belongs to the
 *     item named last before it ({@link #registered}).</li>
 *     <li>Item classes whose table has another {@code getRarity} compute it from the stack: by the block of the item
 *     (skulls, {@link #byBlock}) or by an int of the stack's NBT (the ominous banner, {@link #byTag}).</li>
 *     <li>The constructors of the item classes set the field to 0 (common): the rarity of an item no store sets, and of a
 *     custom item without the {@code minecraft:rarity} component ({@link #constructorDefault}).</li>
 * </ol>
 * An item whose name is built at run time has no name static: its rarity is not known, never assumed common.
 */
public final class Rarity {
    public static final String FILE = "rarity.json";
    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;
    /** An initializer of names sets at least this many item names. */
    private static final int MIN_NAMES = 100;
    /** The most bytes of code from the name to the store that belongs to it (seen: up to 0x20c). */
    private static final int MAX_DISTANCE = 0x400;
    /** A name the registration mentions more often than this (minecraft:air) does not name what follows. */
    private static final int MAX_CLUSTERS = 8;
    /** A virtual table has at most this many slots before {@code getRarity}. */
    private static final int MAX_SLOTS = 400;

    /** What the reader did not find as it expects: the binary changed, nothing is written. */
    public static final class Unexpected extends RuntimeException {
        Unexpected(String message) {
            super(message);
        }
    }

    private static void need(boolean condition, String message) {
        if (!condition) {
            throw new Unexpected(message);
        }
    }

    /** A rule of a {@code getRarity} override that reads the block of the item: these blocks, the rest of the class gets {@code others}. */
    record ByBlock(Map<Long, Integer> names, int others) {
    }

    /** A rule of a {@code getRarity} override that reads an int tag: {@code tag == value} gives {@code rarity}, else the inherited rule. */
    record ByTag(String tag, int value, int rarity) {
    }

    /** What {@link #getRarity} found: the function, its {@code getBaseRarity} slot, the upgrade table and the exempt names. */
    record GetRarity(long function, long slot, long table, int[] upgrade, Set<Long> exempt) {
    }

    private final Image image;
    private final Set<String> items;
    /** The item names by hash. */
    private final Map<Long, String> label = new HashMap<>();
    /** The name statics: address to hash. */
    private final TreeMap<Long, Long> statics = new TreeMap<>();
    private final List<Long> initializers = new ArrayList<>();
    private int size;

    private Rarity(Image image, Set<String> items) {
        need(image.windows, "the rarity is read from the Windows server binary");
        this.image = image;
        this.items = items;
        items.forEach(item -> label.put(fnv(item), item));
    }

    /**
     * @param binary the Windows server binary, or a Windows BDS zip (the binary is read from it, nothing is extracted)
     * @param items the item identifiers of the build (its Script API dump)
     * @return the contents of {@value #FILE}
     * @throws Unexpected if a step does not find what it expects
     */
    public static JsonObject read(java.nio.file.Path binary, Set<String> items, String build) throws java.io.IOException {
        return read(Image.load(binary), items, build);
    }

    public static String json(JsonObject rarity) {
        return dev.opencollab.paletter.tools.Json.PRETTY.toJson(rarity) + "\n";
    }

    static JsonObject read(Image image, Set<String> items, String build) {
        return new Rarity(image, items).read(build);
    }

    /**
     * @return the item identifiers of a build's Script API dump ({@code data/bds/<build>/dump.json.gz}): its items, and its
     * blocks and their items, which the item registry has too
     */
    public static Set<String> items(java.nio.file.Path buildData) throws java.io.IOException {
        try (java.io.Reader reader = new java.io.InputStreamReader(new java.util.zip.GZIPInputStream(
            java.nio.file.Files.newInputStream(buildData.resolve("dump.json.gz"))), StandardCharsets.UTF_8)) {
            JsonObject dump = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
            Map<String, String> blockItems = new HashMap<>();
            dump.getAsJsonObject("block_items").entrySet().forEach(e -> blockItems.put(e.getKey(), e.getValue().getAsString()));
            return items(dump.getAsJsonObject("items").keySet(), dump.getAsJsonObject("block_states").keySet(), blockItems);
        }
    }

    /** @return the items, the blocks and the blocks' items, the identifiers the reader looks for */
    public static Set<String> items(java.util.Collection<String> items, java.util.Collection<String> blocks, Map<String, String> blockItems) {
        Set<String> all = new TreeSet<>(items);
        all.addAll(blocks);
        all.addAll(blockItems.keySet());
        all.addAll(blockItems.values());
        return all;
    }

    static long fnv(String text) {
        long hash = FNV_OFFSET;
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            hash = hash * FNV_PRIME ^ (b & 0xff);
        }
        return hash;
    }

    private JsonObject read(String build) {
        nameStatics();
        List<Long> books = statics.entrySet().stream().filter(e -> e.getValue() == fnv("minecraft:enchanted_book")).map(Map.Entry::getKey).toList();
        need(!books.isEmpty(), "no name static of minecraft:enchanted_book");
        GetRarity getRarity = getRarity(books);
        long[] field = field(getRarity);
        long offset = field[0];
        int rarityIndex = (int) field[1];
        Set<Long> getters = new LinkedHashSet<>();
        for (int i = 2; i < field.length; i++) {
            getters.add(field[i]);
        }
        long registration = registration(offset);
        Map<String, Integer> stored = registered(registration, offset);
        need(stored.size() >= 20, "only " + stored.size() + " items with a rarity: the pattern no longer matches");

        // Every item class: the tables with the getBaseRarity getter, and the getRarity each has
        Map<Long, List<Long>> overrides = new TreeMap<>();
        Set<Long> classTables = new TreeSet<>();
        for (long getter : getters) {
            for (long site : image.wordsEqual(".rdata", getter)) {
                long table = site - getRarity.slot();
                classTables.add(table);
                long function = image.u64(table + rarityIndex * 8L);
                if (function != getRarity.function() && image.isCode(function)) {
                    overrides.computeIfAbsent(function, f -> new ArrayList<>()).add(table);
                }
            }
        }
        Map<String, Integer> fixed = new TreeMap<>();
        JsonArray tagged = new JsonArray();
        int blockRules = 0;
        for (Map.Entry<Long, List<Long>> override : overrides.entrySet()) {
            need(override.getValue().size() == 1, String.format(Locale.ROOT, "getRarity %#x is in %d tables", override.getKey(), override.getValue().size()));
            long table = override.getValue().getFirst();
            List<Instruction> code = decode(override.getKey());
            ByBlock byBlock = byBlock(code, this::staticAt);
            if (byBlock != null) {
                blockRules++;
                for (long member : skullMembers(byBlock, table, registration)) {
                    fixed.put(name(member), byBlock.names().getOrDefault(member, byBlock.others()));
                }
                continue;
            }
            ByTag byTag = byTag(code, getRarity);
            need(byTag != null, String.format(Locale.ROOT, "getRarity override %#x is neither by block nor by tag", override.getKey()));
            for (String item : constructed(table, registration)) {
                JsonObject rule = new JsonObject();
                rule.addProperty("item", item);
                rule.addProperty("tag", byTag.tag());
                rule.addProperty("int", byTag.value());
                rule.addProperty("rarity", rarityName(byTag.rarity()));
                tagged.add(rule);
            }
        }
        need(blockRules <= 1, blockRules + " getRarity overrides by block");
        constructorDefault(classTables, offset, registration);

        Set<Long> named = new java.util.HashSet<>(statics.values());
        JsonObject out = new JsonObject();
        out.addProperty("_generated", "Generated by `verify rarity` (tools, Rarity) from the Windows server binary of BDS " + build
            + ", which is not run. Do not edit: run the command again.");
        out.addProperty("bdsVersion", build);
        JsonObject base = new JsonObject();
        JsonArray unknown = new JsonArray();
        for (String item : new TreeSet<>(items)) {
            if (named.contains(fnv(item))) {
                base.addProperty(item, rarityName(stored.getOrDefault(item, 0)));
            } else {
                unknown.add(item);
            }
        }
        out.add("base", base);
        out.add("unknown", unknown);
        JsonObject enchanted = new JsonObject();
        for (int i = 0; i < getRarity.upgrade().length; i++) {
            enchanted.addProperty(rarityName(i), rarityName(getRarity.upgrade()[i]));
        }
        out.add("enchanted", enchanted);
        JsonArray exempt = new JsonArray();
        getRarity.exempt().stream().map(this::name).sorted().forEach(exempt::add);
        out.add("enchantedExempt", exempt);
        JsonObject fixedJson = new JsonObject();
        fixed.forEach((item, rarity) -> fixedJson.addProperty(item, rarityName(rarity)));
        out.add("fixed", fixedJson);
        out.add("tagged", tagged);
        out.addProperty("customDefault", rarityName(0));
        JsonObject anchors = new JsonObject();
        anchors.addProperty("getRarity", hex(getRarity.function()));
        anchors.addProperty("getBaseRaritySlot", hex(getRarity.slot()));
        anchors.addProperty("field", hex(offset));
        anchors.addProperty("registerItems", hex(registration));
        anchors.addProperty("nameStatics", statics.size());
        out.add("anchors", anchors);
        return out;
    }

    /** @return the add-on name of a value of the field: what {@code Item::getRarity} returns */
    private static String rarityName(int value) {
        // BDS's ItemRarity enum is in the documented order; RarityBinaryTest pins the names
        return dev.opencollab.paletter.item.component.Rarity.Value.known().get(value).value();
    }

    private static String hex(long value) {
        return "0x" + Long.toHexString(value);
    }

    private String name(long staticAddress) {
        String name = label.get(statics.get(staticAddress));
        need(name != null && items.contains(name), String.format(Locale.ROOT, "name static %#x is no item", staticAddress));
        return name;
    }

    // ----- 1. Name statics -------------------------------------------------------------------------------------------

    /**
     * Every static {@code HashedString} an initializer sets up, kept for the initializers that set at least
     * {@value #MIN_NAMES} item names (the item and the block names). Two forms, by how much the build inlines:
     * <pre>
     * A  movabs rax, hash; mov [rip+G], rax                                  (constructor inlined)
     * B  lea rcx, [rip+G]; lea r8, [rip+"name"]; movabs rdx, hash; call      (constructor called; the hash is checked)
     * </pre>
     */
    void nameStatics() {
        Map<Long, Map<Long, Long>> perFunction = new HashMap<>();
        for (long at : image.codeOccurrences(new byte[]{0x48, (byte) 0xb8})) {
            byte[] code = image.read(at, 17);
            if (code != null && code[10] == 0x48 && (code[11] & 0xff) == 0x89 && code[12] == 0x05) {
                long function = image.functionOf(at);
                if (function != 0) {
                    perFunction.computeIfAbsent(function, f -> new HashMap<>()).put(at + 17 + le32(code, 13), le64(code, 2));
                }
            }
        }
        for (long at : image.codeOccurrences(new byte[]{0x48, (byte) 0xba})) {
            byte[] code = image.read(at - 14, 25);
            if (code == null || code[0] != 0x48 || (code[1] & 0xff) != 0x8d || code[2] != 0x0d || code[7] != 0x4c || (code[8] & 0xff) != 0x8d
                || code[9] != 0x05 || (code[24] & 0xff) != 0xe8) {
                continue;
            }
            long function = image.functionOf(at);
            String text = image.text(at - 7 + 7 + le32(code, 10));
            long hash = le64(code, 16);
            if (function != 0 && text != null) {
                need(fnv(text) == hash, text + " is stored with hash " + Long.toHexString(hash) + ": not the hash of a HashedString");
                perFunction.computeIfAbsent(function, f -> new HashMap<>()).put(at - 14 + 7 + le32(code, 3), hash);
            }
        }
        for (Map.Entry<Long, Map<Long, Long>> function : new TreeMap<>(perFunction).entrySet()) {
            long names = function.getValue().values().stream().filter(label::containsKey).count();
            if (names < MIN_NAMES) {
                continue;
            }
            initializers.add(function.getKey());
            // Form A stores a short name with the same instructions inside its static: that is not a static of its own
            Long last = null;
            for (Map.Entry<Long, Long> name : new TreeMap<>(function.getValue()).entrySet()) {
                if (last == null || name.getKey() - last >= 0x30) {
                    statics.put(name.getKey(), name.getValue());
                    last = name.getKey();
                }
            }
        }
        need(!initializers.isEmpty() && initializers.size() <= 3, "expected the item and block name initializers, found " + initializers.size());
        Map<Long, Integer> gaps = new HashMap<>();
        Long previous = null;
        for (long address : statics.keySet()) {
            if (previous != null) {
                gaps.merge(address - previous, 1, Integer::sum);
            }
            previous = address;
        }
        need(!gaps.isEmpty(), "too few name statics");
        long gap = gaps.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        need(gap == 0x30 || gap == 0x38 || gap == 0x40, "name statics are " + Long.toHexString(gap) + " bytes apart");
        size = (int) gap;
    }

    /** @return the name static that an address is in, or null */
    private Long staticAt(long address) {
        Map.Entry<Long, Long> entry = statics.floorEntry(address);
        return entry != null && address - entry.getKey() < size ? entry.getKey() : null;
    }

    // ----- 2. Item::getRarity ------------------------------------------------------------------------------------------

    /**
     * The one virtual function that mentions the enchanted book's name static and the {@code "ench"} literal, whose first
     * call is virtual on its own object ({@code getBaseRarity}: the slot), that reads a table of three rarities by index for
     * a rarity up to rare ({@code cmp reg, 2}).
     */
    GetRarity getRarity(List<Long> books) {
        List<Long> ench = image.literals("ench");
        need(!ench.isEmpty(), "no \"ench\" literal");
        Set<Long> withEnch = functionsReferring(ench);
        List<GetRarity> found = new ArrayList<>();
        for (long book : books) {
            for (long function : functionsReferring(List.of(book))) {
                if (!withEnch.contains(function) || image.wordsEqual(".rdata", function).isEmpty()) {
                    continue;
                }
                GetRarity candidate = getRarityOf(decode(function), function, ench);
                if (candidate != null && found.stream().noneMatch(f -> f.function() == function)) {
                    found.add(candidate);
                }
            }
        }
        need(found.size() == 1, "expected one Item::getRarity, found " + found.size());
        return found.getFirst();
    }

    private GetRarity getRarityOf(List<Instruction> code, long function, List<Long> ench) {
        long slot = -1;
        long table = -1;
        boolean indexed = false;
        boolean bound = false;
        int objectTable = Register.NONE;
        Set<Long> exempt = new TreeSet<>();
        for (Instruction instruction : code) {
            if (slot < 0 && instruction.getMnemonic() == Mnemonic.MOV && instruction.getOp0Kind() == OpKind.REGISTER
                && instruction.getOp1Kind() == OpKind.MEMORY && instruction.getMemoryIndex() == Register.NONE) {
                if (objectTable == Register.NONE && instruction.getMemoryBase() == Register.RCX && instruction.getMemoryDisplacement64() == 0) {
                    objectTable = instruction.getOp0Register();
                } else if (objectTable != Register.NONE && instruction.getMemoryBase() == objectTable && instruction.getMemoryDisplacement64() > 0) {
                    slot = instruction.getMemoryDisplacement64();
                }
            }
            if (slot < 0 && instruction.getFlowControl() == FlowControl.CALL || slot < 0 && instruction.getFlowControl() == FlowControl.INDIRECT_CALL) {
                return null;
            }
            if (relative(instruction)) {
                long target = instruction.ipRelativeMemoryAddress();
                Long name = staticAt(target);
                if (name != null) {
                    exempt.add(name);
                } else if (instruction.getMnemonic() == Mnemonic.LEA && ".rdata".equals(sectionName(target)) && !ench.contains(target)) {
                    table = target;
                }
            }
            if (instruction.getMnemonic() == Mnemonic.MOV && instruction.getOp1Kind() == OpKind.MEMORY && instruction.getMemoryIndex() != Register.NONE
                && instruction.getMemoryIndexScale() == 4) {
                indexed = true;
            }
            if (instruction.getMnemonic() == Mnemonic.CMP && instruction.getOp0Kind() == OpKind.REGISTER && isImmediate(instruction.getOp1Kind())
                && instruction.getImmediate(1) == 2) {
                bound = true;
            }
        }
        if (slot < 0 || slot % 8 != 0 || table < 0 || !indexed || !bound) {
            return null;
        }
        int[] upgrade = new int[3];
        for (int i = 0; i < 3; i++) {
            upgrade[i] = (int) image.u32(table + 4L * i);
            need(upgrade[i] > i && upgrade[i] <= 3, "getRarity: odd upgrade table " + Arrays.toString(upgrade));
        }
        need(!exempt.isEmpty(), "getRarity names no item it leaves as it is");
        exempt.forEach(this::name);
        return new GetRarity(function, slot, table, upgrade, exempt);
    }

    // ----- 3. The field ------------------------------------------------------------------------------------------------

    /**
     * Every table with {@code Item::getRarity}: the function in its {@code getBaseRarity} slot is {@code mov eax, [rcx+D]; ret},
     * one {@code D} for all, and {@code getRarity} is in one slot of all.
     *
     * @return {D, the index of the getRarity slot, the getters...}
     */
    long[] field(GetRarity getRarity) {
        List<Long> sites = image.wordsEqual(".rdata", getRarity.function());
        need(!sites.isEmpty(), "getRarity is in no table");
        // A table starts where code takes its address (lea), within the run of code pointers before the slot
        Set<Long> candidates = new TreeSet<>();
        for (long site : sites) {
            for (long at = site; image.isCode(image.u64(at)) && site - at < 8L * MAX_SLOTS; at -= 8) {
                candidates.add(at);
            }
        }
        TreeSet<Long> starts = new TreeSet<>(leaTargets(candidates));
        Set<Long> index = new TreeSet<>();
        Set<Long> getters = new LinkedHashSet<>();
        for (long site : sites) {
            Long start = starts.floor(site);
            need(start != null && site - start < 8L * MAX_SLOTS, String.format(Locale.ROOT, "the table with getRarity at %#x has no start", site));
            index.add((site - start) / 8);
            getters.add(image.u64(start + getRarity.slot()));
        }
        need(index.size() == 1, "getRarity is in different slots: " + index);
        Set<Long> fields = new TreeSet<>();
        for (long getter : getters) {
            byte[] code = image.read(getter, 7);
            need(code != null && (code[0] & 0xff) == 0x8b && (code[1] & 0xff) == 0x81 && (code[6] & 0xff) == 0xc3,
                String.format(Locale.ROOT, "getBaseRarity %#x is not a field getter", getter));
            fields.add((long) le32(code, 2));
        }
        need(fields.size() == 1, "getBaseRarity reads different fields: " + fields);
        long[] result = new long[2 + getters.size()];
        result[0] = fields.iterator().next();
        result[1] = index.iterator().next();
        int i = 2;
        for (long getter : getters) {
            result[i++] = getter;
        }
        return result;
    }

    // ----- 4. The registration -----------------------------------------------------------------------------------------

    /** @return the one function that mentions at least five names and stores constants into the field: registerItems */
    long registration(long field) {
        Map<Long, Set<Long>> perFunction = new HashMap<>();
        for (Image.Reference reference : image.references(statics.keySet().stream().mapToLong(Long::longValue).toArray(), 1)) {
            long function = image.functionOf(reference.site());
            if (function != 0) {
                perFunction.computeIfAbsent(function, f -> new java.util.HashSet<>()).add(reference.target());
            }
        }
        List<Long> found = new ArrayList<>();
        for (Map.Entry<Long, Set<Long>> function : new TreeMap<>(perFunction).entrySet()) {
            if (function.getValue().size() >= 5 && !stores(decode(function.getKey()), field, new ArrayList<>()).isEmpty()) {
                found.add(function.getKey());
            }
        }
        need(found.size() == 1, "expected one function that names items and stores rarities (registerItems), found " + found.size());
        return found.getFirst();
    }

    /**
     * @param problems gets every other access to the field
     * @return the {@code mov dword [reg+field], imm} stores of a rarity: address to value
     */
    static Map<Long, Integer> stores(List<Instruction> code, long field, List<String> problems) {
        Map<Long, Integer> stores = new TreeMap<>();
        for (Instruction instruction : code) {
            if (!accessesField(instruction, field)) {
                continue;
            }
            if (instruction.getCode() == Code.MOV_RM32_IMM32 && instruction.getOp0Kind() == OpKind.MEMORY
                && instruction.getImmediate(1) >= 0 && instruction.getImmediate(1) <= 3) {
                stores.put(instruction.getIP(), (int) instruction.getImmediate(1));
            } else {
                problems.add(String.format(Locale.ROOT, "%#x: unexpected access to the rarity field: %s", instruction.getIP(), instruction));
            }
        }
        return stores;
    }

    private static boolean accessesField(Instruction instruction, long field) {
        for (int i = 0; i < instruction.getOpCount(); i++) {
            if (instruction.getOpKind(i) == OpKind.MEMORY) {
                int base = instruction.getMemoryBase();
                return instruction.getMemoryDisplacement64() == field && instruction.getMemoryIndex() == Register.NONE
                    && base != Register.NONE && base != Register.RIP && base != Register.RSP && base != Register.RBP;
            }
        }
        return false;
    }

    /** A run of mentions of one name static in the registration. */
    private record Cluster(long first, long last, long name) {
    }

    private List<Cluster> clusters(List<Instruction> code) {
        List<Cluster> clusters = new ArrayList<>();
        for (Instruction instruction : code) {
            Long name = relative(instruction) ? staticAt(instruction.ipRelativeMemoryAddress()) : null;
            if (name == null) {
                continue;
            }
            Cluster last = clusters.isEmpty() ? null : clusters.getLast();
            if (last != null && last.name() == name) {
                clusters.set(clusters.size() - 1, new Cluster(last.first(), instruction.getIP(), name));
            } else {
                clusters.add(new Cluster(instruction.getIP(), instruction.getIP(), name));
            }
        }
        return clusters;
    }

    /** @return the cluster an address follows: the last one that starts before it */
    private static Cluster before(List<Cluster> clusters, long address) {
        Cluster found = null;
        for (Cluster cluster : clusters) {
            if (cluster.first() > address) {
                break;
            }
            found = cluster;
        }
        return found;
    }

    /** @return the item each store of the registration belongs to (the item named last before it) and its rarity */
    Map<String, Integer> registered(long registration, long field) {
        List<Instruction> code = decode(registration);
        List<String> problems = new ArrayList<>();
        Map<Long, Integer> stores = stores(code, field, problems);
        List<Cluster> clusters = clusters(code);
        Map<Long, Integer> count = new HashMap<>();
        Map<Long, Long> first = new HashMap<>();
        for (Cluster cluster : clusters) {
            count.merge(cluster.name(), 1, Integer::sum);
            first.putIfAbsent(cluster.name(), cluster.first());
        }
        Map<String, Integer> rarity = new TreeMap<>();
        stores.forEach((at, value) -> {
            Cluster cluster = before(clusters, at);
            String name = cluster == null ? null : label.get(statics.get(cluster.name()));
            if (cluster == null) {
                problems.add(String.format(Locale.ROOT, "%#x: rarity store before any name", at));
            } else if (name == null || !items.contains(name)) {
                problems.add(String.format(Locale.ROOT, "%#x: rarity %d after a name that is no item: %s", at, value,
                    name != null ? name : Long.toHexString(statics.get(cluster.name()))));
            } else if (at - cluster.last() > MAX_DISTANCE) {
                problems.add(String.format(Locale.ROOT, "%#x: rarity %d is %#x bytes after %s", at, value, at - cluster.last(), name));
            } else if (count.get(cluster.name()) > MAX_CLUSTERS || first.get(cluster.name()) != cluster.first()) {
                problems.add(String.format(Locale.ROOT, "%#x: rarity %d after %s, which is not at its registration", at, value, name));
            } else if (rarity.containsKey(name) && rarity.get(name).intValue() != value) {
                problems.add(String.format(Locale.ROOT, "%#x: %s gets two rarities", at, name));
            } else {
                rarity.put(name, value);
            }
        });
        need(problems.isEmpty(), String.join("\n", problems));
        return rarity;
    }

    /**
     * @return the items whose class the table is: where the registration constructs it (stores the table, or calls a
     * function that does), the item named last before, at most {@value #MAX_DISTANCE} bytes away
     */
    List<String> constructed(long table, long registration) {
        List<Instruction> code = decode(registration);
        List<Cluster> clusters = clusters(code);
        Set<Long> constructors = functionsReferring(List.of(table));
        List<String> found = new ArrayList<>();
        for (long site : constructions(code, table, constructors)) {
            Cluster cluster = before(clusters, site);
            String name = cluster == null ? null : label.get(statics.get(cluster.name()));
            need(name != null && items.contains(name) && site - cluster.last() <= MAX_DISTANCE,
                String.format(Locale.ROOT, "the item class of table %#x is constructed at %#x after no item name", table, site));
            found.add(name);
        }
        need(!found.isEmpty(), String.format(Locale.ROOT, "the registration constructs no item of the class of table %#x", table));
        return found;
    }

    private static List<Long> constructions(List<Instruction> code, long table, Set<Long> constructors) {
        List<Long> sites = new ArrayList<>();
        for (Instruction instruction : code) {
            if (instruction.getMnemonic() == Mnemonic.LEA && relative(instruction) && instruction.ipRelativeMemoryAddress() == table
                || instruction.getCode() == Code.CALL_REL32_64 && constructors.contains(instruction.getNearBranchTarget())) {
                sites.add(instruction.getIP());
            }
        }
        return sites;
    }

    // ----- 5. Overrides ------------------------------------------------------------------------------------------------

    /**
     * The skull items' {@code getRarity}: the rarity by the name of the item's block, a leaf of one of these forms
     * (registers aside):
     * <pre>
     * mov r, [rdx+8]; mov eax, 1; test; je end; mov r, [r]; test; je end; mov r, [r+block]; test; je end
     * mov r2, [r+name]; mov eax, A; cmp r2, [rip+NAME_A]; je end
     * mov r2, [rip+NAME_B]; xor eax, eax; cmp [r+name], r2; sete al; inc eax
     * end: ret
     * </pre>
     * or (up to 1.26.45) with the block behind one more pointer:
     * <pre>
     * mov r, [rdx+8]; mov eax, 1; test; je end; mov r, [r]; test; je end; mov r, [r+block]; test; je end
     * mov r2, [r]; test; je end; mov r2, [r2+name]; mov eax, A; cmp r2, [rip+NAME_A]; je end
     * mov r, [r]; mov eax, 1; test; je end; mov r2, [rip+NAME_B]; xor eax, eax; cmp [r+name], r2; sete al; inc eax
     * end: ret
     * </pre>
     * NAME_A gives A, NAME_B 2, any other block 1.
     *
     * @param staticAt the name static an address is in, or null
     * @return the rule, or null if the code is not of these forms
     */
    static ByBlock byBlock(List<Instruction> code, java.util.function.LongFunction<Long> staticAt) {
        for (BlockForm form : BLOCK_FORMS) {
            ByBlock rule = byBlock(code, staticAt, form);
            if (rule != null) {
                return rule;
            }
        }
        return null;
    }

    /** A form of the skull {@code getRarity}: its mnemonics and where the parts are. */
    private record BlockForm(int[] mnemonics, int[] branches, int[] ones, int a, int compareA, int loadB, int xor, int sete, int inc) {}

    private static final List<BlockForm> BLOCK_FORMS = List.of(
        new BlockForm(new int[]{Mnemonic.MOV, Mnemonic.MOV, Mnemonic.TEST, Mnemonic.JE, Mnemonic.MOV, Mnemonic.TEST, Mnemonic.JE,
            Mnemonic.MOV, Mnemonic.TEST, Mnemonic.JE, Mnemonic.MOV, Mnemonic.MOV, Mnemonic.CMP, Mnemonic.JE, Mnemonic.MOV, Mnemonic.XOR,
            Mnemonic.CMP, Mnemonic.SETE, Mnemonic.INC, Mnemonic.RET}, new int[]{3, 6, 9, 13}, new int[]{1}, 11, 12, 14, 15, 17, 18),
        new BlockForm(new int[]{Mnemonic.MOV, Mnemonic.MOV, Mnemonic.TEST, Mnemonic.JE, Mnemonic.MOV, Mnemonic.TEST, Mnemonic.JE,
            Mnemonic.MOV, Mnemonic.TEST, Mnemonic.JE, Mnemonic.MOV, Mnemonic.TEST, Mnemonic.JE, Mnemonic.MOV, Mnemonic.MOV, Mnemonic.CMP,
            Mnemonic.JE, Mnemonic.MOV, Mnemonic.MOV, Mnemonic.TEST, Mnemonic.JE, Mnemonic.MOV, Mnemonic.XOR, Mnemonic.CMP, Mnemonic.SETE,
            Mnemonic.INC, Mnemonic.RET}, new int[]{3, 6, 9, 12, 16, 20}, new int[]{1, 18}, 14, 15, 21, 22, 24, 25));

    private static ByBlock byBlock(List<Instruction> code, java.util.function.LongFunction<Long> staticAt, BlockForm form) {
        if (code.size() != form.mnemonics().length) {
            return null;
        }
        for (int i = 0; i < form.mnemonics().length; i++) {
            if (code.get(i).getMnemonic() != form.mnemonics()[i]) {
                return null;
            }
        }
        long end = code.getLast().getIP();
        for (int i : form.branches()) {
            if (code.get(i).getNearBranchTarget() != end) {
                return null;
            }
        }
        for (int i : form.ones()) {
            Instruction one = code.get(i);
            if (one.getOp0Register() != Register.EAX || !isImmediate(one.getOp1Kind()) || one.getImmediate(1) != 1) {
                return null;
            }
        }
        Instruction a = code.get(form.a());
        if (a.getOp0Register() != Register.EAX || !isImmediate(a.getOp1Kind()) || !relative(code.get(form.compareA()))
            || !relative(code.get(form.loadB())) || code.get(form.xor()).getOp0Register() != Register.EAX
            || code.get(form.sete()).getOp0Register() != Register.AL || code.get(form.inc()).getOp0Register() != Register.EAX) {
            return null;
        }
        Long nameA = staticAt.apply(code.get(form.compareA()).ipRelativeMemoryAddress());
        Long nameB = staticAt.apply(code.get(form.loadB()).ipRelativeMemoryAddress());
        need(nameA != null && nameB != null, "the skull getRarity compares with something that is no name static");
        int rarityA = (int) a.getImmediate(1);
        need(rarityA >= 0 && rarityA <= 3, "the skull getRarity returns " + rarityA);
        Map<Long, Integer> names = new LinkedHashMap<>();
        names.put(nameA, rarityA);
        names.put(nameB, 2);
        return new ByBlock(names, 1);
    }

    /**
     * The members of the skull class: {@code registerItems} constructs it once, in a loop over the blocks of a group static
     * ({@code G}), which a function called just before the loop reads. {@code G} is built in a name initializer from an array
     * in read-only data of (name static, index) pairs, which holds both names the rule compares.
     */
    List<Long> skullMembers(ByBlock rule, long table, long registration) {
        // The array: pairs (name static, i) for i = 0, 1, ...; the one that holds the names of the rule
        List<Long> starts = new ArrayList<>();
        image.words(".rdata", (at, word) -> {
            if (statics.containsKey(word) && image.u64(at + 8) == 0) {
                starts.add(at);
            }
        });
        List<long[]> arrays = new ArrayList<>();
        for (long start : starts) {
            List<Long> names = new ArrayList<>();
            for (long at = start; statics.containsKey(image.u64(at)) && image.u64(at + 8) == names.size(); at += 16) {
                names.add(image.u64(at));
            }
            if (names.containsAll(rule.names().keySet())) {
                long[] array = new long[names.size() + 1];
                array[0] = start;
                for (int i = 0; i < names.size(); i++) {
                    array[i + 1] = names.get(i);
                }
                arrays.add(array);
            }
        }
        need(arrays.size() == 1, "expected one array of the skull blocks, found " + arrays.size());
        long[] array = arrays.getFirst();
        int length = array.length - 1;

        // The group static: built by the initializer that copies the rows, the first lea rcx, [rip+G] after the last row
        long lastRow = -1;
        long initializer = 0;
        for (Image.Reference reference : image.references(new long[]{array[0]}, 16 * length)) {
            long function = image.functionOf(reference.site());
            if (initializers.contains(function)) {
                need(initializer == 0 || initializer == function, "the skull blocks are read by two name initializers");
                initializer = function;
                lastRow = Math.max(lastRow, reference.site());
            }
        }
        need(initializer != 0, "no name initializer reads the array of the skull blocks");
        Long group = null;
        for (Instruction instruction : decode(initializer)) {
            if (instruction.getIP() <= lastRow) {
                continue;
            }
            if (instruction.getMnemonic() == Mnemonic.LEA && instruction.getOp0Register() == Register.RCX && relative(instruction)
                && image.isWritable(instruction.ipRelativeMemoryAddress())) {
                group = instruction.ipRelativeMemoryAddress();
            }
            if (instruction.getFlowControl() == FlowControl.CALL) {
                break;
            }
            need(instruction.getIP() - lastRow < 0x100, "the skull blocks are copied, but into no group static");
        }
        need(group != null, "the skull blocks are copied, but into no group static");

        // registerItems: the one call of a function that reads G comes shortly before the one construction of the class
        List<Instruction> code = decode(registration);
        List<Long> sites = constructions(code, table, functionsReferring(List.of(table)));
        need(sites.size() == 1, "registerItems constructs the skull class " + sites.size() + " times");
        Set<Long> readers = functionsReferring(List.of(group));
        List<Long> calls = code.stream().filter(i -> i.getCode() == Code.CALL_REL32_64 && readers.contains(i.getNearBranchTarget()))
            .map(Instruction::getIP).toList();
        need(calls.size() == 1 && calls.getFirst() < sites.getFirst() && sites.getFirst() - calls.getFirst() < MAX_DISTANCE,
            "registerItems does not loop over the skull blocks right before it constructs the class");

        List<Long> members = new ArrayList<>();
        for (int i = 1; i < array.length; i++) {
            name(array[i]);
            members.add(array[i]);
        }
        return members;
    }

    /**
     * The ominous banner's {@code getRarity}: if the stack's NBT has the int {@code key} (the only literal it mentions besides
     * {@code "ench"}) equal to {@code value} ({@code cmp dword [reg+8], value}) it returns a constant, else what
     * {@code Item::getRarity} returns: by a jump to it, or inlined (the same slot, table and exempt names).
     *
     * @return the rule, or null if the code is not of this form
     */
    ByTag byTag(List<Instruction> code, GetRarity getRarity) {
        Set<String> literals = new LinkedHashSet<>();
        Set<Long> names = new TreeSet<>();
        List<Long> values = new ArrayList<>();
        List<Long> constants = new ArrayList<>();
        boolean jumps = false;
        boolean inlined = false;
        for (Instruction instruction : code) {
            if (relative(instruction)) {
                long target = instruction.ipRelativeMemoryAddress();
                Long name = staticAt(target);
                String text = name == null && ".rdata".equals(sectionName(target)) ? image.text(target) : null;
                if (name != null) {
                    names.add(name);
                } else if (text != null && !text.equals("ench")) {
                    literals.add(text);
                }
                inlined |= target == getRarity.table();
            }
            if (instruction.getMnemonic() == Mnemonic.CMP && instruction.getOp0Kind() == OpKind.MEMORY && instruction.getMemoryDisplacement64() == 8
                && instruction.getMemoryIndex() == Register.NONE && isImmediate(instruction.getOp1Kind())) {
                values.add(instruction.getImmediate(1));
            }
            if (instruction.getMnemonic() == Mnemonic.MOV && instruction.getOp0Register() == Register.EAX && isImmediate(instruction.getOp1Kind())) {
                constants.add(instruction.getImmediate(1));
            }
            jumps |= instruction.getCode() == Code.JMP_REL32_64 && instruction.getNearBranchTarget() == getRarity.function();
        }
        if (literals.size() != 1 || values.size() != 1 || constants.size() != 1) {
            return null;
        }
        need(jumps || inlined && names.equals(getRarity.exempt()), "the getRarity by tag does not fall back to Item::getRarity");
        long rarity = constants.getFirst();
        need(rarity >= 0 && rarity <= 3, "the getRarity by tag returns " + rarity);
        return new ByTag(literals.iterator().next(), values.getFirst().intValue(), (int) rarity);
    }

    // ----- 6. The default ----------------------------------------------------------------------------------------------

    /**
     * The constructors of the item classes (the functions besides the registration that store one of their tables) that set
     * the field set it to 0; none sets another value. Else an item no store names would not be common.
     */
    void constructorDefault(Set<Long> tables, long field, long registration) {
        Set<Long> constructors = functionsReferring(new ArrayList<>(tables));
        // The registration constructs items too: its stores are the rarities of items
        constructors.remove(registration);
        int zero = 0;
        for (long constructor : constructors) {
            for (Instruction instruction : decode(constructor)) {
                if (instruction.getOpCount() == 0 || instruction.getOp0Kind() != OpKind.MEMORY || !accessesField(instruction, field)) {
                    continue;
                }
                boolean cleared = (instruction.getCode() == Code.MOV_RM32_IMM32 || instruction.getCode() == Code.MOV_RM64_IMM32)
                    && instruction.getImmediate(1) == 0;
                need(cleared, String.format(Locale.ROOT, "constructor %#x sets the rarity field: %s", constructor, instruction));
                zero++;
            }
        }
        need(zero > 0, "no item constructor sets the rarity field");
    }

    // ----- Helpers -----------------------------------------------------------------------------------------------------

    /** @return the addresses that a {@code lea reg, [rip+x]} of the code takes */
    private Set<Long> leaTargets(Set<Long> addresses) {
        Set<Long> found = new TreeSet<>();
        for (Image.Reference reference : image.references(addresses.stream().mapToLong(Long::longValue).toArray(), 1)) {
            byte[] opcode = image.read(reference.site() - 2, 2);
            if (opcode != null && (opcode[0] == 0x48 || opcode[0] == 0x4c) && (opcode[1] & 0xff) == 0x8d) {
                found.add(reference.target());
            }
        }
        return found;
    }

    /** @return the functions with an instruction that refers to one of the addresses */
    private Set<Long> functionsReferring(List<Long> targets) {
        long[] sorted = targets.stream().mapToLong(Long::longValue).sorted().toArray();
        Set<Long> functions = new TreeSet<>();
        for (Image.Reference reference : image.references(sorted, 1)) {
            long function = image.functionOf(reference.site());
            if (function != 0) {
                functions.add(function);
            }
        }
        return functions;
    }

    /** @return the instructions of a function; a leaf the unwind tables do not list ends at its first return */
    List<Instruction> decode(long start) {
        long end = image.functionEnd(start);
        boolean leaf = end == 0;
        byte[] code = image.read(start, leaf ? 0x200 : (int) (end - start));
        need(code != null, String.format(Locale.ROOT, "no code at %#x", start));
        return decode(code, start, leaf);
    }

    static List<Instruction> decode(byte[] code, long start, boolean untilReturn) {
        Decoder decoder = new Decoder(64, code);
        decoder.setIP(start);
        List<Instruction> list = new ArrayList<>();
        while (decoder.getIP() < start + code.length) {
            Instruction instruction = decoder.decode();
            list.add(instruction);
            if (untilReturn && instruction.getFlowControl() == FlowControl.RETURN) {
                break;
            }
        }
        return list;
    }

    private static boolean relative(Instruction instruction) {
        for (int i = 0; i < instruction.getOpCount(); i++) {
            if (instruction.getOpKind(i) == OpKind.MEMORY) {
                return instruction.isIPRelativeMemoryOperand();
            }
        }
        return false;
    }

    private static boolean isImmediate(int kind) {
        return kind == OpKind.IMMEDIATE8 || kind == OpKind.IMMEDIATE32 || kind == OpKind.IMMEDIATE8TO32 || kind == OpKind.IMMEDIATE8TO64
            || kind == OpKind.IMMEDIATE32TO64 || kind == OpKind.IMMEDIATE64 || kind == OpKind.IMMEDIATE16 || kind == OpKind.IMMEDIATE8TO16;
    }

    private String sectionName(long address) {
        Image.Section section = image.sectionOf(address);
        return section == null ? null : section.name();
    }

    private static int le32(byte[] bytes, int at) {
        return (bytes[at] & 0xff) | (bytes[at + 1] & 0xff) << 8 | (bytes[at + 2] & 0xff) << 16 | (bytes[at + 3] & 0xff) << 24;
    }

    private static long le64(byte[] bytes, int at) {
        return (le32(bytes, at) & 0xffffffffL) | (long) le32(bytes, at + 4) << 32;
    }
}
