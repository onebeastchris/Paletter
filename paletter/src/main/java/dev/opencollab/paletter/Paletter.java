package dev.opencollab.paletter;

import dev.opencollab.paletter.annotation.Internal;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import dev.opencollab.paletter.internal.PaletteReportBuilder;
import dev.opencollab.paletter.internal.block.BlockInterner;
import dev.opencollab.paletter.internal.block.BlockStates;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import dev.opencollab.paletter.creative.CreativeOrdering;
import dev.opencollab.paletter.internal.CanonicalBlocks;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.data.ExperimentStatuses;
import dev.opencollab.paletter.data.PaletteDataSource;
import dev.opencollab.paletter.data.VerifiedBuild;
import dev.opencollab.paletter.internal.creative.RawLayout;
import dev.opencollab.paletter.internal.creative.RawStack;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.internal.data.DataLoader;
import dev.opencollab.paletter.internal.data.VanillaItem;
import dev.opencollab.paletter.internal.CanonicalItems;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.internal.component.Wire;
import dev.opencollab.paletter.item.CustomItem;
import dev.opencollab.paletter.item.component.BlockPlacer;
import dev.opencollab.paletter.internal.behaviour.VanillaBehaviour;
import dev.opencollab.paletter.property.Properties;
import dev.opencollab.paletter.vanilla.BedrockBlockType;
import dev.opencollab.paletter.vanilla.BedrockItemType;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Entry point: vanilla Bedrock data for every supported version, and the palettes compiled from it.
 * <pre>{@code
 * Paletter paletter = Paletter.bundled();
 * PaletteLayer layer = PaletteLayer.builder("server")...build();
 *
 * // Once per client version, shared by all sessions on it
 * Palette palette = paletter.palette(codec);
 * // Optionally per session, sharing everything it does not change
 * Palette sessionPalette = palette.extend(sessionLayer);
 * }</pre>
 * {@link Builder#build()} compiles the palette of every served version, with everything its lookups use, so no later
 * call waits for data ({@link Palette#extend} compiles when called). Narrow the versions with
 * {@link Builder#versions(Predicate)}: every served version costs its palette's memory for the life of the instance. Instances are thread safe. Block states and item components that are equal
 * across versions are the same instances. Share one instance for the whole application: every per-version palette it
 * compiles is cached in it.
 * <p>
 * Null handling: parameters and return values are {@code @NonNull} unless the signature says {@code @Nullable}; passing
 * null where it is not allowed is a bug and throws {@link NullPointerException}. A lookup that finds nothing returns null
 * ({@link #version(String)}).
 * <p>
 * Errors: methods throw only for configuration errors, which are reported by {@link IllegalArgumentException} (a version
 * that does not exist) or {@link PaletteException} (content that cannot be compiled). Problems with data the
 * library compiles that do not stop it are entries of the {@link PaletteReport} instead. A data source that cannot load
 * its files throws {@link java.io.UncheckedIOException}.
 * <p>
 * Concepts: a {@link Palette} is the compiled content of one client version. Content is named by keys (version independent
 * identities, such as {@link BedrockBlockType}); a palette hands out definitions (what is sent) and resolutions (what it
 * makes of a key). See {@link Palette}.
 *
 * @since 1.0.0
 */
public final class Paletter {
    private final PaletteDataSource source;
    /** The loading contract of {@link #source}. */
    private final DataLoader sourceData;
    private final boolean previews;
    private final List<DataVersion> versions;
    private final Fallbacks fallbacks;
    private final VanillaContent vanillaContent;
    private final CreativeOrdering creativeOrdering;
    private final Consumer<PaletteReport> reports;
    /** The layers every palette gets: those of the builder, less the content {@link #drop} dropped. */
    private volatile List<PaletteLayer> globalLayers;
    /** Where content that cannot be compiled goes when it is dropped, or null to fail ({@link Builder#onInvalidContent}). */
    private final @Nullable Consumer<PaletteException> invalidContent;
    /** What {@link #drop} dropped and was not yet passed to {@link #invalidContent}; guards {@link #globalLayers} changes. */
    private final List<PaletteException> dropped = new ArrayList<>();
    private final Map<DataVersion, Palette> compiled = new ConcurrentHashMap<>();
    private final Map<DataVersion, VanillaData> data = new ConcurrentHashMap<>();
    private final Map<DataVersion, Palette> vanilla = new ConcurrentHashMap<>();
    /** Whether the note for a protocol newer than the data was reported. */
    private final AtomicBoolean newerThanDataNoted = new AtomicBoolean();
    private final Predicate<PaletteReport.Entry> failOn;
    private final Object internLock = new Object();
    /** Equal states and component data of the versions loaded so far, see {@link #intern}; dropped when all are loaded. */
    private @Nullable Map<NbtMap, NbtMap> interned = new HashMap<>();
    /** The same for block states, compared by their two values ({@link BlockStates#STRATEGY}): the states themselves are not iterated. */
    private @Nullable Map<NbtMap, NbtMap> internedStates = new Object2ObjectOpenCustomHashMap<>(BlockStates.STRATEGY);
    private volatile boolean internedReleased;
    /**
     * The versions the Paletters that load through this one serve (see {@link #want()}): interning ends once all of them
     * are loaded. Guarded by {@link #internLock}.
     */
    private final Set<DataVersion> wanted = new HashSet<>();
    /** Whether {@link #compileAll} runs. */
    private volatile boolean compilingAll;
    /** Whether {@link #releaseCompileData} ran. */
    private volatile boolean compileDataReleased;
    private final BlockInterner blockInterner = new BlockInterner();
    /** The bundled behaviour values of the served versions; null with {@link Builder#behaviour(boolean) behaviour(false)}. */
    private final @Nullable Supplier<VanillaBehaviour> behaviourData;
    private volatile CanonicalBlocks canonicalBlocks;
    private volatile CanonicalItems canonicalItems;

    private Paletter(Builder builder) {
        this.source = builder.source;
        this.sourceData = PaletteDataSource.loader(source);
        this.previews = builder.previews;
        this.versions = builder.protocols != null ? versionsOf(builder.protocols)
            : source.versions().stream().filter(this::available).filter(builder.versions).toList();
        if (versions.isEmpty()) {
            throw new IllegalArgumentException("The versions predicate matches no data version of " + available());
        }
        this.fallbacks = builder.fallbacks;
        this.vanillaContent = builder.vanillaContent.copy();
        for (DataVersion version : vanillaContent.experimentVersions()) {
            if (!versions.contains(version)) {
                throw new IllegalArgumentException("Experiments are enabled for " + version + ", which this Paletter does not serve (served: "
                    + versions + ")");
            }
        }
        this.creativeOrdering = builder.creativeOrdering;
        this.reports = builder.reports;
        this.failOn = builder.failOn;
        this.globalLayers = List.copyOf(builder.layers);
        this.invalidContent = builder.invalidContent;
        this.behaviourData = builder.behaviour ? VanillaBehaviour.bundled(versions) : null;
    }

    /**
     * Starts the configuration of a Paletter.
     *
     * @return a builder with the defaults: bundled data, all versions,
     *         {@link Fallbacks#UNKNOWN}, all vanilla content, {@link CreativeOrdering#BDS}, no layers
     * @since 1.0.0
     */
    public static @NonNull Builder builder() {
        return new Builder();
    }

    /**
     * Returns the shared Paletter over the data bundled in the library, with the defaults of {@link #builder()}.
     * <p>
     * A convenience for tools and tests, not for servers: its first call compiles every bundled release, behaviour
     * included (tens of megabytes, seconds of CPU), and the instance is kept for the life of the JVM. A server builds its
     * own with the versions it serves. To look up versions only, use {@link #bundledVersions()} or
     * {@link #bundledVersion(int)}, which compile nothing.
     *
     * @return a Paletter reading the data bundled in the library
     * @since 1.0.0
     */
    public static @NonNull Paletter bundled() {
        return Holder.BUNDLED;
    }

    /**
     * Lists the release data versions bundled in the library, without compiling a palette.
     *
     * @return the bundled release data versions, oldest first, unmodifiable
     * @since 1.0.0
     */
    public static @NonNull List<DataVersion> bundledVersions() {
        return Loaders.BUNDLED.versions();
    }

    /**
     * Returns the newest release data version bundled in the library, without compiling a palette: the version the
     * generated constants are linked to.
     *
     * @return the last of {@link #bundledVersions()}
     * @since 1.0.0
     */
    public static @NonNull DataVersion bundledNewest() {
        return bundledVersions().getLast();
    }

    /**
     * Finds the bundled release data version serving a protocol version, without compiling a palette.
     *
     * @param protocolVersion a Bedrock protocol version number
     * @return the newest bundled release data version not newer than the protocol version
     * @throws IllegalArgumentException if the protocol version is older than all bundled data
     * @since 1.0.0
     */
    public static @NonNull DataVersion bundledVersion(int protocolVersion) {
        return Loaders.BUNDLED.version(protocolVersion);
    }

    /**
     * Lists the data versions this instance serves.
     *
     * @return the data versions this instance serves (those the builder's predicate accepts), oldest first, unmodifiable
     * @since 1.0.0
     */
    public @NonNull List<DataVersion> versions() {
        return versions;
    }

    /**
     * Returns the newest data version this instance serves.
     *
     * @return the newest of {@link #versions()}
     * @since 1.0.0
     */
    public @NonNull DataVersion newest() {
        return versions.getLast();
    }

    /**
     * The Bedrock Dedicated Server release builds that were run and found to send a data version's data: the build it was
     * captured from and the builds compared with it and found identical, oldest first. The list may hold the capture
     * build alone. A data version serves every protocol from its first one up to the next version's; a build or protocol
     * that is not in this list is served the same data, unverified.
     *
     * @param version a data version of this instance's data source
     * @return the builds, oldest first; empty when the data source records none (a preview, or data of another source)
     * @see PaletteDataSource#verifiedBuilds(DataVersion)
     * @since 1.0.0
     */
    public @NonNull List<VerifiedBuild> verifiedBuilds(@NonNull DataVersion version) {
        return source.verifiedBuilds(version);
    }

    /**
     * The experiment toggles of a data version, as the BDS build its data was captured from reports them: the ones always
     * on, the current ones a world can enable, and the retired ones that do nothing. {@link Palette#sentExperiments()} is
     * what a palette of the version sends; this tells a server which toggles it may ask for
     * ({@link Builder#experiments(String...)}) without any version logic of its own.
     *
     * @param version a data version of this instance's data source
     * @return the statuses, or null when the data source records none for the version (every bundled version has them)
     * @since 1.0.0
     */
    public @Nullable ExperimentStatuses experimentStatuses(@NonNull DataVersion version) {
        return sourceData.experimentStatuses(Objects.requireNonNull(version, "version"));
    }

    /** The data versions that serve protocols, oldest first, for {@link Builder#protocols(int...)}. */
    private List<DataVersion> versionsOf(int[] protocols) {
        Set<DataVersion> needed = new HashSet<>();
        for (int protocol : protocols) {
            DataVersion version = dataVersion(protocol);
            if (version == null) {
                throw new IllegalArgumentException("No Bedrock data for protocol " + protocol + "; oldest is " + available().getFirst());
            }
            needed.add(version);
        }
        return available().stream().filter(needed::contains).toList();
    }

    /** Whether the data of a version is there for this instance: a preview's only with previews. */
    private boolean available(DataVersion version) {
        return previews || !version.isPreview();
    }

    /** What is loaded from the data source only depends on the data source: every Paletter over the bundled data shares it. */
    private boolean sharesBundledData() {
        return source == PaletteDataSource.bundled() && this != Loaders.BUNDLED;
    }

    /**
     * The canonical ids derive from the newest version, so they depend on the data source and on previews: every Paletter
     * over the bundled data and the same previews setting shares them. The generated constants are linked to the newest
     * release's; the canonical ids of the others are mapped from them.
     */
    private @Nullable Paletter sharedCanonicals() {
        Paletter shared = previews ? Loaders.WITH_PREVIEWS : Loaders.BUNDLED;
        return source == PaletteDataSource.bundled() && this != shared ? shared : null;
    }

    /** The versions of the data this instance could serve: every version, without the previews unless previews are on. */
    private List<DataVersion> available() {
        return source.versions().stream().filter(this::available).toList();
    }

    /** The newest version of the data, whether served or not: canonical ids are defined by it. */
    private DataVersion newestData() {
        return available().getLast();
    }

    /**
     * Finds a data version by name.
     *
     * @param name a version name, e.g. {@code 26.60}
     * @return the data version of that name this instance serves, or null
     * @since 1.0.0
     */
    public @Nullable DataVersion version(@NonNull String name) {
        for (DataVersion version : versions) {
            if (version.name().equals(name)) {
                return version;
            }
        }
        return null;
    }

    /**
     * Finds the data version serving a protocol version: the newest version of the data not newer than the protocol,
     * whether this instance serves it or not. A data version this instance does not serve (see
     * {@link Builder#versions(Predicate)}) is never replaced by an older one: its clients would get data that lacks
     * their content.
     *
     * @param protocolVersion a Bedrock protocol version number
     * @return the data version for the protocol version
     * @throws IllegalArgumentException if the protocol version is older than all data, or its data version is not served
     *         by this instance; {@link #supports(int)} tells beforehand
     * @since 1.0.0
     */
    public @NonNull DataVersion version(int protocolVersion) {
        DataVersion found = dataVersion(protocolVersion);
        if (found == null) {
            throw new IllegalArgumentException("No Bedrock data for protocol " + protocolVersion + "; oldest is " + available().getFirst());
        }
        if (!versions.contains(found)) {
            throw new IllegalArgumentException("Protocol " + protocolVersion + " needs the data of " + found
                + ", which this Paletter does not serve (served: " + versions + ")");
        }
        return found;
    }

    /**
     * Tells whether this instance serves a protocol version, so that {@link #version(int)} and {@link #palette(int)} do
     * not throw for it.
     *
     * @param protocolVersion a Bedrock protocol version number
     * @return true if the data version for the protocol (the newest one not newer than it) is served
     * @since 1.0.0
     */
    public boolean supports(int protocolVersion) {
        DataVersion found = dataVersion(protocolVersion);
        return found != null && versions.contains(found);
    }

    /** The newest version of the data not newer than a protocol, served or not, or null if all are newer. */
    private @Nullable DataVersion dataVersion(int protocolVersion) {
        DataVersion found = null;
        for (DataVersion version : available()) {
            if (version.protocolVersion() <= protocolVersion) {
                found = version;
            }
        }
        return found;
    }

    /**
     * Loads the bundled data of a version, interned across versions.
     *
     * @param version a data version of this instance's data source
     * @return the vanilla data
     * @throws java.io.UncheckedIOException if the data cannot be read
     * @hidden
     */
    @Internal
    public @NonNull VanillaData vanillaData(@NonNull DataVersion version) {
        // A Paletter over the bundled data loads through the shared one; the versions of every such Paletter decide when
        // interning ends
        Paletter loader = loader();
        VanillaData loaded = loader.data.computeIfAbsent(version, v -> {
            try {
                return loader.intern(loader.sourceData.load(v));
            } catch (IOException e) {
                throw new UncheckedIOException("Unable to load Bedrock data " + v, e);
            }
        });
        if (!loader.internedReleased) {
            loader.releaseInternedIfLoaded();
        }
        return loaded;
    }

    /** The Paletter whose data and intern maps this one loads through: the shared one for the bundled data, else itself. */
    private Paletter loader() {
        return sharesBundledData() ? Loaders.BUNDLED : this;
    }

    /**
     * Registers the versions this instance serves with the Paletter it loads through, before it loads any: interning goes
     * on until they are loaded too, also while another Paletter over the bundled data with fewer versions is done.
     */
    private void want() {
        Paletter loader = loader();
        synchronized (loader.internLock) {
            if (!loader.internedReleased) {
                loader.wanted.addAll(versions);
            }
        }
    }

    /**
     * Interning only matters while versions are still to be loaded: once all versions the Paletters loading through this
     * one serve are, the map (about a megabyte) is not needed. For the bundled data that is the versions of the Paletters
     * built so far, not every bundled one: an application that serves a few versions releases it once those are loaded.
     * A version loaded after that (by a Paletter built later) gets a throwaway map instead, so it loses the sharing with
     * the other versions: its states and components are separate copies. The values stay the same, only the memory is
     * not shared.
     */
    private void releaseInternedIfLoaded() {
        synchronized (internLock) {
            if (!internedReleased && !wanted.isEmpty() && data.keySet().containsAll(wanted)) {
                interned = null;
                internedStates = null;
                internedReleased = true;
            }
        }
    }

    /** For tests: whether the intern map this instance loads through was dropped. */
    boolean internReleased() {
        Paletter loader = loader();
        synchronized (loader.internLock) {
            return loader.interned == null;
        }
    }

    /**
     * Makes equal block states (those of the creative stacks too) and item components of different versions the same
     * instances, and the identifiers of items, creative stacks, item tags and block items shared strings.
     */
    private VanillaData intern(VanillaData loaded) {
        synchronized (internLock) {
            // Dropped once every version served was loaded: a load after that is of a version outside them, which shares nothing
            Map<NbtMap, NbtMap> interned = this.interned != null ? this.interned : new HashMap<>();
            Map<NbtMap, NbtMap> internedStates = this.internedStates != null ? this.internedStates
                : new Object2ObjectOpenCustomHashMap<>(BlockStates.STRATEGY);
            List<NbtMap> states = new ArrayList<>(loaded.blockStates().size());
            for (NbtMap state : loaded.blockStates()) {
                states.add(internedStates.computeIfAbsent(state, s -> s));
            }
            List<VanillaItem> items = new ArrayList<>(loaded.items().size());
            for (VanillaItem item : loaded.items()) {
                NbtMap components = item.componentData() == null ? null : interned.computeIfAbsent(item.componentData(), c -> c);
                items.add(new VanillaItem(item.identifier().intern(), item.runtimeId(), item.version(), item.componentBased(), components));
            }
            Map<String, NbtMap> defaults = new HashMap<>();
            loaded.blockDefaults().forEach((name, state) -> defaults.put(name, internedStates.computeIfAbsent(state, s -> s)));
            // Creative stacks name their block state: the same instance as the version's own, and identifiers shared with the items
            RawLayout creative = loaded.creative().mapStacks(stack -> new RawStack(stack.identifier().intern(), stack.damage(),
                stack.count(), stack.blockState() == null ? null : internedStates.computeIfAbsent(stack.blockState(), s -> s), stack.tag()));
            Map<String, List<String>> itemTags = new HashMap<>();
            loaded.itemTags().forEach((tag, identifiers) -> itemTags.put(tag.intern(), identifiers.stream().map(String::intern).toList()));
            Map<String, String> blockItems = new HashMap<>();
            loaded.blockItems().forEach((block, item) -> blockItems.put(block.intern(), item.intern()));
            return new VanillaData(loaded.version(), states, items, loaded.dataDrivenBlocks(), creative,
                itemTags, loaded.fallbacks(), defaults, loaded.experiments(), blockItems);
        }
    }

    // ---- Lookups ----

    /**
     * The canonical block ids.
     *
     * @return canonical block ids: every state of the newest version, in its vanilla palette order
     * @hidden
     */
    @Internal
    public @NonNull CanonicalBlocks canonicalBlocks() {
        CanonicalBlocks blocks = canonicalBlocks;
        if (blocks == null) {
            synchronized (this) {
                blocks = canonicalBlocks;
                if (blocks == null) {
                    canonicalBlocks = blocks = sharedCanonicals() != null ? sharedCanonicals().canonicalBlocks()
                        : CanonicalBlocks.of(vanillaData(newestData()), sourceData.renames());
                }
            }
        }
        return blocks;
    }

    /**
     * The canonical item ids.
     *
     * @return canonical item ids: every item of the newest version, then its other creative variants
     * @hidden
     */
    @Internal
    public @NonNull CanonicalItems canonicalItems() {
        CanonicalItems items = canonicalItems;
        if (items == null) {
            synchronized (this) {
                items = canonicalItems;
                if (items == null) {
                    canonicalItems = items = sharedCanonicals() != null ? sharedCanonicals().canonicalItems()
                        : CanonicalItems.of(vanillaData(newestData()), sourceData.renames());
                }
            }
        }
        return items;
    }

    /**
     * The block interner.
     *
     * @return what hashed palettes of this instance share between versions
     * @hidden
     */
    @Internal
    public @NonNull BlockInterner blockInterner() {
        return blockInterner;
    }

    // ---- Palettes ----

    /**
     * Returns the vanilla palette of a version this instance serves: compiled by {@link Builder#build()}, as the base of
     * the version's {@link #palette(DataVersion) palette}.
     *
     * @param version a data version of {@link #versions()}
     * @return the plain vanilla palette of a data version (with this instance's fallbacks and vanilla content, but
     *         without its layers)
     * @throws IllegalArgumentException if this instance does not serve the version: build a Paletter that does
     * @since 1.0.0
     */
    public @NonNull Palette vanilla(@NonNull DataVersion version) {
        requireServed(version);
        return vanillaPalette(version);
    }

    private Palette vanillaPalette(DataVersion version) {
        return vanilla.computeIfAbsent(version,
            key -> PaletteCompiler.vanilla(vanillaData(key), sourceData.experimentStatuses(key), canonicalBlocks(), canonicalItems(),
                blockInterner, fallbacks, vanillaContent, creativeOrdering, behaviourData, sourceData.voxelShapes()));
    }

    /**
     * Finds the key of a vanilla item type in the newest data this instance serves, as
     * {@code vanilla(newest()).itemType(identifier, lookup)}. Content of this instance's layers is not found: use the
     * {@code type()} of the custom item.
     *
     * @param identifier an item identifier
     * @param lookup whether the item must exist as is in the newest version, or may have an older version's name (see
     *               {@link Lookup})
     * @return the item type, or null if the lookup does not accept the identifier
     * @throws NullPointerException if an argument is null
     * @since 1.0.0
     */
    public @Nullable BedrockItemType itemType(@NonNull String identifier, @NonNull Lookup lookup) {
        return vanilla(newest()).itemType(Objects.requireNonNull(identifier), Objects.requireNonNull(lookup));
    }

    /**
     * Finds the key of a vanilla block type in the newest data this instance serves, as
     * {@code vanilla(newest()).blockType(identifier, lookup)}. Content of this instance's layers is not found: use the
     * {@code type()} of the custom block.
     *
     * @param identifier a block identifier
     * @param lookup whether the block must exist as is in the newest version, or may have an older version's name (see
     *               {@link Lookup})
     * @return the block type, or null if the lookup does not accept the identifier
     * @throws NullPointerException if an argument is null
     * @since 1.0.0
     */
    public @Nullable BedrockBlockType blockType(@NonNull String identifier, @NonNull Lookup lookup) {
        return vanilla(newest()).blockType(Objects.requireNonNull(identifier), Objects.requireNonNull(lookup));
    }

    /**
     * The palette of a protocol version: vanilla content plus this instance's layers, compiled once per data version
     * and cached. Session content goes on top of it with {@link Palette#extend(PaletteLayer)}. A protocol newer than all
     * data gets the palette of the newest data, the same instance as for that version's protocol; content the client has
     * that the data lacks is then missing, which the first such call reports to the {@link Builder#reports reports}
     * consumer ({@link PaletteReport#NEWER_PROTOCOL}).
     *
     * @param protocolVersion a Bedrock protocol version number
     * @return the palette serving it, never null
     * @throws IllegalArgumentException like {@link #version(int)}: the protocol version is older than all data, or its
     *         data version is not served
     * @throws PaletteException if a layer of this instance cannot be compiled
     * @since 1.0.0
     */
    public @NonNull Palette palette(int protocolVersion) {
        DataVersion version = version(protocolVersion);
        Palette palette = compiled(version);
        if (protocolVersion > version.protocolVersion() && version.equals(newest()) && newerThanDataNoted.compareAndSet(false, true)) {
            // Newer than all data: the latest data is used, and content the client has may be missing. The palette is the
            // same as for the latest protocol, so sessions of both share its extensions: the note goes to the consumer only
            PaletteReportBuilder note = new PaletteReportBuilder();
            note.info("paletter", PaletteReport.NEWER_PROTOCOL, null, "The requested protocol " + protocolVersion
                + " is newer than the newest data (" + version + ", protocol " + version.protocolVersion()
                + "); its data is used, so content the client has that this version lacks is missing");
            reports.accept(note.build(palette.version()));
        }
        return palette;
    }

    /**
     * Returns the palette of a data version this instance serves: vanilla content plus this instance's layers, as
     * {@link #palette(int)} returns it for the protocols of the version.
     *
     * @param version a data version of {@link #versions()}
     * @return the palette of the version
     * @throws IllegalArgumentException if this instance does not serve the version
     * @since 1.0.0
     */
    public @NonNull Palette palette(@NonNull DataVersion version) {
        requireServed(version);
        return compiled(version);
    }

    private void requireServed(DataVersion version) {
        if (!versions.contains(Objects.requireNonNull(version))) {
            throw new IllegalArgumentException(version + " is not served by this Paletter (served: " + versions + ")");
        }
    }

    /**
     * Compiles the palettes of all served versions, for {@link Builder#build()}. The versions compile at the same time, on
     * a few threads of their own (at most one per processor) that end with this call; the palettes are the same as
     * compiled one after another. Each is passed to the {@link Builder#reports reports} consumer on the calling thread,
     * oldest version first.
     *
     * @throws PaletteException if a global layer cannot be compiled: the first version's failure, after the palettes
     *                          that compiled were reported
     */
    private void compileAll(boolean sequential) {
        boolean bundledData = source == PaletteDataSource.bundled();
        if (bundledData) {
            Loaders.COMPILING.incrementAndGet();
        }
        compilingAll = true;
        try {
            compileVersions(sequential);
        } finally {
            compilingAll = false;
            if (bundledData) {
                Loaders.COMPILING.decrementAndGet();
            }
        }
    }

    private void compileVersions(boolean sequential) {
        // The one file of the data source no palette reads: loaded here too, so verifiedBuilds(...) does not wait either
        if (!versions.isEmpty()) {
            source.verifiedBuilds(versions.getFirst());
        }
        List<DataVersion> pending = versions.stream().filter(version -> !compiled.containsKey(version)).toList();
        Map<DataVersion, RuntimeException> failures = compileEach(pending, sequential);
        // A version compiled before another one dropped content still has it: compile those again, until none drops more
        List<DataVersion> stale = stale(pending);
        while (failures.isEmpty() && !stale.isEmpty()) {
            stale.forEach(compiled::remove);
            failures = compileEach(stale, sequential);
            stale = stale(pending);
        }
        passDropped();
        // In version order: every palette that compiled is reported, also after a version failed
        RuntimeException failure = null;
        for (DataVersion version : pending) {
            Palette palette = compiled.get(version);
            if (palette != null) {
                reported(palette);
            } else if (failure == null) {
                failure = failures.get(version);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /** The versions of the list compiled with layers that content was dropped from since. */
    private List<DataVersion> stale(List<DataVersion> versions) {
        List<PaletteLayer> layers = globalLayers;
        return versions.stream().filter(version -> {
            Palette palette = compiled.get(version);
            return palette != null && !palette.layers().equals(layers);
        }).toList();
    }

    /**
     * Compiles the palettes of versions, unreported, at the same time on a few threads of their own (at most one per
     * processor) unless {@code sequential}.
     *
     * @return the failure of each version that failed; sequentially the first one only, the rest is not compiled
     */
    private Map<DataVersion, RuntimeException> compileEach(List<DataVersion> pending, boolean sequential) {
        Map<DataVersion, RuntimeException> failures = new HashMap<>();
        int threads = sequential ? 1 : Math.min(pending.size(), Runtime.getRuntime().availableProcessors());
        if (threads <= 1) {
            for (DataVersion version : pending) {
                try {
                    compiledUnreported(version);
                } catch (RuntimeException e) {
                    failures.put(version, e);
                    break;
                }
            }
            return failures;
        }
        // The versions share only what is thread safe: the maps of this instance, the interners (their maps are
        // concurrent or locked, and equal content gives the same instance whichever version comes first) and the
        // lazily built lookups of the data source and the canonical ids (built once, under a lock)
        AtomicInteger count = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads, task -> {
            Thread thread = new Thread(task, "Paletter compile " + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<Future<Compiled>> futures = new ArrayList<>(pending.size());
            for (DataVersion version : pending) {
                futures.add(pool.submit(() -> compiledUnreported(version)));
            }
            boolean interrupted = false;
            for (int i = 0; i < futures.size(); i++) {
                while (true) {
                    try {
                        futures.get(i).get();
                        break;
                    } catch (InterruptedException e) {
                        // The compilations finish anyway: wait for them, and keep the interrupt for the caller
                        interrupted = true;
                    } catch (ExecutionException e) {
                        if (e.getCause() instanceof Error error) {
                            throw error;
                        }
                        failures.put(pending.get(i), (RuntimeException) e.getCause());
                        break;
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
            return failures;
        } finally {
            pool.shutdown();
        }
    }

    /** A palette, and whether the call that returned it compiled it (and so reports it). */
    private record Compiled(Palette palette, boolean created) {
    }

    private Palette compiled(DataVersion version) {
        // Every served version is compiled by build(): a plain read, no allocation and no lock of a map bin
        Palette palette = compiled.get(version);
        return palette != null ? palette : compiledReported(version);
    }

    private Palette compiledReported(DataVersion version) {
        Compiled result = compiledUnreported(version);
        passDropped();
        if (result.created()) {
            reported(result.palette());
        }
        return result.palette();
    }

    private Compiled compiledUnreported(DataVersion version) {
        boolean[] created = {false};
        Palette palette = compiled.computeIfAbsent(version, v -> {
            created[0] = true;
            Palette result = withLayers(vanillaPalette(v));
            // Everything a lookup on it would otherwise build on first use, here on the compiling thread
            result.loadEagerly(behaviourData != null);
            return result;
        });
        return new Compiled(palette, created[0]);
    }

    /** A vanilla palette with the global layers; with {@link Builder#onInvalidContent}, less what cannot be compiled. */
    private Palette withLayers(Palette vanilla) {
        while (true) {
            List<PaletteLayer> layers = globalLayers;
            Palette result = vanilla;
            int index = 0;
            try {
                for (; index < layers.size(); index++) {
                    result = PaletteCompiler.extend(result, layers.get(index));
                }
                return result;
            } catch (PaletteException e) {
                if (invalidContent == null || !drop(layers, index, e)) {
                    throw e;
                }
            }
        }
    }

    /**
     * Drops the custom item or block a failure of a global layer is about from the global layers, with the items of that
     * layer and the later ones that place a dropped block.
     *
     * @param layers the global layers the failure is in
     * @param index the index of the failing layer
     * @return false if the failure is not about one item or block of the layer, so nothing can be dropped
     */
    private boolean drop(List<PaletteLayer> layers, int index, PaletteException failure) {
        synchronized (dropped) {
            if (globalLayers != layers) {
                // Another version dropped content meanwhile: try again with what is left
                return true;
            }
            PaletteException.Entry entry = failure.entry();
            String identifier = failure.identifier();
            if (entry == null || identifier == null) {
                return false;
            }
            PaletteLayer layer = layers.get(index);
            // An item's problem may be with the item its block owns or gets
            CustomItem item = entry == PaletteException.Entry.ITEM ? last(layer.items(), CustomItem::identifier, identifier) : null;
            CustomBlock block = item == null ? last(layer.blocks(), CustomBlock::identifier, identifier) : null;
            if (item == null && block == null) {
                return false;
            }
            List<PaletteLayer> next = new ArrayList<>(layers);
            next.set(index, layer.without(item == null ? List.of() : List.of(item), block == null ? List.of() : List.of(block)));
            dropped.add(failure);
            if (block != null) {
                // An item that places the dropped block, its replacing item among them, would place nothing
                String placed = Wire.namespaced(block.identifier());
                for (int i = index; i < next.size(); i++) {
                    PaletteLayer each = next.get(i);
                    List<CustomItem> placing = each.items().stream().filter(custom -> {
                        BlockPlacer placer = custom.component(BlockPlacer.class);
                        return placer != null && placer.block() != null && Wire.namespaced(placer.block()).equals(placed);
                    }).toList();
                    if (!placing.isEmpty()) {
                        next.set(i, each.without(placing, List.of()));
                        for (CustomItem custom : placing) {
                            dropped.add(new PaletteException("Dropped the item " + custom.identifier() + " of layer " + each.id()
                                + ": it places the block " + block.identifier() + ", which was dropped", failure.version(), each.id(),
                                custom.identifier(), failure));
                        }
                    }
                }
            }
            globalLayers = List.copyOf(next);
            return true;
        }
    }

    /** The last entry of a list with an identifier: of two with the same, the second is the one that fails. */
    private static <T> @Nullable T last(List<T> entries, java.util.function.Function<T, String> identifier, String wanted) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (identifier.apply(entries.get(i)).equals(wanted)) {
                return entries.get(i);
            }
        }
        return null;
    }

    /** Passes what was dropped so far to {@link #invalidContent}, on the calling thread. */
    private void passDropped() {
        if (invalidContent == null) {
            return;
        }
        List<PaletteException> drained;
        synchronized (dropped) {
            drained = List.copyOf(dropped);
            dropped.clear();
        }
        drained.forEach(invalidContent);
    }

    /** Outside computeIfAbsent: a consumer that asks for another palette would update the map recursively. */
    private void reported(Palette palette) {
        reports.accept(palette.report());
        List<PaletteReport.Entry> failing = palette.report().entries().stream().filter(failOn).toList();
        if (!failing.isEmpty()) {
            throw new PaletteException("The report of " + palette.version() + " has entries the Paletter fails on (failOn): "
                + failing, palette.version(), null, failing.getFirst().subject(), null);
        }
        if (!compileDataReleased && compiled.keySet().containsAll(versions)) {
            releaseCompileData();
        }
    }

    /**
     * Once every palette this instance serves is compiled, drops what only compiling them uses (about 2.8 MB with the
     * bundled data): the properties the data source put into the data of each version, the value sets that forward
     * and resolve states of other versions, and the maps that share blocks and pages between versions.
     * {@link Palette#extend} does not use any of it. The data source and the canonical ids may be shared with other
     * Paletters over the bundled data: those are kept while another of them compiles. What a later lookup needs is built
     * again on its first use and kept: the canonical schemas by a lookup that maps a state of an older version forward
     * ({@link Lookup#RENAMED}, {@code explain}, {@code explainUnknown}), a block's schema by one that adapts a state to a
     * version, the properties by {@link #properties(BedrockItemType, DataVersion)}.
     */
    private void releaseCompileData() {
        compileDataReleased = true;
        blockInterner.releaseCompileMaps();
        // What is shared with other Paletters over the bundled data is dropped only while none of them compiles: one that
        // still compiles would build it again at once
        boolean shared = source == PaletteDataSource.bundled();
        boolean othersCompiling = shared && Loaders.COMPILING.get() > (compilingAll ? 1 : 0);
        CanonicalBlocks blocks = canonicalBlocks;
        if (blocks != null && !(othersCompiling && sharedCanonicals() != null)) {
            blocks.releaseSchemas();
        }
        // A compiled palette's block tables are over those of its vanilla palette: both are cleared
        for (Palette palette : compiled.values()) {
            palette.blocks().releaseSchemas();
        }
        for (Palette palette : vanilla.values()) {
            palette.blocks().releaseSchemas();
        }
        if (!othersCompiling) {
            sourceData.releaseProperties();
        }
    }

    /**
     * The loader every Paletter over the bundled data shares its data and canonical ids through. It compiles no
     * palette, so the vanilla constants link to its data without compiling {@link #bundled()}.
     *
     * @return the loader of the bundled data, without previews
     * @hidden
     */
    @Internal
    public static @NonNull Paletter bundledLoader() {
        return Loaders.BUNDLED;
    }

    /** For tests: whether what only compiling uses was dropped. */
    boolean compileDataReleased() {
        return compileDataReleased;
    }

    /**
     * Returns the palette of a codec's protocol version, as {@link #palette(int)}.
     *
     * @param codec the codec of a client's connection
     * @return the palette serving the codec's protocol version
     * @throws IllegalArgumentException like {@link #version(int)}
     * @throws PaletteException if a layer of this instance cannot be compiled
     * @since 1.0.0
     */
    public @NonNull Palette palette(@NonNull BedrockCodec codec) {
        return palette(codec.getProtocolVersion());
    }

    /**
     * Configures the global policy of a {@link Paletter}: everything that is the same for every palette it compiles.
     * <p>
     * Not thread safe: configure on one thread, then share the built {@link Paletter}. Every method throws
     * {@link NullPointerException} for a null argument and returns this builder.
     *
     * @since 1.0.0
     */
    public static final class Builder {
        private PaletteDataSource source = PaletteDataSource.bundled();
        private Predicate<DataVersion> versions = version -> true;
        private int @Nullable [] protocols;
        private boolean previews;
        private boolean behaviour = true;
        /** For tests: compile the versions one after another, on the calling thread. */
        boolean sequential;
        /** For tests: false leaves every palette to compile on its first {@code palette(...)}, the way it was before build() compiled. */
        boolean compileOnBuild = true;
        private Fallbacks fallbacks = Fallbacks.UNKNOWN;
        private final VanillaContent vanillaContent = new VanillaContent();
        private CreativeOrdering creativeOrdering = CreativeOrdering.BDS;
        private Consumer<PaletteReport> reports = Builder::log;
        private Predicate<PaletteReport.Entry> failOn = entry -> false;
        private final List<PaletteLayer> layers = new ArrayList<>();
        private @Nullable Consumer<PaletteException> invalidContent;

        private Builder() {
        }

        /**
         * Sets where the vanilla data comes from.
         *
         * @param source where the vanilla data comes from; default the data bundled in the library
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder data(@NonNull PaletteDataSource source) {
            this.source = Objects.requireNonNull(source);
            return this;
        }

        /**
         * Restricts the data versions served. A client whose protocol needs a version left out is not served an older
         * one instead: {@link Paletter#version(int)} and {@link Paletter#palette(int)} throw for it, and
         * {@link Paletter#supports(int)} is false.
         *
         * @param versions which data versions are served; default all. It must accept at least one, or {@link #build()}
         *                 throws {@link IllegalArgumentException}
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder versions(@NonNull Predicate<DataVersion> versions) {
            this.versions = Objects.requireNonNull(versions);
            this.protocols = null;
            return this;
        }

        /**
         * Serves exactly the data versions these protocols need, instead of {@link #versions(Predicate)} (the later call
         * wins). Each protocol gets the newest data version not newer than it, as {@link Paletter#version(int)} finds it;
         * a protocol newer than all data gets the newest.
         *
         * @param protocolVersions the Bedrock protocol versions to serve, at least one
         * @return this builder
         * @throws IllegalArgumentException if none is given; {@link #build()} throws it for a protocol older than all
         *                                  data
         * @since 1.0.0
         */
        public @NonNull Builder protocols(int @NonNull ... protocolVersions) {
            if (protocolVersions.length == 0) {
                throw new IllegalArgumentException("No protocol versions given");
            }
            this.protocols = protocolVersions.clone();
            return this;
        }

        /**
         * Serves the data of Bedrock preview builds as well, or not. The constants only a preview has
         * ({@link dev.opencollab.paletter.annotation.SincePreview}) exist either way, but are linked to the newest release;
         * with previews the item and block constants send the preview's item or block, without they resolve through
         * {@link #fallbacks(Fallbacks) fallbacks} (see {@link dev.opencollab.paletter.annotation.SincePreview}).
         *
         * @param previews whether preview data is served; default {@code false}
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder previews(boolean previews) {
            this.previews = previews;
            return this;
        }

        /**
         * Sets what content a version lacks becomes.
         *
         * @param fallbacks the fallbacks; default {@link Fallbacks#UNKNOWN}
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder fallbacks(@NonNull Fallbacks fallbacks) {
            this.fallbacks = Objects.requireNonNull(fallbacks);
            return this;
        }

        /**
         * Enables experiment toggles (e.g. {@code y_2026_drop_4}) in every version. By default none is enabled: the items
         * and blocks a version has only behind a toggle are missing in its palette, so the {@link Fallbacks} apply to
         * them like to content the version lacks altogether (and {@code force} is only for content that is really there).
         * The items stay in the item registry ({@link Palette#itemDefinitions()}) all the same: BDS registers them in a
         * world without the toggle too, it only leaves them out of everything else (the creative inventory, for one).
         * An enabled toggle makes its content present in the versions that gate it; those palettes list the toggle in
         * {@link Palette#experiments()}. Every palette whose version has the toggle current sends it
         * ({@link Palette#sentExperiments()}, {@link Palette#applyTo(org.cloudburstmc.protocol.bedrock.packet.StartGamePacket)}),
         * whether or not it gates content there; a palette whose version does not (a retired toggle, one the version does
         * not have) leaves it out, with a report line. So one list serves every version: see
         * {@link Paletter#experimentStatuses(DataVersion)} for the toggles of each. A palette tells the toggle of a
         * piece of content with {@code Palette#experimentOf}, and its report has a line for every toggle left disabled.
         * Every call adds to the toggles of the earlier ones.
         *
         * @param toggles the toggle ids, as BDS names them
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder experiments(@NonNull String... toggles) {
            vanillaContent.experiments(toggles);
            return this;
        }

        /**
         * Enables experiment toggles in one version only, in addition to those of {@link #experiments(String...)}.
         * The version must be one this instance serves, or {@link #build()} throws an {@link IllegalArgumentException}.
         * Every call adds to the toggles of the earlier ones. A toggle that gates nothing in the version is still sent there
         * if it is current, and the palette's report says that it gates nothing; one that is not current is left out, as
         * for {@link #experiments(String...)}.
         *
         * @param version the data version
         * @param toggles the toggle ids, as BDS names them
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder experiments(@NonNull DataVersion version, @NonNull String... toggles) {
            vanillaContent.experiments(Objects.requireNonNull(version), toggles);
            return this;
        }

        /**
         * Enables every experiment toggle each version gates content with, except the voxel shape experiment, which
         * changes how the client treats shapes instead of adding content. The content behind the toggles is present, as in
         * the raw data of the version; the palettes list the toggles in {@link Palette#experiments()}. Lookups with a
         * {@link Lookup} see that content then. Adds to {@link #experiments(String...)} (the union is enabled). The voxel
         * shape experiment is enabled only by naming it: {@code experiments("voxel_shapes")}.
         *
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder allExperiments() {
            vanillaContent.allExperiments();
            return this;
        }

        /**
         * Does not register these vanilla items: they have no definition and no creative entry, and resolve through the
         * {@link Fallbacks}. Blocks are never removed, the client's block palette has to match.
         *
         * @param items the vanilla item types to remove
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder removeItemTypes(@NonNull BedrockItemType... items) {
            vanillaContent.remove(items);
            return this;
        }

        /**
         * Sets how custom content is ordered in the creative inventory.
         *
         * @param ordering how custom items and blocks without an anchored placement are ordered in the creative
         *                 inventory; {@link CreativeOrdering#BDS} (the default) puts them exactly where BDS puts
         *                 add-on content
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder creativeOrdering(@NonNull CreativeOrdering ordering) {
            this.creativeOrdering = Objects.requireNonNull(ordering);
            return this;
        }

        /**
         * Sets where the compilation reports go.
         *
         * @param reports called once for each palette compiled (with this instance's layers applied), with its report, and
         *                once with a one entry report for the first palette served for a protocol newer than the newest
         *                data ({@link PaletteReport#NEWER_PROTOCOL}; that note has no {@code unknownBlocks} or
         *                {@code unknownItems}). Called outside any internal lock: it may use this Paletter. The default
         *                logs each entry to the {@link System.Logger} {@code dev.opencollab.paletter}: warnings at
         *                {@code WARNING}, the rest at {@code DEBUG}
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder reports(@NonNull Consumer<PaletteReport> reports) {
            this.reports = Objects.requireNonNull(reports);
            return this;
        }

        /**
         * Makes report entries fatal: {@link #build()} throws a {@link PaletteException} for a palette whose report has an
         * entry the predicate accepts, after the {@link #reports(Consumer) reports} consumer got the report. For example
         * {@code failOn(entry -> entry.level() == PaletteReport.Level.WARNING)} fails on every warning. It applies to
         * the palettes this instance compiles; the report of {@link Palette#extend} is the caller's to check.
         *
         * @param failOn which entries are fatal; default none
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder failOn(@NonNull Predicate<PaletteReport.Entry> failOn) {
            this.failOn = Objects.requireNonNull(failOn);
            return this;
        }

        /**
         * Drops the custom items and blocks of the {@link #layer(PaletteLayer) layers} that cannot be compiled, instead of
         * failing {@link #build()} at the first one. Each dropped entry is passed to the consumer, as the
         * {@link PaletteException} that names its version, layer and identifier; all of them in one build, on the
         * calling thread, before the {@link #reports(Consumer) reports}. An entry is dropped from every version, also if
         * only one version cannot compile it. An item that places a dropped block (its replacing item among them) is
         * dropped too, with its own exception, whose cause is the block's. A problem that is not about one item or block
         * (a callback that throws, a voxel shape defined twice) still fails the build. {@link Palette#extend} is not
         * affected.
         *
         * @param invalidContent receives what was dropped; default none: {@link #build()} throws
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder onInvalidContent(@NonNull Consumer<PaletteException> invalidContent) {
            this.invalidContent = Objects.requireNonNull(invalidContent);
            return this;
        }

        /** The default reports consumer. */
        private static void log(PaletteReport report) {
            System.Logger logger = System.getLogger("dev.opencollab.paletter");
            for (PaletteReport.Entry entry : report.entries()) {
                System.Logger.Level level = entry.level() == PaletteReport.Level.WARNING ? System.Logger.Level.WARNING
                    : System.Logger.Level.DEBUG;
                if (logger.isLoggable(level)) {
                    logger.log(level, "{0}: {1}", report.version(), entry);
                }
            }
        }

        /**
         * Adds content applied to every palette, after the layers added before it.
         *
         * @param layer the layer to add
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder layer(@NonNull PaletteLayer layer) {
            layers.add(Objects.requireNonNull(layer));
            return this;
        }

        /**
         * Loads the behaviour values ({@link Palette#resolve(dev.opencollab.paletter.vanilla.BedrockBlockState)}{@code .behaviour()},
         * {@code ResolvedItem#behaviour()}) with the palettes, or none. On, {@link #build()} builds them for every served
         * version (about a megabyte each) and {@link Palette#extend} for a layer's own content, so no read builds or loads
         * anything. Off, the behaviour data is never read or kept (its generated classes are not even loaded), and asking
         * for a behaviour value throws {@link IllegalStateException}; resolutions and everything else work as before. For
         * consumers that never read behaviour values (a proxy that only translates).
         *
         * @param behaviour whether behaviour values are loaded; default {@code true}
         * @return this builder
         * @since 1.0.0
         */
        public @NonNull Builder behaviour(boolean behaviour) {
            this.behaviour = behaviour;
            return this;
        }

        /**
         * Creates the Paletter and compiles the palette of every served version now, so no later call waits for data:
         * each palette is built with everything its lookups use (behaviour values unless {@link #behaviour(boolean) off},
         * voxel shapes, creative content, lookup tables). The versions compile at the same time, on a few threads of their
         * own (at most one per processor) that end with this call; the palettes are the same as compiled one after another.
         * Each is passed to the {@link #reports reports} consumer on the calling thread, oldest version first. Narrow the
         * versions with {@link #versions(Predicate)} to compile fewer.
         *
         * @return the Paletter
         * @throws IllegalArgumentException if {@link #versions(Predicate)} accepts no data version, a protocol of
         *                                  {@link #protocols(int...)} is older than all data, or experiments are
         *                                  enabled for a version that is not served
         * @throws PaletteException if a report has an entry {@link #failOn(Predicate)} accepts
         * @throws PaletteException if a layer cannot be compiled: the first version's failure, after the palettes that
         *                          compiled were reported. With {@link #onInvalidContent(Consumer)}, only if the problem is
         *                          not about one custom item or block
         * @throws java.io.UncheckedIOException if the data source cannot be read
         * @since 1.0.0
         */
        public @NonNull Paletter build() {
            Paletter paletter = new Paletter(this);
            paletter.want();
            if (compileOnBuild) {
                paletter.compileAll(sequential);
            }
            return paletter;
        }
    }

    /** {@link #bundled()}: compiled on first use. */
    private static final class Holder {
        private static final Paletter BUNDLED = builder().build();
    }

    /**
     * The loaders every Paletter over the bundled data shares its data and canonical ids through (see
     * {@link #sharesBundledData}, {@link #sharedCanonicals}). Never compiled: they only load data, so they keep no palette.
     */
    private static final class Loaders {
        private static final Paletter BUNDLED = new Paletter(builder());
        private static final Paletter WITH_PREVIEWS = new Paletter(builder().previews(true));
        /** How many Paletters over the bundled data are in {@link #compileAll} now. */
        private static final AtomicInteger COMPILING = new AtomicInteger();
    }

    // ---- Properties ----

    /**
     * Reads the properties of a vanilla item without compiling a palette.
     *
     * @param type the vanilla item type
     * @param version the data version
     * @return the properties of a vanilla item in a version, without compiling a palette; empty for custom items and for
     * items the version does not have. Equal to {@code palette.itemDefinition(type.identifier()).properties()} of a palette of that version
     * @since 1.0.0
     */
    public @NonNull Properties properties(@NonNull BedrockItemType type, @NonNull DataVersion version) {
        return sourceData.properties().item(type.identifier(), version);
    }

    /**
     * Reads the properties of a vanilla block without compiling a palette.
     *
     * @param type the vanilla block type
     * @param version the data version
     * @return the properties of a vanilla block in a version, without compiling a palette; empty for custom blocks and for
     * blocks the version does not have
     * @since 1.0.0
     */
    public @NonNull Properties properties(@NonNull BedrockBlockType type, @NonNull DataVersion version) {
        return sourceData.properties().block(type.identifier(), version);
    }
}
