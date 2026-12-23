package dev.opencollab.paletter;

import dev.opencollab.paletter.block.BlockProperty;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.component.BlockTags;
import dev.opencollab.paletter.block.component.LightEmission;
import org.cloudburstmc.nbt.NBTInputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.nbt.NbtUtils;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Block tags in a permutation against what BDS sent (data/bds/BUILD/permutation-tags, the build tools PinnedProbes pins it to) for the probe add-on data/addons/permutation-tags:
 * the permutation's own {@code blockTags}, no {@code components} when it has only tags; a tag with a '.' as any other.
 */
class PermutationTagsTest {
    private static final Paletter PALETTER = Paletter.bundled();
    private static final String CONDITION = "query.block_state('paletter:flag') == true";

    private static CustomBlock.Builder block(String name) {
        return CustomBlock.builder("paletter:" + name).property(BlockProperty.bool("paletter:flag"));
    }

    @Test
    void permutationTagsAreSentAsBdsSendsThem() throws IOException {
        List<CustomBlock> blocks = List.of(
            block("pt_control").permutation(CONDITION, LightEmission.of(15)).build(),
            block("pt_tags").permutation(CONDITION, BlockTags.builder().tags(List.of("paletter_a")).build()).build(),
            block("pt_tags_both").tags("paletter_a").permutation(CONDITION, BlockTags.builder().tags(List.of("paletter_b")).build()).build(),
            // BDS accepts a tag with a '.' at both levels and sends it as written
            block("pt_dotted").permutation(CONDITION, BlockTags.builder().tags(List.of("paletter.dotted_tag")).build()).build(),
            block("pt_dotted_top").tags("paletter.dotted_tag").permutation(CONDITION, LightEmission.of(15)).build());
        PaletteLayer.Builder layer = PaletteLayer.builder("permutation-tags");
        blocks.forEach(layer::block);
        Palette palette = Palettes.palette(PALETTER.newest().protocolVersion(), layer.build());
        List<NbtMap> captured = captured();
        for (CustomBlock block : blocks) {
            NbtMap bds = captured.stream().filter(b -> b.getString("name").equals(block.identifier())).findFirst().orElseThrow()
                .getCompound("properties");
            NbtMap sent = palette.blocks().blockProperties().stream().filter(b -> b.getName().equals(block.identifier())).findFirst()
                .orElseThrow().getProperties();
            assertEquals(bds.getList("permutations", NbtType.COMPOUND), sent.getList("permutations", NbtType.COMPOUND), block.identifier());
            assertEquals(bds.getList("blockTags", NbtType.STRING, List.of()), sent.getList("blockTags", NbtType.STRING, List.of()), block.identifier());
        }
    }

    private static List<NbtMap> captured() throws IOException {
        List<Path> captures;
        try (Stream<Path> builds = Files.list(Path.of(System.getProperty("paletter.root", "..")).resolve("data/bds"))) {
            captures = builds.map(build -> build.resolve("permutation-tags/custom_block_properties.nbt")).filter(Files::isRegularFile).toList();
        }
        assertEquals(1, captures.size(), "the probe is captured on one build: " + captures);
        Path capture = captures.getFirst();
        try (InputStream stream = Files.newInputStream(capture); NBTInputStream input = NbtUtils.createGZIPReader(stream)) {
            return ((NbtMap) input.readTag()).getList("blocks", NbtType.COMPOUND);
        }
    }
}
