package dev.opencollab.paletter.tools.verify;

import dev.opencollab.paletter.internal.block.BlockStates;
import dev.opencollab.paletter.tools.capture.bds.BdsDump;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static dev.opencollab.paletter.tools.verify.DiffText.*;

/** Two Script API dumps of BDS ({@link Diff#scriptApi}). */
final class BdsDiff extends DiffBuilder {
    static Diff scriptApi(BdsDump before, BdsDump after) {
        BdsDiff bds = new BdsDiff();
        Set<String> blocksBefore = before.blockStates().isEmpty() ? before.blockDefaults().keySet() : before.blockStates().keySet();
        Set<String> blocksAfter = after.blockStates().isEmpty() ? after.blockDefaults().keySet() : after.blockStates().keySet();
        bds.put("new blocks", difference(new TreeSet<>(blocksAfter), new TreeSet<>(blocksBefore)).stream()
            .map(name -> name + " " + compact(after.blockStates().getOrDefault(name, Map.of()))).toList());
        bds.put("removed blocks", List.copyOf(difference(new TreeSet<>(blocksBefore), new TreeSet<>(blocksAfter))));

        List<String> states = new ArrayList<>();
        before.blockStates().forEach((name, x) -> {
            Map<String, List<Object>> y = after.blockStates().get(name);
            if (y == null || x.equals(y)) {
                return;
            }
            Set<String> keys = new TreeSet<>(x.keySet());
            keys.addAll(y.keySet());
            List<String> parts = new ArrayList<>();
            for (String key : keys) {
                if (!x.containsKey(key)) {
                    parts.add("+" + key + "=" + y.get(key));
                } else if (!y.containsKey(key)) {
                    parts.add("-" + key);
                } else if (!x.get(key).equals(y.get(key))) {
                    parts.add(key + ": " + x.get(key) + " -> " + y.get(key));
                }
            }
            states.add(name + ": " + String.join("; ", parts));
        });
        bds.put("block state changes", states);

        List<String> defaults = new ArrayList<>();
        before.blockDefaults().forEach((name, x) -> {
            var y = after.blockDefaults().get(name);
            if (y != null && !x.equals(y)) {
                defaults.add(name + ": " + compact(BlockStates.states(x)) + " -> " + compact(BlockStates.states(y)));
            }
        });
        bds.put("block default changes", defaults);

        bds.put("new items", difference(after.items().keySet(), before.items().keySet()).stream()
            .map(name -> name + " " + describeItem(after.items().get(name))).toList());
        bds.put("removed items", List.copyOf(difference(before.items().keySet(), after.items().keySet())));
        // Script API component changes usually hit hundreds of items at once: one line per component
        List<String> items = new ArrayList<>();
        Map<String, List<String>> componentChanges = new TreeMap<>();
        before.items().forEach((name, x) -> {
            BdsDump.Item y = after.items().get(name);
            if (y == null || x.equals(y)) {
                return;
            }
            if (x.maxStackSize() != y.maxStackSize() || x.maxDurability() != y.maxDurability()
                || !Objects.equals(x.localizationKey(), y.localizationKey())) {
                items.add(name + ": " + describeItem(x) + " -> " + describeItem(y));
            }
            difference(new TreeSet<>(y.components()), new TreeSet<>(x.components()))
                .forEach(c -> componentChanges.computeIfAbsent("+" + c, k -> new ArrayList<>()).add(name));
            difference(new TreeSet<>(x.components()), new TreeSet<>(y.components()))
                .forEach(c -> componentChanges.computeIfAbsent("-" + c, k -> new ArrayList<>()).add(name));
        });
        bds.put("item changes (stack size, durability, localization key)", items);
        bds.put("Script API item components (+ added to, - removed from)", componentChanges.entrySet().stream()
            .map(e -> e.getKey() + ": " + e.getValue().size() + " items" + (e.getValue().size() <= 10 ? " " + e.getValue()
                : ", e.g. " + e.getValue().subList(0, 5))).toList());

        bds.scriptTags("item tags", before.itemTags(), after.itemTags());
        bds.scriptTags("block tags", before.blockTags(), after.blockTags());

        List<String> blockItems = new ArrayList<>();
        Set<String> names = new TreeSet<>(before.blockItems().keySet());
        names.addAll(after.blockItems().keySet());
        for (String name : names) {
            if (!Objects.equals(before.blockItems().get(name), after.blockItems().get(name))) {
                blockItems.add(name + ": " + before.blockItems().get(name) + " -> " + after.blockItems().get(name));
            }
        }
        bds.put("block to item changes", blockItems);
        bds.put("addon errors", after.errors());
        return bds.diff;
    }

    private static String describeItem(BdsDump.Item item) {
        return "(stack " + item.maxStackSize() + (item.maxDurability() > 0 ? ", durability " + item.maxDurability() : "")
            + ", key " + item.localizationKey() + ", components " + item.components() + ")";
    }

    private void scriptTags(String what, Map<String, List<String>> before, Map<String, List<String>> after) {
        put("new " + what, difference(after.keySet(), before.keySet()).stream()
            .map(tag -> tag + ": " + after.get(tag)).toList());
        put("removed " + what, List.copyOf(difference(before.keySet(), after.keySet())));
        List<String> changed = new ArrayList<>();
        for (String tag : new TreeSet<>(before.keySet())) {
            if (!after.containsKey(tag)) {
                continue;
            }
            Set<String> added = difference(new TreeSet<>(after.get(tag)), new TreeSet<>(before.get(tag)));
            Set<String> removed = difference(new TreeSet<>(before.get(tag)), new TreeSet<>(after.get(tag)));
            if (!added.isEmpty() || !removed.isEmpty()) {
                changed.add(tag + ": +" + added + " -" + removed);
            }
        }
        put(what + " membership", changed);
    }
}
