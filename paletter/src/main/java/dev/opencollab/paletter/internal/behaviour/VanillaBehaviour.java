package dev.opencollab.paletter.internal.behaviour;

import dev.opencollab.paletter.annotation.Internal;
import dev.opencollab.paletter.behaviour.BehaviourKey;
import dev.opencollab.paletter.data.DataVersion;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtMap;

import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * The behaviour values of vanilla blocks and items of the bundled data versions, and where they come from: generated
 * code ({@code internal.behaviour.vanilla}, written by {@code behaviour import} in the tools) that builds this. A
 * {@code Paletter} asks for the versions it serves ({@link #bundled(List)}): the generated data builds the versions up to
 * the newest of them only (the classes of newer ones, such as a preview's, are never loaded), and the Paletters of the
 * same versions share what is kept of them ({@link #retain}). With {@code behaviour(false)} it never asks, so the
 * generated classes are never loaded. Immutable.
 * <p>
 * A palette of a version that has no data of its own uses the newest older one ({@link #version}), as for a preview.
 * Besides the values: what a capture's source said it post-processed, the values other captures disputed, both per
 * capture ({@link #note}, {@link #disputes}), the BDS defaults of custom content ({@link #customDefaults}) and the rules of
 * item rarity ({@link #rarityRules}), per version.
 */
@Internal
public final class VanillaBehaviour {
    /** The BDS default of a key for custom content, the version whose capture measured it, and that capture. */
    public record Default(@NonNull DataVersion captured, @NonNull Object value, Provenance.@NonNull Source source, @NonNull String reference) {
    }

    /** Another capture's value for the same block state or item. */
    public record Dispute(@NonNull Capture capture, @NonNull Object value) {
    }

    /**
     * A note ({@code alternative} null) or a dispute of a capture, for one key and one block or item: a value or a
     * {@link Cell}, for the versions {@code from} to {@code to} (positions in {@link #versions()}; a block's states may
     * differ between versions, so a mark holds for the versions its cell was made for).
     */
    record Mark(@Nullable Capture alternative, @NonNull Object value, int from, int to) {
    }

    /** A mark as the generated data gives it, its versions by name. */
    private record Given(MarkKey key, @Nullable Capture alternative, Object value, String from, String to) {
    }

    record MarkKey(Capture capture, BehaviourKey<?> key, String identifier) {
    }

    private final List<VanillaVersion> versions;
    /** The marks by capture, key and block or item; read by the tests. */
    final Map<MarkKey, List<Mark>> marks;
    /** The defaults each version's own capture measured, by version (oldest first), then key; shared by every instance. */
    private final NavigableMap<DataVersion, Map<BehaviourKey<?>, Default>> defaults;
    /** The defaults a data version uses ({@link #customDefaults}), resolved once per version and shared by its palettes. */
    private final Map<DataVersion, Map<BehaviourKey<?>, Default>> resolvedDefaults = new ConcurrentHashMap<>();
    /** The rarity rules each version's own capture read, by version (oldest first); shared by every instance. */
    private final NavigableMap<DataVersion, RarityRules> rarity;

    private VanillaBehaviour(List<VanillaVersion> versions, Map<MarkKey, List<Mark>> marks,
                             NavigableMap<DataVersion, Map<BehaviourKey<?>, Default>> defaults, NavigableMap<DataVersion, RarityRules> rarity) {
        this.versions = versions;
        this.marks = marks;
        this.defaults = defaults;
        this.rarity = rarity;
    }

    /** @return the values of every bundled version, built on each call: for tests and tools, a Paletter uses {@link #bundled(List)} */
    public static @NonNull VanillaBehaviour bundled() {
        return load(Integer.MAX_VALUE);
    }

    /**
     * The values {@linkplain #retain retained} for a list of served versions, one instance for every {@code Paletter} that
     * serves them, kept softly. Guarded by itself; read by the tests.
     */
    static final Map<List<DataVersion>, SoftReference<VanillaBehaviour>> RETAINED = new HashMap<>();

    /**
     * @param served the data versions to keep the values of
     * @return the bundled values of those versions only ({@link #retain}), the same instance for every supplier of the
     * same versions; the supplier holds none of it: a palette reads the values while it builds its columns and for a
     * provenance, and they are loaded again if the garbage collector cleared them in between
     */
    public static @NonNull Supplier<VanillaBehaviour> bundled(@NonNull List<DataVersion> served) {
        List<DataVersion> versions = List.copyOf(served);
        return () -> retained(versions);
    }

    /** @return the shared values of the versions ({@link #RETAINED}), trimmed again once the garbage collector cleared them */
    static @NonNull VanillaBehaviour retained(@NonNull List<DataVersion> versions) {
        synchronized (RETAINED) {
            SoftReference<VanillaBehaviour> kept = RETAINED.get(versions);
            VanillaBehaviour data = kept == null ? null : kept.get();
            if (data == null) {
                RETAINED.values().removeIf(reference -> reference.get() == null);
                data = load(versions.stream().mapToInt(DataVersion::protocolVersion).max().orElseThrow()).retain(versions);
                RETAINED.put(versions, new SoftReference<>(data));
            }
            return data;
        }
    }

    /** For tests: drops the retained values, as the garbage collector may. */
    static void clear() {
        synchronized (RETAINED) {
            RETAINED.clear();
        }
    }

    /**
     * Loads the generated classes and builds the values. By name, not by a reference: the library compiles without the
     * generated package, so the generator (which runs on the compiled library) can always write it again (docs/updating.md).
     *
     * @param newestProtocol the protocol of the newest served version: newer versions are not built
     */
    private static VanillaBehaviour load(int newestProtocol) {
        try {
            return (VanillaBehaviour) Class.forName(GENERATED).getMethod("load", int.class).invoke(null, newestProtocol);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("The generated behaviour data " + GENERATED + " is missing or broken: run "
                + "./gradlew :tools:generateBehaviour", e);
        }
    }

    /** The generated class that builds the bundled values. */
    public static final String GENERATED = "dev.opencollab.paletter.internal.behaviour.vanilla.BehaviourData";

    /** @return the versions, oldest first */
    public @NonNull List<VanillaVersion> versions() {
        return versions;
    }

    /** @return the values of a version: of its own name, else of the newest one not newer by protocol; null if there is none */
    public @Nullable VanillaVersion version(@NonNull DataVersion version) {
        for (VanillaVersion candidate : versions) {
            if (candidate.version().name().equals(version.name())) {
                return candidate;
            }
        }
        for (int i = versions.size() - 1; i >= 0; i--) {
            if (versions.get(i).version().protocolVersion() <= version.protocolVersion()) {
                return versions.get(i);
            }
        }
        return null;
    }

    /**
     * The values a set of data versions uses: the versions they {@linkplain #version resolve to} and the marks of those. The
     * values themselves are shared with this instance, not copied.
     *
     * @param served the data versions to keep the values of
     * @return the values of those versions only; this instance if they use all of its versions
     */
    public @NonNull VanillaBehaviour retain(@NonNull Collection<DataVersion> served) {
        boolean[] used = new boolean[versions.size()];
        for (DataVersion version : served) {
            VanillaVersion values = version(version);
            if (values != null) {
                used[versions.indexOf(values)] = true;
            }
        }
        // Old position -> new position, -1 for a version none of them uses
        int[] kept = new int[versions.size()];
        List<VanillaVersion> retained = new ArrayList<>();
        for (int i = 0; i < kept.length; i++) {
            kept[i] = used[i] ? retained.size() : -1;
            if (used[i]) {
                retained.add(versions.get(i));
            }
        }
        if (retained.size() == versions.size()) {
            return this;
        }
        // A mark holds for consecutive versions, so for consecutive kept ones too: from the first kept in its range to the last
        Map<MarkKey, List<Mark>> retainedMarks = new HashMap<>();
        marks.forEach((key, list) -> {
            List<Mark> retainedList = new ArrayList<>();
            for (Mark mark : list) {
                int from = -1;
                int to = -1;
                for (int i = mark.from(); i <= mark.to(); i++) {
                    if (kept[i] != -1) {
                        from = from == -1 ? kept[i] : from;
                        to = kept[i];
                    }
                }
                if (from != -1) {
                    retainedList.add(new Mark(mark.alternative(), mark.value(), from, to));
                }
            }
            if (!retainedList.isEmpty()) {
                retainedMarks.put(key, List.copyOf(retainedList));
            }
        });
        return new VanillaBehaviour(List.copyOf(retained), Map.copyOf(retainedMarks), defaults, rarity);
    }

    /**
     * @param version the values the capture decided in (a mark may hold for some versions only)
     * @param states the {@code states} compound of a block state; empty for an item
     * @return how the capture's source post-processed its value of the key for a block state or item, or null
     */
    public @Nullable String note(@NonNull VanillaVersion version, @NonNull Capture capture, @NonNull BehaviourKey<?> key,
                                 @NonNull String identifier, @NonNull NbtMap states) {
        int at = versions.indexOf(version);
        String note = null;
        for (Mark mark : marks.getOrDefault(new MarkKey(capture, key, identifier), List.of())) {
            if (mark.alternative() == null && mark.from() <= at && at <= mark.to() && valueOf(mark, states) instanceof String text) {
                note = text;
            }
        }
        return note;
    }

    /** @return what other captures said where they disagree with the capture's value and nothing settles it */
    public @NonNull List<Dispute> disputes(@NonNull VanillaVersion version, @NonNull Capture capture, @NonNull BehaviourKey<?> key,
                                           @NonNull String identifier, @NonNull NbtMap states) {
        int at = versions.indexOf(version);
        List<Dispute> disputes = List.of();
        for (Mark mark : marks.getOrDefault(new MarkKey(capture, key, identifier), List.of())) {
            Object value = mark.alternative() == null || mark.from() > at || at > mark.to() ? null : valueOf(mark, states);
            if (value != null) {
                if (disputes.isEmpty()) {
                    disputes = new ArrayList<>();
                }
                disputes.add(new Dispute(mark.alternative(), value));
            }
        }
        return disputes.isEmpty() ? disputes : List.copyOf(disputes);
    }

    private static @Nullable Object valueOf(Mark mark, NbtMap states) {
        return mark.value() instanceof Cell cell ? cell.get(states) : mark.value();
    }

    /** @return the BDS default of a key for custom content of the version without the component ({@link #customDefaults}), or null */
    public @Nullable Default customDefault(@NonNull DataVersion version, @NonNull BehaviourKey<?> key) {
        return customDefaults(version).get(key);
    }

    /**
     * The BDS defaults of custom content a data version uses, by key: of each key, what the version's own capture measured,
     * else the measurement of the newest older release ({@link Default#captured} says which: the value is inherited). A
     * preview's measurements are its own palettes' only: no other version, older or newer, uses them.
     *
     * @return a few entries, the same instance for every palette of the version
     */
    public @NonNull Map<BehaviourKey<?>, Default> customDefaults(@NonNull DataVersion version) {
        return resolvedDefaults.computeIfAbsent(version, v -> {
            Map<BehaviourKey<?>, Default> found = new LinkedHashMap<>();
            for (Map.Entry<DataVersion, Map<BehaviourKey<?>, Default>> measured : defaults.descendingMap().entrySet()) {
                DataVersion captured = measured.getKey();
                if (captured.name().equals(v.name()) || !captured.isPreview() && captured.protocolVersion() <= v.protocolVersion()) {
                    measured.getValue().forEach(found::putIfAbsent);
                }
            }
            return Map.copyOf(found);
        });
    }

    /**
     * The rules of item rarity a data version uses: its own capture's, else the newest older release's; like
     * {@link #customDefaults}, a preview's rules are its own palettes' only.
     *
     * @return the rules, the same instance for every palette of the version; null if no capture read any
     */
    public @Nullable RarityRules rarityRules(@NonNull DataVersion version) {
        for (Map.Entry<DataVersion, RarityRules> captured : rarity.descendingMap().entrySet()) {
            DataVersion by = captured.getKey();
            if (by.name().equals(version.name()) || !by.isPreview() && by.protocolVersion() <= version.protocolVersion()) {
                return captured.getValue();
            }
        }
        return null;
    }

    /**
     * @param generated every version of the generated data, oldest first, of which it may build the oldest only; a mark
     *                  must name versions of these. None: the versions built
     */
    public static @NonNull Builder builder(@NonNull DataVersion @NonNull ... generated) {
        return new Builder(List.of(generated));
    }

    /** What the generated data calls: the versions oldest first, then the marks and defaults. */
    public static final class Builder {
        private final List<DataVersion> generated;
        private final List<VanillaVersion> versions = new ArrayList<>();
        private final List<Given> marks = new ArrayList<>();
        private final NavigableMap<DataVersion, Map<BehaviourKey<?>, Default>> defaults = new TreeMap<>();
        private final NavigableMap<DataVersion, RarityRules> rarity = new TreeMap<>();
        private final Map<Object, Object> pool = new HashMap<>();
        private final Map<String, BlockSchema.Parsed> schemas = new HashMap<>();
        private @Nullable VanillaVersionBuilder current;

        private Builder(List<DataVersion> generated) {
            this.generated = generated;
        }

        /** @return the builder of the next version, from the values of the version before (none for the first) */
        public @NonNull VanillaVersionBuilder version(@NonNull DataVersion version) {
            finish();
            current = new VanillaVersionBuilder(version, versions.isEmpty() ? null : versions.getLast(), schemas);
            return current;
        }

        private void finish() {
            if (current != null) {
                versions.add(current.build(pool));
                current = null;
            }
        }

        /**
         * Says how the capture's source post-processed its values of the key for a block (a value or a {@link Cell}) or item,
         * in the versions {@code from} to {@code to}.
         */
        public @NonNull Builder note(@NonNull DataVersion from, @NonNull DataVersion to, @NonNull Capture capture, @NonNull BehaviourKey<?> key,
                                     @NonNull String identifier, @NonNull Object note) {
            marks.add(new Given(new MarkKey(capture, key, identifier), null, note, from.name(), to.name()));
            return this;
        }

        /**
         * Says what {@code alternative} said where it disagrees with the capture (a value or a {@link Cell}, null where it does
         * not), in the versions {@code from} to {@code to}.
         */
        public @NonNull Builder dispute(@NonNull DataVersion from, @NonNull DataVersion to, @NonNull Capture capture, @NonNull BehaviourKey<?> key,
                                        @NonNull String identifier, @NonNull Capture alternative, @NonNull Object values) {
            marks.add(new Given(new MarkKey(capture, key, identifier), Objects.requireNonNull(alternative), values, from.name(), to.name()));
            return this;
        }

        /** Sets the BDS default of a key for custom content as the version's own capture measured it. */
        public @NonNull Builder customDefault(@NonNull DataVersion version, @NonNull BehaviourKey<?> key, @NonNull Object value,
                                              Provenance.@NonNull Source source, @NonNull String reference) {
            defaults.computeIfAbsent(version, v -> new LinkedHashMap<>()).put(key, new Default(version, value, source, reference));
            return this;
        }

        /** Sets the rules of item rarity as the version's own capture read them. */
        public @NonNull Builder rarityRules(@NonNull DataVersion version, @NonNull RarityRules rules) {
            rarity.put(version, Objects.requireNonNull(rules));
            return this;
        }

        /**
         * @throws IllegalArgumentException if a mark names a version that is not generated, or its versions are out of order
         * @throws IllegalStateException if the versions built are not the oldest generated ones, in order
         */
        public @NonNull VanillaBehaviour build() {
            finish();
            List<String> built = versions.stream().map(v -> v.version().name()).toList();
            List<String> names = generated.isEmpty() ? built : generated.stream().map(DataVersion::name).toList();
            if (built.size() > names.size() || !names.subList(0, built.size()).equals(built)) {
                throw new IllegalStateException("Built " + built + ", not the oldest of the generated versions " + names);
            }
            Map<MarkKey, List<Mark>> byKey = new HashMap<>();
            for (Given given : marks) {
                int from = names.indexOf(given.from());
                int to = names.indexOf(given.to());
                if (from < 0 || to < from) {
                    throw new IllegalArgumentException("A mark of " + given.key() + " for versions " + given.from() + " to " + given.to()
                        + " of " + names);
                }
                // A mark of versions newer than the built ones only is dropped, one that reaches into them is cut short
                if (from < built.size()) {
                    byKey.computeIfAbsent(given.key(), k -> new ArrayList<>())
                        .add(new Mark(given.alternative(), given.value(), from, Math.min(to, built.size() - 1)));
                }
            }
            byKey.replaceAll((key, list) -> List.copyOf(list));
            NavigableMap<DataVersion, Map<BehaviourKey<?>, Default>> measured = new TreeMap<>();
            defaults.forEach((version, measuredByKey) -> measured.put(version, Map.copyOf(measuredByKey)));
            return new VanillaBehaviour(List.copyOf(versions), Map.copyOf(byKey), Collections.unmodifiableNavigableMap(measured),
                Collections.unmodifiableNavigableMap(new TreeMap<>(rarity)));
        }
    }
}
