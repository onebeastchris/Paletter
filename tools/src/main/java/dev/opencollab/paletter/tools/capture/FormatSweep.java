package dev.opencollab.paletter.tools.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.model.Fixtures;
import dev.opencollab.paletter.tools.model.Model;
import dev.opencollab.paletter.tools.model.Model.Component;
import dev.opencollab.paletter.tools.model.Model.Field;
import dev.opencollab.paletter.tools.capture.addon.AddonGenerator;
import dev.opencollab.paletter.tools.model.rule.Leaf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The format sweep of {@code spec-capture --format-sweep}: the add-on's {@code format_version} is the one thing a normal
 * capture never varies, so a wire value that depends on it (a bit BDS sets only for formats from some version on) looks
 * like a constant. The versions asked are the ones BDS itself ships: the {@code behavior_packs/vanilla_<version>} folders of
 * the server ({@link #packVersions}, 1.14 to the build's own), up to the capture's format (the reference). No other source
 * names versions: the wiki's format histories, the binary's texts and the docs' {@code minFormatVersion} were hints that
 * missed boundaries.
 * <ul>
 *     <li>every component's base at every version;</li>
 *     <li>a component BDS rejects at the capture's format (its base, the fixtures' {@code sweepValues}, each beside a control
 *     of the same format, as the envelope of the file changes with the format);</li>
 *     <li>every field with its sample, found by a {@link Search} over the versions: a few BDS loads, each with the midpoints
 *     the last one left open, until every change of what BDS does with the field is pinned between two neighbouring
 *     versions.</li>
 * </ul>
 * The report ({@code format-sweep.json} next to the capture) lists, per component and key, what BDS refused and which
 * wire leaves differ from the reference, with the bits that differ for numbers: evidence for a hand transform (BDS decides).
 * {@code infer} reads the capture itself for the rejected components ({@code FormatInference}: each variant against the control of its
 * own format).
 */
final class FormatSweep {
    /** The folders of BDS's vanilla behaviour packs, one per format version it ships ({@code vanilla_1.21.70}). */
    private static final Pattern PACK = Pattern.compile("vanilla_(\\d+\\.\\d+(?:\\.\\d+)?)");
    /** At most this many loads of one sweep: 56 versions take 7 rounds of halving, one more for a fallback to every version. */
    static final int MAX_ROUNDS = 10;

    private FormatSweep() {
    }

    /**
     * The format versions of BDS's own vanilla behaviour packs, oldest first, with three numbers ({@code vanilla_1.14} is
     * {@code 1.14.0}). BDS 1.26.66.1 ships {@code vanilla_1.14} to {@code vanilla_1.26.66}.
     *
     * @throws IOException when the server has none
     */
    static List<String> packVersions(Path behaviorPacks) throws IOException {
        TreeSet<String> versions = new TreeSet<>(AddonGenerator::compare);
        try (Stream<Path> packs = Files.list(behaviorPacks)) {
            packs.filter(Files::isDirectory).map(pack -> PACK.matcher(pack.getFileName().toString())).filter(Matcher::matches)
                .map(m -> m.group(1).chars().filter(ch -> ch == '.').count() == 1 ? m.group(1) + ".0" : m.group(1)).forEach(versions::add);
        }
        if (versions.isEmpty()) {
            throw new IOException("no vanilla_<version> behaviour pack in " + behaviorPacks);
        }
        return List.copyOf(versions);
    }

    /** The versions a sweep asks at: the pack versions up to the reference {@code top}, and {@code top}. */
    static List<String> versions(List<String> packs, String top) {
        TreeSet<String> versions = new TreeSet<>(AddonGenerator::compare);
        packs.stream().filter(v -> AddonGenerator.compare(v, top) <= 0).forEach(versions::add);
        versions.add(top);
        return List.copyOf(versions);
    }

    /**
     * Adds the first round to a generator made with {@link AddonGenerator#empty}: every base at every version, a rejected
     * component's controls and {@code sweepValues}, and the first versions of each field's {@link Search}.
     *
     * @return the searches of the fields, for the next rounds ({@link #observe}, {@link #ask})
     */
    static List<Search> plan(AddonGenerator generator, Fixtures fixtures, List<String> versions) {
        Model model = generator.model();
        List<Search> searches = new ArrayList<>();
        for (Component c : model.components()) {
            if (fixtures.skip(c.id(), null) != null) {
                continue;
            }
            if (rejected(fixtures, c)) {
                for (String format : versions) {
                    generator.atFormat(c.id(), format, "", null);
                    generator.controlAt(c.id(), format);
                    fixtures.sweepValues(c.id()).forEach(value -> generator.atFormat(c.id(), format, "", value));
                }
                continue;
            }
            for (String format : versions) {
                generator.atFormat(c.id(), format, "", null);
            }
            for (Field f : c.fields()) {
                // as in the spec add-on: a skipped field (every variant's identifier) would only be noise in the log
                if (!fixtures.skipped(c.id(), f.path()) && f.types().stream().noneMatch(t -> t.type().equals("object") || t.type().equals("map"))) {
                    searches.add(new Search(c.id(), f.path(), versions));
                }
            }
        }
        ask(generator, searches);
        return searches;
    }

    /** Adds a variant per version the searches ask next. @return how many were added: none when every search is done */
    static int ask(AddonGenerator generator, List<Search> searches) {
        int added = 0;
        for (Search search : searches) {
            for (String format : search.next()) {
                AddonGenerator.Variant v = generator.atFormat(search.component, format, search.path, null);
                if (v == null) {
                    search.dropped = true; // the field cannot be set
                    break;
                }
                search.asked(format, key(v));
                added++;
            }
        }
        return added;
    }

    /** Records what BDS did with the variants the searches asked ({@link #signature}). */
    static void observe(List<Search> searches, Map<String, Map<String, Leaf>> leaves, Map<String, List<String>> log, AddonGenerator generator) {
        Map<String, String> identifiers = new HashMap<>();
        generator.variants().forEach(v -> identifiers.put(key(v), v.identifier()));
        for (Search search : searches) {
            search.pending.forEach((format, key) -> search.seen(format, signature(leaves.get(key), log.getOrDefault(identifiers.get(key), List.of()))));
            search.pending.clear();
        }
    }

    /**
     * What BDS did with a variant, comparable across formats: its errors (without file names and identifiers), or the wire
     * it sent.
     */
    static String signature(Map<String, Leaf> wire, List<String> lines) {
        TreeSet<String> errors = new TreeSet<>();
        for (String line : lines) {
            if (line.startsWith("ERROR")) {
                errors.add(line.replaceFirst("^.*\\| ", "").replaceAll("(blocks|items)/[a-z0-9_]+\\.json|paletter:[a-z0-9_]+", ""));
            }
        }
        if (!errors.isEmpty() || wire == null) {
            return Search.REJECTED + " " + errors;
        }
        return "sent " + new TreeMap<>(wire);
    }

    /**
     * The search of one field over the versions ({@code domain}, oldest first): first both ends, then, between two asked
     * versions that answered differently, the version in the middle, until each change sits between neighbours. That holds
     * if each answer covers one run of versions. Checked: an answer seen again after another one, or the field accepted at a
     * version and rejected at a later one, makes the search ask every version ({@link #full}) and is reported.
     */
    static final class Search {
        static final String REJECTED = "rejected";
        final String component;
        final String path;
        final List<String> domain;
        /** What BDS answered, by version index. */
        final TreeMap<Integer, String> seen = new TreeMap<>();
        /** Asked in the add-on of this round: version -> variant key. */
        final Map<String, String> pending = new LinkedHashMap<>();
        /** The answers did not fit the assumption: every version is asked. */
        boolean full;
        /** The field cannot be set; nothing to search. */
        boolean dropped;

        Search(String component, String path, List<String> domain) {
            this.component = component;
            this.path = path;
            this.domain = List.copyOf(domain);
        }

        void asked(String format, String key) {
            pending.put(format, key);
        }

        void seen(String format, String signature) {
            seen.put(domain.indexOf(format), signature);
        }

        /** The versions to ask in the next round: none when the search is done. */
        List<String> next() {
            if (dropped) {
                return List.of();
            }
            TreeSet<Integer> indices = new TreeSet<>();
            if (seen.isEmpty()) {
                indices.add(0);
                indices.add(domain.size() - 1);
            } else if (full || (full = !monotonic())) {
                for (int i = 0; i < domain.size(); i++) {
                    indices.add(i);
                }
            } else {
                Integer previous = null;
                for (int i : seen.keySet()) {
                    if (previous != null && i > previous + 1 && !seen.get(previous).equals(seen.get(i))) {
                        indices.add((previous + i) / 2);
                    }
                    previous = i;
                }
            }
            indices.removeAll(seen.keySet());
            return indices.stream().map(domain::get).toList();
        }

        /** Whether every answer covers one run of the asked versions, and no rejection follows an acceptance. */
        boolean monotonic() {
            List<String> runs = new ArrayList<>();
            boolean accepted = false;
            for (String signature : seen.values()) {
                if (accepted && signature.startsWith(REJECTED)) {
                    return false;
                }
                accepted |= !signature.startsWith(REJECTED);
                if (runs.isEmpty() || !runs.getLast().equals(signature)) {
                    if (runs.contains(signature)) {
                        return false;
                    }
                    runs.add(signature);
                }
            }
            return true;
        }

        /** The versions where the answer changes against the version before (the transitions), once the search is done. */
        List<String> transitions() {
            List<String> out = new ArrayList<>();
            String before = null;
            for (Map.Entry<Integer, String> e : seen.entrySet()) {
                if (before != null && !before.equals(e.getValue())) {
                    out.add(domain.get(e.getKey()));
                }
                before = e.getValue();
            }
            return out;
        }
    }

    /** Whether BDS rejected the component at the current format: it does not know it, or calls it deprecated. */
    static boolean rejected(Fixtures fixtures, Component c) {
        return fixtures.fact(c.id(), "", "unknown") || fixtures.fact(c.id(), "", "deprecated");
    }

    /**
     * Per component and key ({@code ""}: the base) and format: whether BDS took the variant and how its wire differs
     * from the reference, the variant at the generator's top format.
     *
     * @param leaves the wire of each variant BDS sent ({@code block <id>} / {@code item <id>})
     * @param log      the content log per variant identifier
     * @param searches the field searches: their transitions, and whether they had to ask every version
     */
    static JsonObject report(AddonGenerator generator, String bdsVersion, String top, Map<String, Map<String, Leaf>> leaves,
                             Map<String, List<String>> log, List<Search> searches) {
        Map<String, Search> byField = new HashMap<>();
        searches.forEach(s -> byField.put(s.component + " " + s.path, s));
        Map<String, Map<String, Map<String, AddonGenerator.Variant>>> grouped = new TreeMap<>();
        for (AddonGenerator.Variant v : generator.variants()) {
            if (v.role().equals("control")) {
                continue; // only compared with, by the mapping inference
            }
            grouped.computeIfAbsent(v.componentId(), k -> new TreeMap<>()).computeIfAbsent(group(v), k -> new TreeMap<>(AddonGenerator::compare))
                .put(v.format(), v);
        }
        JsonObject components = new JsonObject();
        grouped.forEach((component, byPath) -> {
            JsonObject paths = new JsonObject();
            byPath.forEach((path, byFormat) -> {
                AddonGenerator.Variant reference = byFormat.get(top);
                Map<String, Leaf> referenceWire = reference == null ? null : leaves.get(key(reference));
                JsonObject formats = new JsonObject();
                JsonArray same = new JsonArray();
                byFormat.forEach((format, v) -> {
                    if (v == reference) {
                        return;
                    }
                    Map<String, Leaf> wire = leaves.get(key(v));
                    List<String> errors = log.getOrDefault(v.identifier(), List.of()).stream().filter(l -> l.startsWith("ERROR")).toList();
                    JsonObject entry = new JsonObject();
                    entry.addProperty("accepted", wire != null && errors.isEmpty());
                    if (!errors.isEmpty()) {
                        entry.addProperty("error", errors.getFirst().replaceFirst("^.*\\| ", ""));
                    }
                    JsonObject differs = referenceWire == null || wire == null ? new JsonObject() : differences(referenceWire, wire);
                    if (!differs.isEmpty()) {
                        entry.add("differs", differs);
                    }
                    if (differs.isEmpty() && errors.isEmpty() && wire != null && referenceWire != null) {
                        same.add(format);
                    } else {
                        formats.add(format, entry);
                    }
                });
                JsonObject result = new JsonObject();
                result.addProperty("reference", top + (referenceWire == null ? " (rejected or not sent: nothing to compare with)" : ""));
                result.add("formats", formats);
                if (!same.isEmpty()) {
                    result.add("sameAsReference", same);
                }
                Search search = byField.get(component + " " + path);
                if (search != null) {
                    JsonArray transitions = new JsonArray();
                    search.transitions().forEach(transitions::add);
                    result.add("transitions", transitions);
                    if (search.full) {
                        result.addProperty("nonMonotonic", "BDS's answers did not change once per kind over the versions: every version asked");
                    }
                }
                paths.add(path, result);
            });
            components.add(component, paths);
        });
        JsonObject json = new JsonObject();
        json.addProperty(Model.GENERATED_KEY, "Generated by `./gradlew :tools:run --args=\"capture spec --format-sweep\"`: the base of each component at "
            + "every format version of BDS's vanilla packs, each field at the versions its search asked, against the reference at " + top + ". Do not edit.");
        json.addProperty("bdsVersion", bdsVersion);
        json.add("components", components);
        return json;
    }

    /** {@code (base)}, {@code (base) <value>} for a whole value of the fixtures' {@code sweepValues}, or the field path. */
    private static String group(AddonGenerator.Variant v) {
        return v.path().isEmpty() ? "(base)" + (v.value() == null ? "" : " " + v.value()) : v.path();
    }

    private static JsonObject differences(Map<String, Leaf> reference, Map<String, Leaf> wire) {
        JsonObject differs = new JsonObject();
        TreeSet<String> paths = new TreeSet<>(reference.keySet());
        paths.addAll(wire.keySet());
        for (String path : paths) {
            Leaf a = reference.get(path);
            Leaf b = wire.get(path);
            if (a != null && a.equals(b)) {
                continue;
            }
            JsonObject leaf = new JsonObject();
            leaf.addProperty("reference", a == null ? "absent" : a.toString());
            leaf.addProperty("value", b == null ? "absent" : b.toString());
            if (a != null && b != null && a.value() instanceof Number x && b.value() instanceof Number y
                && !(x instanceof Float) && !(x instanceof Double)) {
                leaf.addProperty("differingBits", Long.toBinaryString(x.longValue() ^ y.longValue()));
            }
            differs.add(path, leaf);
        }
        return differs;
    }

    private static String key(AddonGenerator.Variant v) {
        return v.kind() + " " + v.identifier();
    }
}
