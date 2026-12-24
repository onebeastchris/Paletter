package dev.opencollab.paletter.internal.behaviour;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import dev.opencollab.paletter.Palette;
import dev.opencollab.paletter.annotation.Internal;
import dev.opencollab.paletter.behaviour.BehaviourKey;
import dev.opencollab.paletter.behaviour.BlockBehaviour;
import dev.opencollab.paletter.behaviour.BlockValues;
import dev.opencollab.paletter.behaviour.ItemBehaviour;
import dev.opencollab.paletter.behaviour.ItemValues;
import dev.opencollab.paletter.internal.block.BlockRegistry;
import dev.opencollab.paletter.internal.block.RegisteredBlock;
import dev.opencollab.paletter.block.RegisteredBlockState;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.internal.block.IntIndex;
import dev.opencollab.paletter.item.RegisteredItem;
import dev.opencollab.paletter.property.Properties;
import org.cloudburstmc.nbt.NbtMap;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The behaviour values of the blocks and items of one {@link Palette}, behind {@link Palette#resolve(dev.opencollab.paletter.vanilla.BedrockBlockState)} and
 * {@link dev.opencollab.paletter.item.ResolvedItem#behaviour()}. Thread safe.
 * <p>
 * Vanilla values come from the bundled captures of the palette's data version (an older capture's value when the
 * version has none, see {@link Provenance#inherited()}); keys the captures lack fall back to what the component data
 * BDS sends says (use duration of food, ...). Values come from BDS directly wherever possible (what BDS sends,
 * Paletter's own captures) and from third-party dumps otherwise ({@link Provenance#thirdParty()}); sources that disagree
 * without BDS evidence settling it are {@link Provenance#disputed()}.
 * <p>
 * Custom blocks and items, and vanilla items a layer overrides, are read from the component data the palette sends for
 * them, converted to the engine units of the key: e.g. {@code minecraft:friction} 0.4 is {@link BlockBehaviour#FRICTION}
 * 0.6, {@code minecraft:collision_box} in pixels is a {@code BlockShape} in blocks. A custom block or item without the
 * component gets BDS's default for the key as the palette's version measured it (an older release's when it did not,
 * {@link Provenance#inherited()}), if it is known; else there is no value ({@link Provenance#unknownDefault()}).
 * <p>
 * Values are kept in dense columns, one per key ({@link BehaviourKey#ordinal()}), all built by {@link #load} in one pass:
 * {@code Paletter.Builder#build()} and {@link Palette#extend} call it, and a palette they did not compile builds them on
 * its first read, under this behaviour's monitor. Once they are built, no read touches the vanilla values: the rarity
 * rules and the defaults of custom content are read once, when the behaviour of a vanilla palette is made, and an
 * extension of custom content only never reads them (an override of a vanilla item does, when it is built). The handles
 * ({@link BlockValues}, {@link ItemValues}) are a behaviour and a position in its columns. A palette that extends another
 * one ({@link Palette#extend}) has the other one's states first: their handles and columns are the other palette's (their
 * values are the same), and only the states the layers added have columns here. A {@link Provenance} is only built by
 * {@link #provenance} and {@link #explain}, for debugging: they read the vanilla values, loading them again if the garbage
 * collector cleared them.
 */
@Internal
public final class Behaviour {
    private static final int KEYS = BlockBehaviour.keys().size() + ItemBehaviour.keys().size();

    private final Palette palette;
    private final BlockRegistry blocks;
    /**
     * The vanilla values, asked for only when the columns or a provenance are built: a resolution and its handle need none.
     * Never kept here: the supplier gives the values shared by the Paletters of the same versions, held softly, so once the
     * columns are built a palette holds no second copy of them. Null with {@code Paletter.Builder#behaviour(false)}: nothing
     * loads them (the generated classes are not even loaded), and asking for a value throws.
     */
    private final @Nullable Supplier<VanillaBehaviour> data;
    /**
     * The BDS defaults of custom content of the palette's version ({@link VanillaBehaviour#customDefaults}): a few entries,
     * the instance every palette of the version shares, and its extensions too (they have the same version).
     */
    private final Map<BehaviourKey<?>, VanillaBehaviour.Default> defaults;
    /** The rules of item rarity of the palette's version ({@link VanillaBehaviour#rarityRules}), shared like {@link #defaults}. */
    private final @Nullable RarityRules rarityRules;
    /** The behaviour of the palette this one extends, whose states come first here; null if there is none. */
    private final @Nullable Behaviour parent;
    /** The behaviour of the palette this one extends, whose items this one shares by instance; null if there is none. */
    private final @Nullable Behaviour itemParent;
    /** The number of states of {@link #parent}: the states from this position on are this behaviour's own. */
    private final int base;
    /** The columns of the own states by key ordinal, null until built; written under the lock, read without it. */
    private final @Nullable Column[] blockColumns = new Column[KEYS];
    /**
     * The own items, in the order of their columns: the items the palette's registry itself defines, which are all of
     * them for a vanilla palette and the added and overridden ones for an extension (the others are the parent's, with
     * the parent's columns, see {@link #item}).
     */
    private final List<RegisteredItem> items;
    /** The position of an own item in {@link #items} by runtime id, or -1. */
    private final IntIndex positions;
    /** The handles of the own items by position, made on first use ({@link #itemHandle}). */
    private final @Nullable ItemValues[] itemHandles;
    private final @Nullable Column[] itemColumns = new Column[KEYS];
    /** Whether {@link #load} built the columns; written after them, so a reader that sees it sees them. */
    private volatile boolean loaded;

    private Behaviour(Palette palette, @Nullable Supplier<VanillaBehaviour> data, @Nullable Behaviour parent) {
        this.palette = palette;
        this.data = data;
        if (parent != null) {
            this.defaults = parent.defaults;
            this.rarityRules = parent.rarityRules;
        } else if (data == null) {
            this.defaults = Map.of();
            this.rarityRules = null;
        } else {
            // The root is made when its palette is compiled: the vanilla values are read here, never on a read of a value
            VanillaBehaviour all = data.get();
            this.defaults = all.customDefaults(palette.version());
            this.rarityRules = all.rarityRules(palette.version());
        }
        this.blocks = palette.blocks();
        boolean extending = parent != null && blocks.extendsStatesOf(parent.blocks);
        this.parent = extending ? parent : null;
        this.itemParent = parent;
        this.base = extending ? parent.blocks.size() : 0;
        this.items = palette.items().ownDefinitions();
        this.positions = new IntIndex(items.size());
        this.itemHandles = new ItemValues[items.size()];
        for (int i = 0; i < items.size(); i++) {
            positions.put(items.get(i).getRuntimeId(), i);
        }
    }

    /**
     * @param parent the behaviour of the palette this one extends (its block states come first in this one), or null
     */
    public static @NonNull Behaviour of(@NonNull Palette palette, @NonNull VanillaBehaviour data, @Nullable Behaviour parent) {
        Objects.requireNonNull(data);
        return of(palette, () -> data, parent);
    }

    /**
     * @param data the vanilla values, asked for now if {@code parent} is null and again when the columns or a provenance
     *             need them; null if behaviour values are switched off ({@code Paletter.Builder#behaviour(false)})
     * @param parent the behaviour of the palette this one extends (its block states come first in this one), or null
     */
    public static @NonNull Behaviour of(@NonNull Palette palette, @Nullable Supplier<VanillaBehaviour> data, @Nullable Behaviour parent) {
        return new Behaviour(Objects.requireNonNull(palette), data, parent);
    }

    // ---- Handles and columns ----

    /**
     * A handle is two fields, made on each call: inlined into the caller, the JIT keeps them in registers and allocates
     * nothing (a cached handle would cost a memory load more per lookup).
     *
     * @param index a dense index of the palette's {@link BlockRegistry}, see {@link BlockRegistry#indexOf}
     * @return the handle of the state there: of the palette this one extends for a state they share
     */
    public @NonNull BlockValues block(int index) {
        // A loop, not a call on the parent: the JIT does not inline recursion, and the handle would escape
        Behaviour owner = this;
        while (index < owner.base) {
            owner = owner.parent;
        }
        return new BlockValues(owner, index - owner.base);
    }

    /**
     * @param index the index of a {@link BlockValues} of this behaviour
     * @return its state
     */
    public @NonNull RegisteredBlockState stateAt(int index) {
        return blocks.byIndex(base + index);
    }

    /**
     * @return the handle of an item of the palette, of the palette this one extends for an item they share (the same instance), see {@link #block(int)}; null if the item is not of the palette
     */
    public @Nullable ItemValues item(@NonNull RegisteredItem item) {
        // The oldest behaviour that has this instance owns the handle, so one item has one handle in a palette and its extensions.
        // A loop, not a call on the parent, for the same reason as in {@link #block(int)}
        Behaviour owner = null;
        int found = -1;
        for (Behaviour candidate = this; candidate != null; candidate = candidate.itemParent) {
            int position = candidate.positionOf(item);
            if (position >= 0) {
                owner = candidate;
                found = position;
            }
        }
        return owner == null ? null : owner.itemHandle(found);
    }

    /**
     * The handle of an own item, made once: unlike {@link #block(int)}'s, the lookup of an item (a loop over the palettes and
     * an index probe) is too large for the JIT to inline into every caller, so a handle made per call is not scalar-replaced
     * and allocates (24 bytes per lookup in {@code HotPathTest} once the suite has made the call sites polymorphic).
     * {@link ItemValues} is immutable with final fields: a race makes two equal handles, of which one stays.
     */
    private ItemValues itemHandle(int position) {
        ItemValues handle = itemHandles[position];
        if (handle == null) {
            itemHandles[position] = handle = new ItemValues(this, position);
        }
        return handle;
    }

    private int positionOf(RegisteredItem item) {
        int position = positions.get(item.getRuntimeId());
        return position < 0 || items.get(position) != item ? -1 : position;
    }

    /**
     * @return the rules of item rarity of the palette's version ({@link VanillaBehaviour#rarityRules}), one instance per
     * version; null if no capture read them for it or an older release, or behaviour values are switched off
     */
    public @Nullable RarityRules rarityRules() {
        return rarityRules;
    }

    /**
     * @param index the index of an {@link ItemValues} of this behaviour
     * @return its item
     */
    public @NonNull RegisteredItem itemAt(int index) {
        return items.get(index);
    }

    /**
     * @return the values of a key for the own states of this behaviour, by the index of their {@link BlockValues}
     * @throws IllegalArgumentException if the key is not a block key
     * @throws IllegalStateException if behaviour values are switched off
     */
    public @NonNull Column blockColumn(@NonNull BehaviourKey<?> key) {
        Column column = blockColumns[key.ordinal()];
        if (column != null) {
            return column;
        }
        require(key, BehaviourKey.Owner.BLOCK);
        load();
        return Objects.requireNonNull(blockColumns[key.ordinal()]);
    }

    /**
     * @return the values of a key for the items of this behaviour, by the index of their {@link ItemValues}
     * @throws IllegalArgumentException if the key is not an item key
     * @throws IllegalStateException if behaviour values are switched off
     */
    public @NonNull Column itemColumn(@NonNull BehaviourKey<?> key) {
        Column column = itemColumns[key.ordinal()];
        if (column != null) {
            return column;
        }
        require(key, BehaviourKey.Owner.ITEM);
        load();
        return Objects.requireNonNull(itemColumns[key.ordinal()]);
    }

    /**
     * Builds the block and item column of every key now, instead of on the first read. Called for the palettes a
     * {@code Paletter} compiles and their extensions, unless behaviour values are switched off.
     *
     * @throws IllegalStateException if behaviour values are switched off
     */
    public void load() {
        if (!loaded) {
            loadNow();
        }
    }

    private synchronized void loadNow() {
        if (loaded) {
            return;
        }
        if (data == null) {
            throw switchedOff();
        }
        Lookup lookup = new Lookup();
        buildBlocks(lookup);
        buildItems(lookup);
        loaded = true;
    }

    /** For tests: whether {@link #load} built the columns. */
    public boolean loaded() {
        return loaded;
    }

    /** What the values of one own state are read from, looked up once for all keys. */
    private record OwnState(RegisteredBlockState state, @Nullable Properties properties, @Nullable List<String> components,
                            VanillaVersion.@Nullable BlockEntry entry) {
    }

    /** One pass over the own states, then a column per key from what the pass looked up. */
    private void buildBlocks(Lookup lookup) {
        OwnState[] states = new OwnState[blocks.size() - base];
        for (int i = 0; i < states.length; i++) {
            RegisteredBlockState state = blocks.byIndex(base + i);
            RegisteredBlock block = blocks.block(state.identifier());
            Properties properties = block == null ? null : block.properties(state);
            states[i] = state.isCustom()
                ? new OwnState(state, properties, block == null ? null : block.components(state).stream().map(c -> c.name()).toList(), null)
                : new OwnState(state, properties, null, entry(state, lookup));
        }
        Object[] values = new Object[states.length];
        for (BehaviourKey<?> key : BlockBehaviour.keys()) {
            for (int i = 0; i < values.length; i++) {
                values[i] = value(states[i], key, lookup);
            }
            blockColumns[key.ordinal()] = Column.of(values);
        }
    }

    private void buildItems(Lookup lookup) {
        // The component names of each item, null for a vanilla item without components
        List<@Nullable List<String>> components = new ArrayList<>(items.size());
        for (RegisteredItem item : items) {
            components.add(item.isCustom() || !item.components().isEmpty() ? item.components().stream().map(c -> c.name()).toList() : null);
        }
        Object[] values = new Object[items.size()];
        for (BehaviourKey<?> key : ItemBehaviour.keys()) {
            for (int i = 0; i < values.length; i++) {
                values[i] = value(items.get(i), components.get(i), key, lookup);
            }
            itemColumns[key.ordinal()] = Column.of(values);
        }
    }

    // ---- Where a value comes from ----

    /**
     * @return where the value of a block state comes from: always present for custom blocks (a default that is not
     * known has {@link Provenance#unknownDefault()}), null for vanilla states nothing says anything about
     */
    public @Nullable Provenance provenance(@NonNull RegisteredBlockState state, @NonNull BehaviourKey<?> key) {
        Value value = resolve(state, key);
        return value == null ? null : value.provenance;
    }

    /**
     * @return where the value of an item comes from, like {@link #provenance(RegisteredBlockState, BehaviourKey)}
     */
    public @Nullable Provenance provenance(@NonNull RegisteredItem item, @NonNull BehaviourKey<?> key) {
        Value value = resolve(item, key);
        return value == null ? null : value.provenance;
    }

    /**
     * @return the value of a block state and where it comes from, in one line
     */
    public @NonNull String explain(@NonNull RegisteredBlockState state, @NonNull BehaviourKey<?> key) {
        return explain(resolve(state, key), state, key);
    }

    /**
     * @return the value of an item and where it comes from, in one line
     */
    public @NonNull String explain(@NonNull RegisteredItem item, @NonNull BehaviourKey<?> key) {
        return explain(resolve(item, key), item, key);
    }

    /** @return the exception of a {@code getOrThrow} that finds no value, saying why */
    public @NonNull IllegalStateException missing(@NonNull RegisteredBlockState state, @NonNull BehaviourKey<?> key) {
        return new IllegalStateException(key + " of " + state + " has no value (get returns null, getOrElse takes a fallback): " + explain(state, key));
    }

    /** @return the exception of a {@code getOrThrow} that finds no value, saying why */
    public @NonNull IllegalStateException missing(@NonNull RegisteredItem item, @NonNull BehaviourKey<?> key) {
        return new IllegalStateException(key + " of " + item + " has no value (get returns null, getOrElse takes a fallback): " + explain(item, key));
    }

    private String explain(@Nullable Value value, Object subject, BehaviourKey<?> key) {
        String version = palette.version().name();
        if (value == null) {
            return "no value: no source has " + key + " for " + subject + " in " + version;
        }
        Provenance provenance = value.provenance;
        if (value.value == null) {
            return "no value: " + provenance.reference() + " (" + provenance.source() + "), " + version;
        }
        StringBuilder text = new StringBuilder().append(value.value).append(" from ").append(shortHashes(provenance.reference()))
            .append(" (").append(provenance.source()).append(provenance.thirdParty() ? ", third party" : "").append("), ")
            .append(provenance.captured().name());
        if (provenance.inherited()) {
            text.append(", inherited by ").append(version);
        }
        if (provenance.postProcessed()) {
            text.append("; post-processed: ").append(provenance.postProcessing());
        }
        for (Provenance.Alternative alternative : provenance.alternatives()) {
            text.append("; disputed: ").append(alternative.value()).append(" from ").append(shortHashes(alternative.reference()))
                .append(" (").append(alternative.source()).append("), ").append(alternative.captured().name());
        }
        return text.toString();
    }

    /** {@code CloudburstMC/Data@0021592b1a42...} as {@code CloudburstMC/Data@0021592}. */
    private static String shortHashes(String reference) {
        return reference.replaceAll("@([0-9a-f]{7})[0-9a-f]{33}\\b", "@$1");
    }

    // ---- Resolution: the value of a key and where it comes from; the columns are built from it ----

    /** A value (null: unknown) and where it comes from. */
    public record Value(@Nullable Object value, @NonNull Provenance provenance) {
    }

    public @Nullable Value resolve(@NonNull RegisteredBlockState state, @NonNull BehaviourKey<?> key) {
        require(key, BehaviourKey.Owner.BLOCK);
        return state.isCustom() ? customBlock(state, key) : vanilla(state, key, new Lookup());
    }

    public @Nullable Value resolve(@NonNull RegisteredItem item, @NonNull BehaviourKey<?> key) {
        require(key, BehaviourKey.Owner.ITEM);
        Lookup lookup = new Lookup();
        return item.isCustom() || !item.components().isEmpty() ? customItem(item, key, lookup) : vanilla(item, key, lookup);
    }

    /**
     * The vanilla values one {@link #load} or one resolution reads, asked for the first time a vanilla state or item needs
     * them and then the same instance throughout (the marks of a provenance belong to the instance its values came from).
     */
    private final class Lookup {
        private @Nullable VanillaBehaviour all;
        private @Nullable VanillaVersion values;
        private boolean found;

        VanillaBehaviour all() {
            if (all == null) {
                all = data.get();
            }
            return all;
        }

        /** @return the bundled values of the palette's version (of the newest older one), or null if there are none */
        @Nullable VanillaVersion values() {
            if (!found) {
                values = all().version(palette.version());
                found = true;
            }
            return values;
        }
    }

    /**
     * A bundled value of a block state ({@code states}) or of an item ({@code states} empty); the capture that decided it is
     * looked up only when asked for (the value path needs it only where there is a wire value too).
     */
    private record Hit(@NonNull Object value, @NonNull VanillaVersion values, @NonNull BehaviourKey<?> key, @NonNull String identifier,
                       @NonNull NbtMap states, boolean item) {
        Capture capture() {
            return Objects.requireNonNull(item ? values.itemCapture(identifier, key) : values.capture(identifier, key, states));
        }
    }

    /** @return the bundled values of a vanilla block state, or null if there are none */
    private VanillaVersion.@Nullable BlockEntry entry(RegisteredBlockState state, Lookup lookup) {
        VanillaVersion values = lookup.values();
        VanillaVersion.BlockEntry entry = values == null ? null : values.block(state.identifier());
        return entry != null && entry.covers(state.states()) ? entry : null;
    }

    /** @return the bundled value of a vanilla block state, its {@link #entry}, or null if there is none */
    private @Nullable Hit blockHit(RegisteredBlockState state, VanillaVersion.@Nullable BlockEntry entry, BehaviourKey<?> key, Lookup lookup) {
        Object value = entry == null ? null : VanillaVersion.value(entry, key, state.states());
        return value == null ? null : new Hit(value, lookup.values(), key, state.identifier(), state.states(), false);
    }

    /** @return the bundled value of a vanilla item, or null if there is none */
    private @Nullable Hit itemHit(RegisteredItem item, BehaviourKey<?> key, Lookup lookup) {
        VanillaVersion values = lookup.values();
        Object value = values == null ? null : values.item(item.getIdentifier(), key);
        return value == null ? null : new Hit(value, values, key, item.getIdentifier(), NbtMap.EMPTY, true);
    }

    private @Nullable Value vanilla(RegisteredBlockState state, BehaviourKey<?> key, Lookup lookup) {
        RegisteredBlock block = blocks.block(state.identifier());
        Value wire = block == null ? null : vanillaWire(key, block.properties(state));
        return choose(blockHit(state, entry(state, lookup), key, lookup), wire, lookup);
    }

    private @Nullable Value vanilla(RegisteredItem item, BehaviourKey<?> key, Lookup lookup) {
        return choose(itemHit(item, key, lookup), vanillaWire(key, item.properties()), lookup);
    }

    private @Nullable Value customBlock(RegisteredBlockState state, BehaviourKey<?> key) {
        RegisteredBlock block = blocks.block(state.identifier());
        if (block == null) {
            return null;
        }
        return custom(key, block.properties(state), block.components(state).stream().map(c -> c.name()).toList(),
            block.origin().layer());
    }

    private @Nullable Value customItem(RegisteredItem item, BehaviourKey<?> key, Lookup lookup) {
        List<String> names = item.components().stream().map(c -> c.name()).toList();
        if (item.isCustom()) {
            return custom(key, item.properties(), names, item.origin().layer());
        }
        // A vanilla item a layer overrides: the components the layer set win over every vanilla value
        Value value = userSet(key, item.properties(), names, item.origin().layer());
        return value != null ? value : vanilla(item, key, lookup);
    }

    /**
     * Direct evidence of the version beats a third-party dump and a capture of an older version; among direct sources
     * of the version the stronger kind decides ({@link Provenance.Source}: captures before the wire).
     */
    private @Nullable Value choose(@Nullable Hit stored, @Nullable Value wire, Lookup lookup) {
        return switch (choice(stored, wire != null)) {
            case NONE -> null;
            case STORED -> captured(stored, lookup);
            case WIRE -> wire;
        };
    }

    private enum Choice { NONE, STORED, WIRE }

    /**
     * The one decision both paths make: which of the stored capture and the wire value gives the value (or neither). The value
     * path and the provenance path only differ in what they build from the answer.
     */
    private Choice choice(@Nullable Hit stored, boolean hasWire) {
        if (!hasWire) {
            return stored == null ? Choice.NONE : Choice.STORED;
        }
        if (stored == null) {
            return Choice.WIRE;
        }
        Capture capture = stored.capture();
        boolean inherited = !capture.version().name().equals(palette.version().name());
        return !capture.source().thirdParty() && !inherited ? Choice.STORED : Choice.WIRE;
    }

    private @Nullable Value vanillaWire(BehaviourKey<?> key, Properties properties) {
        Object value = WireRules.value(key, properties);
        if (value == null) {
            return null;
        }
        DataVersion version = palette.version();
        return new Value(value, new Provenance(Provenance.Source.WIRE, "component data", version, version));
    }

    /** @return the value of a component the user set, or null if the user did not set the key */
    private @Nullable Value userSet(BehaviourKey<?> key, Properties properties, List<String> components, @Nullable String layer) {
        Object value = userValue(key, properties, components);
        if (value == null) {
            return null;
        }
        DataVersion version = palette.version();
        return new Value(value, new Provenance(Provenance.Source.USER, "layer " + layer, version, version));
    }

    private static @Nullable Object userValue(BehaviourKey<?> key, Properties properties, List<String> components) {
        if (components.stream().noneMatch(WireRules.components(key)::contains)) {
            return null;
        }
        return WireRules.value(key, properties);
    }

    /**
     * A custom block or item: the user's component, else what Paletter sends for it anyway, else BDS's default for the
     * key, else unknown.
     */
    private Value custom(BehaviourKey<?> key, Properties properties, List<String> components, @Nullable String layer) {
        Value user = userSet(key, properties, components, layer);
        if (user != null) {
            return user;
        }
        DataVersion version = palette.version();
        Object sent = WireRules.value(key, properties);
        if (sent != null) {
            return new Value(sent, new Provenance(Provenance.Source.WIRE, "component data Paletter sends, not set by the user",
                version, version));
        }
        VanillaBehaviour.Default fallback = defaults.get(key);
        if (fallback == null) {
            return new Value(null, Provenance.unknownDefault(version));
        }
        return new Value(fallback.value(), new Provenance(Provenance.Source.BDS_DEFAULT,
            fallback.source() + " " + fallback.reference(), fallback.captured(), version));
    }

    private Value captured(Hit hit, Lookup lookup) {
        Capture capture = hit.capture();
        VanillaBehaviour all = lookup.all();
        List<Provenance.Alternative> alternatives = all.disputes(hit.values(), capture, hit.key(), hit.identifier(), hit.states()).stream()
            .map(d -> new Provenance.Alternative(d.capture().source(), d.capture().reference(), d.capture().version(), d.value()))
            .toList();
        return new Value(hit.value(), new Provenance(capture.source(), capture.reference(), capture.version(), palette.version(),
            alternatives, all.note(hit.values(), capture, hit.key(), hit.identifier(), hit.states())));
    }

    // ---- Values only: what the columns are built from. The decisions of the methods above without the provenance, which
    // costs more than the value and is not needed for a column. BehaviourTest.theHandlesHoldTheValuesOfTheProvenancePath holds the two to the same values. ----

    private @Nullable Object value(OwnState own, BehaviourKey<?> key, Lookup lookup) {
        Properties properties = own.properties();
        if (own.state().isCustom()) {
            return properties == null ? null : customValue(key, properties, Objects.requireNonNull(own.components()));
        }
        return chooseValue(blockHit(own.state(), own.entry(), key, lookup), properties == null ? null : WireRules.value(key, properties));
    }

    /** @param components the item's component names, null for a vanilla item without components */
    private @Nullable Object value(RegisteredItem item, @Nullable List<String> components, BehaviourKey<?> key, Lookup lookup) {
        if (components == null) {
            return vanillaValue(item, key, lookup);
        }
        if (item.isCustom()) {
            return customValue(key, item.properties(), components);
        }
        Object user = userValue(key, item.properties(), components);
        return user != null ? user : vanillaValue(item, key, lookup);
    }

    private @Nullable Object vanillaValue(RegisteredItem item, BehaviourKey<?> key, Lookup lookup) {
        return chooseValue(itemHit(item, key, lookup), WireRules.value(key, item.properties()));
    }

    private @Nullable Object customValue(BehaviourKey<?> key, Properties properties, List<String> components) {
        Object user = userValue(key, properties, components);
        if (user != null) {
            return user;
        }
        Object sent = WireRules.value(key, properties);
        if (sent != null) {
            return sent;
        }
        VanillaBehaviour.Default fallback = defaults.get(key);
        return fallback == null ? null : fallback.value();
    }

    /** {@link #choose} on values: a capture of this very version from a direct source beats the wire. */
    private @Nullable Object chooseValue(@Nullable Hit stored, @Nullable Object wire) {
        return switch (choice(stored, wire != null)) {
            case NONE -> null;
            case STORED -> stored.value();
            case WIRE -> wire;
        };
    }

    /**
     * @throws IllegalArgumentException if the key is not one of the owner
     * @throws IllegalStateException if behaviour values are switched off: nothing is read or built
     */
    private void require(BehaviourKey<?> key, BehaviourKey.Owner owner) {
        if (key.owner() != owner) {
            throw new IllegalArgumentException(key + " is not a " + owner.name().toLowerCase(java.util.Locale.ROOT) + " key");
        }
        if (data == null) {
            throw switchedOff();
        }
    }

    private static IllegalStateException switchedOff() {
        return new IllegalStateException("Behaviour values are switched off for this Paletter (Paletter.Builder#behaviour(false))");
    }
}
