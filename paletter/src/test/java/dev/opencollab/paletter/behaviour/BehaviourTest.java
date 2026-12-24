package dev.opencollab.paletter.behaviour;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.Palette;
import dev.opencollab.paletter.PaletteLayer;
import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.RegisteredBlockState;
import dev.opencollab.paletter.block.component.CollisionBox;
import dev.opencollab.paletter.block.component.DestructibleByMining;
import dev.opencollab.paletter.block.component.Friction;
import dev.opencollab.paletter.block.component.LightEmission;
import dev.opencollab.paletter.block.component.Movable;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.internal.behaviour.Behaviour;
import dev.opencollab.paletter.internal.behaviour.Capture;
import dev.opencollab.paletter.internal.behaviour.Provenance;
import dev.opencollab.paletter.internal.behaviour.VanillaBehaviour;
import dev.opencollab.paletter.internal.behaviour.vanilla.Changes;
import dev.opencollab.paletter.item.CustomItem;
import dev.opencollab.paletter.item.RegisteredItem;
import dev.opencollab.paletter.item.component.MaxStackSize;
import dev.opencollab.paletter.item.component.Rarity;
import dev.opencollab.paletter.item.component.UseAnimation;
import dev.opencollab.paletter.vanilla.BedrockBlocks;
import dev.opencollab.paletter.vanilla.BedrockItems;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BehaviourTest {
    private static final Paletter PALETTER = Paletter.builder().build();
    private static final DataVersion LATEST = PALETTER.newest();

    private static Palette latest() {
        return PALETTER.vanilla(LATEST);
    }

    /** @return the value the handles are built from: the resolution of the provenance path, boxed */
    private static Object resolved(Behaviour behaviour, RegisteredBlockState state, BehaviourKey<?> key) {
        Behaviour.Value value = behaviour.resolve(state, key);
        return value == null ? null : value.value();
    }

    private static Object resolved(Behaviour behaviour, RegisteredItem item, BehaviourKey<?> key) {
        Behaviour.Value value = behaviour.resolve(item, key);
        return value == null ? null : value.value();
    }

    /** @return what {@code get} says, null where there is no value */
    private static Object boxed(BlockValues values, BehaviourKey<?> key) {
        return switch (key) {
            case FloatKey k -> values.get(k);
            case IntKey k -> values.get(k);
            case BooleanKey k -> values.get(k);
            case ObjectKey k -> values.get(k);
        };
    }

    private static Object boxed(ItemValues values, BehaviourKey<?> key) {
        return switch (key) {
            case FloatKey k -> values.get(k);
            case IntKey k -> values.get(k);
            case BooleanKey k -> values.get(k);
            case ObjectKey k -> values.get(k);
        };
    }

    @Test
    void vanillaBlockValuesInEveryVersion() {
        for (DataVersion version : PALETTER.versions()) {
            Palette palette = PALETTER.vanilla(version);
            assertEquals(0.98f, palette.resolve(BedrockBlocks.ICE.defaultState()).behaviour().getOrThrow(BlockBehaviour.FRICTION), version.name());
            assertEquals(0.989f, palette.resolve(BedrockBlocks.BLUE_ICE.defaultState()).behaviour().getOrThrow(BlockBehaviour.FRICTION), version.name());
            assertEquals(0.6f, palette.resolve(BedrockBlocks.STONE.defaultState()).behaviour().getOrThrow(BlockBehaviour.FRICTION), version.name());
            assertEquals(1.5f, palette.resolve(BedrockBlocks.STONE.defaultState()).behaviour().getOrThrow(BlockBehaviour.DESTROY_TIME), version.name());
            assertEquals(BlockShape.FULL_CUBE, palette.resolve(BedrockBlocks.STONE.defaultState()).behaviour().getOrThrow(BlockBehaviour.COLLISION_SHAPE));
            assertEquals(BlockShape.EMPTY, palette.resolve(BedrockBlocks.AIR.defaultState()).behaviour().getOrThrow(BlockBehaviour.COLLISION_SHAPE));
        }
    }

    @Test
    void everyWayToNameAStateGivesAnEqualHandle() {
        Palette palette = latest();
        BlockValues byType = palette.resolve(BedrockBlocks.ICE.defaultState()).behaviour();
        assertEquals(byType, palette.resolve(BedrockBlocks.ICE.defaultState()).behaviour());
        assertEquals(byType, palette.resolveBlock(palette.runtimeId(BedrockBlocks.ICE.defaultState())).behaviour());
        assertSame(palette.blockDefinition(BedrockBlocks.ICE.defaultState()), byType.state());
        assertNull(palette.resolveBlock(0x7eadbeef), "no such runtime id");
        assertEquals(palette.resolve(BedrockItems.APPLE.base()).behaviour(), palette.resolve(BedrockItems.APPLE.base()).behaviour());
    }

    @Test
    void stairsHaveSeveralBoxes() {
        BlockShape shape = latest().resolve(BedrockBlocks.OAK_STAIRS.defaultState()).behaviour().getOrThrow(BlockBehaviour.COLLISION_SHAPE);
        assertTrue(shape.boxes().size() >= 2, shape.toString());
    }

    /**
     * The newest palette's values from a fixture store instead of the bundled one, so the sources and versions are the
     * test's, not whatever the newest data import brought: stone's friction from a third-party dump of the newest
     * version, the sword's attack damage from an older version only, its stack size from the Script API.
     */
    private static Behaviour fixture() {
        Palette palette = latest();
        List<DataVersion> versions = PALETTER.versions();
        DataVersion older = versions.get(versions.indexOf(LATEST) - 1);
        String sword = BedrockItems.DIAMOND_SWORD.identifier();
        String stone = "minecraft:stone";
        Capture allay = new Capture(Provenance.Source.CLOUDBURST_DATA, "CloudburstMC/Data@" + "a".repeat(40), older);
        Capture data = new Capture(Provenance.Source.CLOUDBURST_DATA, "CloudburstMC/Data@" + "0123456789".repeat(4), LATEST);
        Capture script = new Capture(Provenance.Source.SCRIPT_API, "script", LATEST);
        VanillaBehaviour.Builder store = VanillaBehaviour.builder();
        Changes old = new Changes(store.version(older));
        old.item(sword).maxDurability(7);
        old.itemSources(sword).maxDurability(allay);
        Changes latest = new Changes(store.version(LATEST));
        latest.block(stone, "").friction(0.6f);
        latest.blockSources(stone).friction(data);
        latest.changeItem(sword).maxStackSize(1);
        latest.itemSources(sword).maxStackSize(script);
        return Behaviour.of(palette, store.build(), null);
    }

    @Test
    void provenanceSaysWhereAndWhetherInherited() {
        Palette palette = latest();
        Behaviour behaviour = fixture();
        RegisteredBlockState stone = palette.blockDefinition(BedrockBlocks.STONE.defaultState());
        Provenance block = behaviour.provenance(stone, BlockBehaviour.FRICTION);
        assertEquals(Provenance.Source.CLOUDBURST_DATA, block.source());
        assertFalse(block.inherited());
        assertTrue(block.reference().startsWith("CloudburstMC/Data@"), block.reference());

        // No capture of the newest version: the value is inherited from an older one
        RegisteredItem sword = Objects.requireNonNull(palette.itemDefinition(BedrockItems.DIAMOND_SWORD.identifier()));
        Provenance item = behaviour.provenance(sword, ItemBehaviour.MAX_DURABILITY);
        assertEquals(Provenance.Source.CLOUDBURST_DATA, item.source());
        assertTrue(item.inherited());
        assertEquals(LATEST, item.version());
        assertTrue(item.captured().compareTo(LATEST) < 0);

        Provenance stack = behaviour.provenance(sword, ItemBehaviour.MAX_STACK_SIZE);
        assertEquals(Provenance.Source.SCRIPT_API, stack.source());
        assertFalse(stack.inherited());
    }

    @Test
    void bundledProvenanceIsConsistent() {
        for (DataVersion version : PALETTER.versions()) {
            Palette palette = PALETTER.vanilla(version);
            RegisteredBlockState stone = palette.blockDefinition(BedrockBlocks.STONE.defaultState());
            RegisteredItem sword = Objects.requireNonNull(palette.itemDefinition(BedrockItems.DIAMOND_SWORD.identifier()));
            List<Provenance> provenances = List.of(palette.behaviour().provenance(stone, BlockBehaviour.FRICTION),
                palette.behaviour().provenance(sword, ItemBehaviour.MAX_STACK_SIZE));
            for (Provenance provenance : provenances) {
                assertEquals(version, provenance.version());
                assertTrue(provenance.captured().compareTo(version) <= 0, provenance.toString());
                assertEquals(!provenance.captured().equals(version), provenance.inherited(), provenance.toString());
                assertFalse(provenance.userSet());
                assertFalse(provenance.reference().isBlank());
            }
        }
    }

    @Test
    void explainSaysTheValueAndWhereItComesFrom() {
        Palette palette = latest();
        Behaviour behaviour = fixture();
        String stone = behaviour.explain(palette.blockDefinition(BedrockBlocks.STONE.defaultState()), BlockBehaviour.FRICTION);
        assertEquals("0.6 from CloudburstMC/Data@0123456 (CLOUDBURST_DATA, third party), " + LATEST.name(), stone);

        RegisteredItem diamondSword = Objects.requireNonNull(palette.itemDefinition(BedrockItems.DIAMOND_SWORD.identifier()));
        String sword = behaviour.explain(diamondSword, ItemBehaviour.MAX_DURABILITY);
        assertTrue(sword.contains("(CLOUDBURST_DATA, third party)") && sword.endsWith("inherited by " + LATEST.name()), sword);

        // the probe measured the collision of a door in every version, and composed the box; the outline stays CloudburstMC/Data's
        var oldestDoor = PALETTER.vanilla(PALETTER.versions().getFirst()).resolve(BedrockBlocks.IRON_DOOR.defaultState()).behaviour();
        String door = oldestDoor.explain(BlockBehaviour.COLLISION_SHAPE);
        assertTrue(door.contains("(BDS_PROBE)") && door.contains("; post-processed: composed: "), door);
        String outline = oldestDoor.explain(BlockBehaviour.OUTLINE_SHAPE);
        assertTrue(outline.contains("(CLOUDBURST_DATA, third party)"), outline);

        CustomBlock plain = CustomBlock.builder("test:plain").build();
        Palette custom = palette.extend(PaletteLayer.builder("test").block(plain).build());
        String destroy = custom.resolveBlock(custom.blocks().block("test:plain").defaultState().getRuntimeId()).behaviour().explain(BlockBehaviour.DESTROY_TIME);
        assertTrue(destroy.startsWith("no value: "), destroy);
    }

    @Test
    void vanillaItemValues() {
        Palette palette = latest();
        assertEquals(16, palette.resolve(BedrockItems.ENDER_PEARL.base()).behaviour().getOrThrow(ItemBehaviour.MAX_STACK_SIZE));
        assertEquals(1561, palette.resolve(BedrockItems.DIAMOND_SWORD.base()).behaviour().getOrThrow(ItemBehaviour.MAX_DURABILITY));
        assertEquals(32, palette.resolve(BedrockItems.APPLE.base()).behaviour().getOrThrow(ItemBehaviour.USE_DURATION), "from the component data");
        RegisteredItem apple = Objects.requireNonNull(palette.itemDefinition(BedrockItems.APPLE.identifier()));
        assertEquals(Provenance.Source.WIRE, palette.behaviour().provenance(apple, ItemBehaviour.USE_DURATION).source());
        ItemValues bow = palette.resolve(BedrockItems.BOW.base()).behaviour();
        assertNull(bow.get(ItemBehaviour.USE_DURATION), "native item: no source has it");
        assertThrows(IllegalStateException.class, () -> bow.getOrThrow(ItemBehaviour.USE_DURATION));
        assertEquals(-1, bow.getOrElse(ItemBehaviour.USE_DURATION, -1));
    }

    @Test
    @Disabled("TODO(recapture): no rarity.json reaches the palette until the recapture of data PR #16")
    void itemRarity() {
        Palette palette = latest();
        NbtMap ominous = NbtMap.builder().putInt("Type", 1).build();
        assertEquals(Rarity.Value.EPIC, palette.resolve(BedrockItems.ELYTRA.base()).behaviour().getOrThrow(ItemBehaviour.RARITY));
        ItemValues stone = palette.resolve(BedrockItems.STONE.base()).behaviour();
        assertEquals(Rarity.Value.COMMON, stone.rarity(false, null));
        assertEquals(Rarity.Value.RARE, stone.rarity(true, null), "an enchanted stack is one step higher");
        ItemValues book = palette.resolve(BedrockItems.ENCHANTED_BOOK.base()).behaviour();
        assertEquals(book.getOrThrow(ItemBehaviour.RARITY), book.rarity(true, null), "exempt from the upgrade");
        assertEquals(Rarity.Value.EPIC, palette.resolve(BedrockItems.DRAGON_HEAD.base()).behaviour().rarity(true, null), "a rarity of its own");
        ItemValues banner = palette.resolve(BedrockItems.BANNER.base()).behaviour();
        assertEquals(Rarity.Value.UNCOMMON, banner.rarity(false, ominous));
        assertEquals(Rarity.Value.COMMON, banner.rarity(false, NbtMap.builder().putInt("Type", 0).build()));
        assertEquals(Rarity.Value.RARE, banner.rarity(true, null));

        CustomItem gem = CustomItem.builder("test:gem").component(Rarity.of(Rarity.Value.RARE)).build();
        CustomItem plain = CustomItem.builder("test:plain").build();
        Palette custom = Paletter.builder().layer(PaletteLayer.builder("test").item(gem).item(plain).build()).build()
            .palette(LATEST.protocolVersion());
        assertEquals(Rarity.Value.EPIC, custom.resolve(gem.type().base()).behaviour().rarity(true, null), "from its component");
        assertEquals(Rarity.Value.COMMON, custom.resolve(plain.type().base()).behaviour().rarity(false, ominous), "the BDS default");
    }

    @Test
    void customContentUsesItsComponents() {
        CustomBlock slab = CustomBlock.builder("test:slab")
            .component(Friction.of(0.1f))
            .component(DestructibleByMining.builder().secondsToDestroy(3).build())
            .component(LightEmission.of(10))
            .component(CollisionBox.of(CollisionBox.Entry.builder().origin(-8, 0, -8).size(16, 8, 16).build()))
            .build();
        CustomItem ruby = CustomItem.builder("test:ruby").component(MaxStackSize.of(16)).build();
        Palette palette = Paletter.builder().layer(PaletteLayer.builder("test").block(slab).item(ruby).build()).build()
            .palette(LATEST.protocolVersion());
        RegisteredBlockState state = palette.blocks().block("test:slab").defaultState();
        BlockValues values = palette.resolveBlock(state.getRuntimeId()).behaviour();

        assertEquals(0.9f, values.getOrThrow(BlockBehaviour.FRICTION), 1e-6f);
        assertEquals(3f, values.getOrThrow(BlockBehaviour.DESTROY_TIME));
        assertEquals(10, values.getOrThrow(BlockBehaviour.LIGHT_EMISSION));
        assertEquals(BlockShape.of(0, 0, 0, 1, 0.5f, 1), values.getOrThrow(BlockBehaviour.COLLISION_SHAPE));
        assertEquals(0f, values.getOrThrow(BlockBehaviour.EXPLOSION_RESISTANCE), "not on the wire: the BDS default");
        assertTrue(palette.behaviour().provenance(state, BlockBehaviour.EXPLOSION_RESISTANCE).bdsDefault());
        assertEquals(Provenance.Source.USER, palette.behaviour().provenance(state, BlockBehaviour.FRICTION).source());
        assertTrue(values.explain(BlockBehaviour.FRICTION).contains("(USER)"), values.explain(BlockBehaviour.FRICTION));

        assertEquals(16, palette.resolve(ruby.type().base()).behaviour().getOrThrow(ItemBehaviour.MAX_STACK_SIZE));
        assertEquals(0.98f, palette.resolve(BedrockBlocks.ICE.defaultState()).behaviour().getOrThrow(BlockBehaviour.FRICTION), "vanilla next to it");
    }

    @Test
    void keysAreChecked() {
        BlockValues stone = latest().resolve(BedrockBlocks.STONE.defaultState()).behaviour();
        // get, getOrElse and getOrThrow with a key of the other owner do not compile; explain checks at run time
        assertThrows(IllegalArgumentException.class, () -> stone.explain(ItemBehaviour.MAX_STACK_SIZE));
        assertThrows(IllegalArgumentException.class, () -> latest().resolve(BedrockItems.APPLE.base()).behaviour().explain(BlockBehaviour.FRICTION));
        assertSame(BlockBehaviour.FRICTION, BlockBehaviour.key("friction"));
        assertEquals(null, BlockBehaviour.key("max_stack_size"));
        // A custom block that sets nothing has no value for a key whose BDS default was never captured
        Palette custom = latest().extend(PaletteLayer.builder("test").block(CustomBlock.builder("test:plain").build()).build());
        BlockValues plain = custom.resolveBlock(custom.blocks().block("test:plain").defaultState().getRuntimeId()).behaviour();
        assertNull(plain.get(BlockBehaviour.DESTROY_TIME), "no default captured");
        IllegalStateException missing = assertThrows(IllegalStateException.class, () -> plain.getOrThrow(BlockBehaviour.DESTROY_TIME));
        assertTrue(missing.getMessage().contains("block:destroy_time") && missing.getMessage().contains("has no value"), missing.getMessage());
        assertEquals(2f, plain.getOrElse(BlockBehaviour.DESTROY_TIME, 2f));
        assertEquals(3f, plain.getOrElse(BlockBehaviour.DESTROY_TIME, 3f));
    }

    @Test
    void ordinalsAreDenseOverEveryKey() {
        List<BehaviourKey<?>> keys = new java.util.ArrayList<>(BlockBehaviour.keys());
        keys.addAll(ItemBehaviour.keys());
        for (int i = 0; i < keys.size(); i++) {
            assertEquals(i, keys.get(i).ordinal(), keys.get(i).toString());
        }
    }

    @Test
    void thirdPartyValuesAreMarkedAndBdsOnesAreNot() {
        Palette palette = latest();
        RegisteredBlockState stone = palette.blockDefinition(BedrockBlocks.STONE.defaultState());
        assertTrue(palette.behaviour().provenance(stone, BlockBehaviour.FRICTION).thirdParty());
        assertFalse(palette.behaviour().provenance(stone, BlockBehaviour.FRICTION).userSet());
        RegisteredItem sword = Objects.requireNonNull(palette.itemDefinition(BedrockItems.DIAMOND_SWORD.identifier()));
        assertFalse(palette.behaviour().provenance(sword, ItemBehaviour.MAX_STACK_SIZE).thirdParty(), "own Script API capture");
        assertFalse(Provenance.Source.WIRE.thirdParty());
        assertEquals(0, Provenance.Source.USER.ordinal(), "what the user set beats everything");
        assertTrue(Provenance.Source.CLOUDBURST_DATA.ordinal() < Provenance.Source.BDS_DEFAULT.ordinal());
        assertTrue(Provenance.Source.WIRE.ordinal() < Provenance.Source.CLOUDBURST_DATA.ordinal(), "BDS evidence ranks above third parties");
        assertFalse(Provenance.Source.BDS_PROBE.thirdParty());
        assertTrue(Provenance.Source.BDS_PROBE.ordinal() < Provenance.Source.CLOUDBURST_DATA.ordinal(), "the probe is direct BDS evidence");
    }

    /** Where a door's panel is, by what the probe measured on BDS 1.26.36.1 to 1.26.70.26: the 0.1825 thick panel in every state. */
    private static BlockShape probedPanel(String direction, boolean open, boolean hinge) {
        float high = 1 - 0.1825f;
        float low = 0.1825f;
        // closed: the panel is on the side the door faces; open: a quarter turn towards the hinge
        boolean xAxis = open ? direction.equals("east") || direction.equals("west") : direction.equals("north") || direction.equals("south");
        boolean highSide = !open ? direction.equals("north") || direction.equals("east")
            : hinge ? direction.equals("south") || direction.equals("east") : direction.equals("north") || direction.equals("west");
        float min = highSide ? high : 0;
        float max = highSide ? 1 : low;
        return xAxis ? BlockShape.of(min, 0, 0, max, 1, 1) : BlockShape.of(0, 0, min, 1, 1, max);
    }

    @Test
    void doorsAreWhereTheProbeMeasuredThemInEveryVersion() {
        for (DataVersion version : PALETTER.versions()) {
            doorsAreWhereTheProbeMeasuredThem(PALETTER.vanilla(version));
        }
    }

    private static void doorsAreWhereTheProbeMeasuredThem(Palette palette) {
        int checked = 0;
        for (String door : List.of("minecraft:wooden_door", "minecraft:iron_door", "minecraft:copper_door", "minecraft:crimson_door")) {
            for (RegisteredBlockState state : palette.blocks().states(door)) {
                String direction = state.states().getString("minecraft:cardinal_direction");
                BlockShape expected = probedPanel(direction, state.states().getByte("open_bit") != 0, state.states().getByte("door_hinge_bit") != 0);
                Provenance provenance = palette.behaviour().provenance(state, BlockBehaviour.COLLISION_SHAPE);
                assertEquals(expected, palette.resolveBlock(state.getRuntimeId()).behaviour().getOrThrow(BlockBehaviour.COLLISION_SHAPE), state.toString());
                assertEquals(Provenance.Source.BDS_PROBE, provenance.source(), state.toString());
                assertFalse(provenance.thirdParty());
                assertFalse(provenance.disputed());
                assertTrue(provenance.postProcessing().startsWith("composed:"), provenance.postProcessing());
                checked++;
            }
        }
        assertEquals(4 * 32, checked);
        // The probe measured the collision, not the outline: that stays what CloudburstMC/Data says
        RegisteredBlockState door = palette.blocks().states("minecraft:iron_door").getFirst();
        Provenance outline = palette.behaviour().provenance(door, BlockBehaviour.OUTLINE_SHAPE);
        assertEquals(Provenance.Source.CLOUDBURST_DATA, outline.source());
        assertFalse(outline.disputed());
    }

    @Test
    void theSameStateHasTheValuesOfEachVersion() {
        // Vanilla states are shared between versions (same instance), their values are not: they are per palette
        Palette newest = latest();
        Palette oldest = PALETTER.vanilla(PALETTER.versions().getFirst());
        RegisteredBlockState door = newest.blocks().states("minecraft:iron_door").getFirst();
        assertSame(door, oldest.resolveBlock(door.getRuntimeId()).behaviour().state());
        assertNotEquals(newest.resolveBlock(door.getRuntimeId()).behaviour(), oldest.resolveBlock(door.getRuntimeId()).behaviour());
        // every version has its own probe capture (the recapture of 2026-11-23): the value of each comes from its own build
        assertNotEquals(newest.behaviour().provenance(door, BlockBehaviour.COLLISION_SHAPE).captured(),
            oldest.behaviour().provenance(door, BlockBehaviour.COLLISION_SHAPE).captured(), "measured by the probe of each version");
    }

    /** @return {@code data/bds/<build>/behaviour-probe} of the build a data version is imported from ({@code builds.txt}) */
    private static Path probeOf(DataVersion version) throws IOException {
        Path root = Path.of(System.getProperty("paletter.root", ".."));
        String build = Files.readAllLines(root.resolve("paletter/src/main/resources/paletter/builds.txt")).stream()
            .filter(line -> !line.startsWith("#")).map(line -> line.split(" "))
            .filter(fields -> fields[0].equals(version.name())).map(fields -> fields[1]).findFirst()
            .orElseThrow(() -> new AssertionError("no build for " + version.name() + " in builds.txt"));
        Path probe = root.resolve("data/bds").resolve(build).resolve("behaviour-probe");
        assertTrue(Files.isDirectory(probe), "no behaviour-probe capture in " + probe);
        return probe;
    }

    /** @return a value of the probe's capture as the key's type */
    private static Object probed(BehaviourKey<?> key, JsonElement value) {
        return switch (key) {
            case FloatKey k -> value.getAsFloat();
            case IntKey k -> value.getAsInt();
            case BooleanKey k -> value.getAsBoolean();
            case ObjectKey k -> {
                // a shape: one [minX, minY, minZ, maxX, maxY, maxZ] per box
                List<Float> coordinates = new ArrayList<>();
                value.getAsJsonArray().forEach(box -> box.getAsJsonArray().forEach(c -> coordinates.add(c.getAsFloat())));
                float[] array = new float[coordinates.size()];
                for (int i = 0; i < array.length; i++) {
                    array[i] = coordinates.get(i);
                }
                yield BlockShape.of(array);
            }
        };
    }

    @Test
    void customBlocksGetTheDefaultsTheProbeMeasured() throws IOException {
        // each version has its own defaults: those of the probe of the palette's own build
        Path probe = probeOf(LATEST);
        JsonObject capture = JsonParser.parseString(Files.readString(probe.resolve("capture.json"))).getAsJsonObject();
        String build = probe.getParent().getFileName().toString();
        JsonObject bds = capture.getAsJsonObject("bds");

        CustomBlock block = CustomBlock.builder("test:plain").build();
        Palette palette = latest().extend(PaletteLayer.builder("test").block(block).build());
        Behaviour behaviour = palette.behaviour();
        RegisteredBlockState state = palette.blocks().block("test:plain").defaultState();
        BlockValues values = palette.resolveBlock(state.getRuntimeId()).behaviour();

        List<BehaviourKey<?>> measured = new ArrayList<>();
        for (JsonElement element : capture.getAsJsonArray("defaults")) {
            JsonObject entry = element.getAsJsonObject();
            BehaviourKey<?> key = BlockBehaviour.keys().stream().filter(k -> k.toString().equals(entry.get("key").getAsString()))
                .findFirst().orElseThrow(() -> new AssertionError("no block key " + entry.get("key")));
            measured.add(key);
            assertEquals(probed(key, entry.get("value")), boxed(values, key), key.toString());
            Provenance provenance = behaviour.provenance(state, key);
            assertTrue(provenance.bdsDefault(), key.toString());
            assertFalse(provenance.userSet());
            assertTrue(provenance.reference().contains("BDS_PROBE data/bds/" + build + "/behaviour-probe/capture.json (BDS "
                + bds.get("version").getAsString() + ", Build ID " + bds.get("build").getAsString() + ")"), provenance.reference());
        }
        assertFalse(measured.isEmpty());
        // What a custom block that sets neither has is not known while the probe does not measure it
        for (BehaviourKey<?> key : List.of(BlockBehaviour.DESTROY_TIME, BlockBehaviour.OUTLINE_SHAPE)) {
            if (!measured.contains(key)) {
                assertTrue(behaviour.provenance(state, key).unknownDefault(), key.toString());
                // get gives null, getOrThrow throws, getOrElse gives the fallback
                assertThrows(IllegalStateException.class, () -> strict(values, key), key.toString());
                assertNull(boxed(values, key), key.toString());
                assertTrue(values.explain(key).contains("(UNKNOWN_DEFAULT)"), values.explain(key));
            }
        }
        if (!measured.contains(BlockBehaviour.OUTLINE_SHAPE)) {
            assertSame(BlockShape.EMPTY, values.getOrElse(BlockBehaviour.OUTLINE_SHAPE, BlockShape.EMPTY));
        }
        if (!measured.contains(BlockBehaviour.DESTROY_TIME)) {
            assertEquals(-1f, values.getOrElse(BlockBehaviour.DESTROY_TIME, -1f));
        }
    }

    /** @return what {@code getOrThrow} says, boxed; it throws where there is no value */
    private static Object strict(BlockValues values, BehaviourKey<?> key) {
        return switch (key) {
            case FloatKey k -> values.getOrThrow(k);
            case IntKey k -> values.getOrThrow(k);
            case BooleanKey k -> values.getOrThrow(k);
            case ObjectKey k -> values.getOrThrow(k);
        };
    }

    @Test
    void userSetValuesAreToldFromDefaultsAndUnknownOnes() {
        CustomBlock block = CustomBlock.builder("test:block").component(Friction.of(0.1f)).build();
        CustomItem item = CustomItem.builder("test:thing").component(MaxStackSize.of(16)).build();
        Palette palette = latest().extend(PaletteLayer.builder("test").block(block).item(item).build());
        Behaviour behaviour = palette.behaviour();
        RegisteredBlockState state = palette.blocks().block("test:block").defaultState();

        Provenance friction = behaviour.provenance(state, BlockBehaviour.FRICTION);
        assertTrue(friction.userSet());
        assertEquals(0.9f, palette.resolveBlock(state.getRuntimeId()).behaviour().getOrThrow(BlockBehaviour.FRICTION), 1e-6f, "component 0.1: engine friction 1 - 0.1");
        assertFalse(friction.thirdParty());

        // No component and no known BDS default: no value, and the provenance says why
        assertThrows(IllegalStateException.class, () -> palette.resolveBlock(state.getRuntimeId()).behaviour().getOrThrow(BlockBehaviour.DESTROY_TIME));
        Provenance destroy = behaviour.provenance(state, BlockBehaviour.DESTROY_TIME);
        assertTrue(destroy.unknownDefault());
        assertEquals(Provenance.Source.UNKNOWN_DEFAULT, destroy.source());
        assertFalse(destroy.userSet());

        RegisteredItem registered = Objects.requireNonNull(palette.itemDefinition(item.type().identifier()));
        assertTrue(behaviour.provenance(registered, ItemBehaviour.MAX_STACK_SIZE).userSet());
        assertTrue(behaviour.provenance(registered, ItemBehaviour.COOLDOWN_TICKS).unknownDefault());

        // Vanilla values are never user-set
        RegisteredBlockState stone = palette.blockDefinition(BedrockBlocks.STONE.defaultState());
        assertFalse(behaviour.provenance(stone, BlockBehaviour.FRICTION).userSet());
    }

    @Test
    void aKnownBdsDefaultIsAMatterOfDataOnly() {
        CustomBlock block = CustomBlock.builder("test:block").component(Friction.of(0.1f)).build();
        Palette palette = latest().extend(PaletteLayer.builder("test").block(block).build());
        VanillaBehaviour.Builder builder = VanillaBehaviour.builder();
        builder.customDefault(LATEST, BlockBehaviour.DESTROY_TIME, 1f, Provenance.Source.BDS_PROBE, "test capture");
        Behaviour behaviour = Behaviour.of(palette, builder.build(), null);
        BlockValues values = behaviour.block(palette.blocks().indexOf(palette.blocks().block("test:block").defaultState()));

        assertEquals(1f, values.getOrThrow(BlockBehaviour.DESTROY_TIME));
        Provenance provenance = behaviour.provenance(values.state(), BlockBehaviour.DESTROY_TIME);
        assertEquals(Provenance.Source.BDS_DEFAULT, provenance.source());
        assertTrue(provenance.bdsDefault());
        assertFalse(provenance.userSet());
        assertTrue(provenance.reference().contains("BDS_PROBE") && provenance.reference().contains("test capture"), provenance.reference());
        assertEquals(0.9f, values.getOrThrow(BlockBehaviour.FRICTION), 1e-6f, "what the user set wins");
        assertEquals(-1f, values.getOrElse(BlockBehaviour.EXPLOSION_RESISTANCE, -1f), "another key without a default stays unknown");
    }

    /** A custom block with no component of the keys asked, in a palette of a version, with the behaviour data given. */
    private record Plain(Behaviour behaviour, RegisteredBlockState state) {
        private static final CustomBlock BLOCK = CustomBlock.builder("test:plain").build();

        static Plain of(Paletter paletter, DataVersion version, VanillaBehaviour data) {
            Palette palette = paletter.vanilla(version).extend(PaletteLayer.builder("test").block(BLOCK).build());
            return new Plain(Behaviour.of(palette, data, null), palette.blocks().block("test:plain").defaultState());
        }

        Object value(BehaviourKey<?> key) {
            return behaviour.resolve(state, key).value();
        }

        Provenance provenance(BehaviourKey<?> key) {
            return behaviour.provenance(state, key);
        }

        String explain(BehaviourKey<?> key) {
            return behaviour.explain(state, key);
        }
    }

    @Test
    void eachPaletteGetsTheDefaultsOfItsOwnVersionAndAReleaseNeverAPreviews() {
        // Synthetic: every version's probe measured the same defaults so far, so these differ on purpose
        Paletter paletter = Paletter.builder().behaviour(false).build();
        List<DataVersion> releases = paletter.versions().subList(0, paletter.versions().size() - 1);
        DataVersion oldest = releases.getFirst();
        DataVersion between = releases.get(1);
        DataVersion release = releases.getLast();
        DataVersion newest = paletter.newest();
        // A preview capture of the newest version's name: its palette stands in for a preview's, so no preview need be bundled
        DataVersion preview = DataVersion.preview(newest.name(), newest.protocolVersion());
        VanillaBehaviour.Builder builder = VanillaBehaviour.builder();
        builder.customDefault(oldest, BlockBehaviour.DESTROY_TIME, 1f, Provenance.Source.BDS_PROBE, "capture of the oldest");
        builder.customDefault(release, BlockBehaviour.DESTROY_TIME, 2f, Provenance.Source.BDS_PROBE, "capture of the release");
        builder.customDefault(preview, BlockBehaviour.DESTROY_TIME, 3f, Provenance.Source.BDS_PROBE, "capture of the preview");
        builder.customDefault(preview, BlockBehaviour.EXPLOSION_RESISTANCE, 5f, Provenance.Source.BDS_PROBE, "capture of the preview");
        VanillaBehaviour data = builder.build();

        Map.of(oldest, 1f, between, 1f, release, 2f, newest, 3f).forEach((version, value) ->
            assertEquals(value, Plain.of(paletter, version, data).value(BlockBehaviour.DESTROY_TIME), version.name()));

        // Each palette names the capture it used, and the older version it inherits from
        Plain own = Plain.of(paletter, release, data);
        assertTrue(own.provenance(BlockBehaviour.DESTROY_TIME).bdsDefault() && !own.provenance(BlockBehaviour.DESTROY_TIME).inherited());
        assertTrue(own.explain(BlockBehaviour.DESTROY_TIME).contains("capture of the release"), own.explain(BlockBehaviour.DESTROY_TIME));
        Plain inheriting = Plain.of(paletter, between, data);
        assertEquals(oldest, inheriting.provenance(BlockBehaviour.DESTROY_TIME).captured());
        assertTrue(inheriting.provenance(BlockBehaviour.DESTROY_TIME).inherited());
        String explained = inheriting.explain(BlockBehaviour.DESTROY_TIME);
        assertTrue(explained.contains("capture of the oldest") && explained.contains("inherited by " + between.name()), explained);

        // The preview's defaults are the preview's palettes' only
        for (DataVersion version : releases) {
            Plain plain = Plain.of(paletter, version, data);
            assertTrue(plain.provenance(BlockBehaviour.EXPLOSION_RESISTANCE).unknownDefault(), version.name());
            assertFalse(plain.explain(BlockBehaviour.DESTROY_TIME).contains("capture of the preview"), version.name());
        }
        assertEquals(5f, Plain.of(paletter, newest, data).value(BlockBehaviour.EXPLOSION_RESISTANCE));
        assertSame(data.customDefaults(release), data.customDefaults(release), "resolved once per version, shared by its palettes");
    }

    @Test
    void theBundledDefaultsNameTheProbeCaptureOfThePalettesVersion() {
        Paletter paletter = Paletter.builder().previews(true).build();
        for (DataVersion version : paletter.versions()) {
            Palette palette = paletter.vanilla(version).extend(PaletteLayer.builder("test").block(Plain.BLOCK).build());
            RegisteredBlockState state = palette.blocks().block("test:plain").defaultState();
            String explained = palette.behaviour().explain(state, BlockBehaviour.FRICTION);
            assertTrue(explained.contains("behaviour-probe/capture.json") && explained.contains(", " + version.name()), version + ": " + explained);
            if (!version.isPreview()) {
                assertFalse(explained.contains("beta"), version + " uses a preview capture: " + explained);
            }
        }
    }

    @Test
    void sessionPalettesShareTheVanillaValues() {
        Palette base = latest();
        BlockValues stone = base.resolve(BedrockBlocks.STONE.defaultState()).behaviour();
        CustomBlock block = CustomBlock.builder("test:block").component(Friction.of(0.1f)).build();
        Palette session = base.extend(PaletteLayer.builder("session").block(block).build());

        assertEquals(stone, session.resolve(BedrockBlocks.STONE.defaultState()).behaviour(), "a shared state has the values of the parent palette");
        int custom = session.blocks().block("test:block").defaultState().getRuntimeId();
        assertEquals(0.9f, session.resolveBlock(custom).behaviour().getOrThrow(BlockBehaviour.FRICTION), 1e-6f);
        assertNull(base.resolveBlock(custom), "not a state of the parent");

        // Another layer on top of the session still shares them, and the first session's block
        CustomBlock other = CustomBlock.builder("test:other").component(Friction.of(0.2f)).build();
        Palette second = session.extend(PaletteLayer.builder("second").block(other).build());
        assertEquals(stone, second.resolve(BedrockBlocks.STONE.defaultState()).behaviour());
        assertEquals(session.resolveBlock(custom).behaviour(), second.resolveBlock(custom).behaviour());
        assertEquals(0.8f, second.resolveBlock(second.blocks().block("test:other").defaultState().getRuntimeId()).behaviour().getOrThrow(BlockBehaviour.FRICTION), 1e-6f);

        // A layer without blocks adds no states: every value is the parent's
        Palette items = base.extend(PaletteLayer.builder("items").item(CustomItem.builder("test:i").build()).build());
        assertEquals(stone, items.resolve(BedrockBlocks.STONE.defaultState()).behaviour());
    }

    /** A palette with every kind of content: vanilla, a custom block and item, and an override of a vanilla item. */
    private static Palette mixed() {
        CustomBlock block = CustomBlock.builder("test:block").component(Friction.of(0.1f)).build();
        CustomItem item = CustomItem.builder("test:thing").component(MaxStackSize.of(16)).build();
        return latest().extend(PaletteLayer.builder("test").block(block).item(item)
            .overrideItem(BedrockItems.APPLE, apple -> apple.replaceComponents(MaxStackSize.of(3))).build());
    }

    @Test
    void theHandlesHoldTheValuesOfTheProvenancePath() {
        for (Palette palette : List.of(PALETTER.vanilla(PALETTER.versions().getFirst()), latest(), mixed())) {
            Behaviour behaviour = palette.behaviour();
            for (BehaviourKey<?> key : BlockBehaviour.keys()) {
                for (int i = 0; i < palette.blocks().size(); i += 7) {
                    RegisteredBlockState state = palette.blocks().byIndex(i);
                    assertEquals(resolved(behaviour, state, key), boxed(palette.resolveBlock(state.getRuntimeId()).behaviour(), key), state + " " + key);
                }
            }
            for (BehaviourKey<?> key : ItemBehaviour.keys()) {
                for (RegisteredItem item : palette.items().definitions()) {
                    assertEquals(resolved(behaviour, item, key), boxed(Objects.requireNonNull(behaviour.item(item)), key), item + " " + key);
                }
            }
        }
    }

    @Test
    void overriddenItemsAreUserSetForTheComponentsOfTheLayer() {
        Palette palette = mixed();
        RegisteredItem apple = Objects.requireNonNull(palette.itemDefinition(BedrockItems.APPLE.identifier()));
        assertEquals(3, palette.resolve(BedrockItems.APPLE.base()).behaviour().getOrThrow(ItemBehaviour.MAX_STACK_SIZE));
        assertTrue(palette.behaviour().provenance(apple, ItemBehaviour.MAX_STACK_SIZE).userSet());
        assertFalse(palette.behaviour().provenance(apple, ItemBehaviour.USE_DURATION).userSet());
        RegisteredItem pearl = Objects.requireNonNull(palette.itemDefinition(BedrockItems.ENDER_PEARL.identifier()));
        assertFalse(palette.behaviour().provenance(pearl, ItemBehaviour.MAX_STACK_SIZE).userSet());
    }

    @Test
    void itemHandlesOnlyKnowTheItemsOfThePalette() {
        Palette palette = mixed();
        RegisteredItem foreign = Objects.requireNonNull(PALETTER.vanilla(PALETTER.versions().getFirst()).itemDefinition(BedrockItems.APPLE.identifier()));
        assertEquals(null, palette.behaviour().item(foreign), "an item of another palette is not an item of this one");
        assertTrue(latest().resolve(CustomItem.builder("test:nowhere").build().type().base()).fallback(), "sent as the stand-in");
    }

    @Test
    void loadRunsOnceUnderConcurrentReads() throws Exception {
        // Not compiled by a Paletter: the first reads build the columns
        Behaviour behaviour = Behaviour.of(latest(), VanillaBehaviour.bundled(PALETTER.versions()).get(), null);
        assertFalse(behaviour.loaded());
        try (java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            List<java.util.concurrent.Future<Object>> columns = new java.util.ArrayList<>();
            for (int i = 0; i < 8; i++) {
                boolean blocks = i % 2 == 0;
                columns.add(pool.submit(() -> blocks ? behaviour.blockColumn(BlockBehaviour.COLLISION_SHAPE) : behaviour.itemColumn(ItemBehaviour.MAX_STACK_SIZE)));
            }
            for (int i = 2; i < 8; i++) {
                assertSame(columns.get(i % 2).get(), columns.get(i).get());
            }
        }
        assertTrue(behaviour.loaded());
    }

    @Test
    void valuesUseTheComponentValueClasses() {
        Palette palette = latest();
        assertSame(Movable.MovementType.PUSH_PULL, palette.resolve(BedrockBlocks.STONE.defaultState()).behaviour().getOrThrow(BlockBehaviour.MOVEMENT_TYPE));
        assertSame(Movable.MovementType.IMMOVABLE, palette.resolve(BedrockBlocks.OBSIDIAN.defaultState()).behaviour().getOrThrow(BlockBehaviour.MOVEMENT_TYPE));
        assertSame(Movable.Sticky.SAME, palette.resolve(BedrockBlocks.SLIME.defaultState()).behaviour().getOrThrow(BlockBehaviour.MOVABLE_STICKY));
        // Read back from what the palette sends for the component
        CustomItem potion = CustomItem.builder("test:potion").component(UseAnimation.of(UseAnimation.Value.DRINK)).build();
        Palette custom = palette.extend(PaletteLayer.builder("test").item(potion).build());
        assertSame(UseAnimation.Value.DRINK, custom.resolve(potion.type().base()).behaviour().getOrThrow(ItemBehaviour.USE_ANIMATION));
    }
}
