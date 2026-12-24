package dev.opencollab.paletter.recipes;

import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.RecipeUnlockingRequirement.UnlockingContext;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.data.PaletteDataSource;
import dev.opencollab.paletter.vanilla.BedrockItems;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The bundled recipes load for every bundled data version and hold what the captures show. */
class VanillaRecipesTest {
    private static final List<DataVersion> VERSIONS = PaletteDataSource.bundled().versions();

    @Test
    void everyCoreVersionHasABundleAndLoads() {
        assertEquals(VERSIONS, VanillaRecipes.versions());
        for (DataVersion version : VERSIONS) {
            VanillaRecipes recipes = VanillaRecipes.of(version);
            assertEquals(version, recipes.version());
            assertTrue(recipes.recipes().size() > 3000, version.toString());
            assertFalse(recipes.potionMixes().isEmpty(), version.toString());
            assertFalse(recipes.containerMixes().isEmpty(), version.toString());
            assertEquals(14, recipes.recipes().stream().filter(recipe -> recipe instanceof Recipe.Multi).count(), version.toString());
        }
    }

    @Test
    void aVersionWithoutABundleThrowsOrFallsBack() {
        DataVersion unknown = DataVersion.of("custom", 1);
        assertThrows(IllegalArgumentException.class, () -> VanillaRecipes.of(unknown));
        assertNull(VanillaRecipes.of(unknown, null));
        VanillaRecipes fallback = VanillaRecipes.of(VERSIONS.getFirst());
        assertSame(fallback, VanillaRecipes.of(unknown, fallback));
        assertSame(fallback, VanillaRecipes.of(VERSIONS.getFirst(), null));
        // Exact: the same name with another protocol is not that version
        assertNull(VanillaRecipes.of(DataVersion.of(VERSIONS.getFirst().name(), 1), null));
    }

    @Test
    void aShapedRecipeIsAsCaptured() {
        Recipe.Shaped barrel = VanillaRecipes.of(VERSIONS.getLast()).recipes().stream()
            .filter(recipe -> recipe instanceof Recipe.Shaped shaped && shaped.id().equals("minecraft:barrel"))
            .map(recipe -> (Recipe.Shaped) recipe).findFirst().orElseThrow();
        assertEquals(3, barrel.width());
        assertEquals(3, barrel.height());
        assertEquals(9, barrel.ingredients().size());
        Ingredient.AnyVariant stick = assertInstanceOf(Ingredient.AnyVariant.class, barrel.ingredients().getFirst());
        assertEquals(BedrockItems.STICK, stick.type());
        assertEquals(new Ingredient.Tag("minecraft:wooden_slabs", 1), barrel.ingredients().get(1));
        assertEquals(new Ingredient.Empty(), barrel.ingredients().get(4));
        assertEquals(BedrockItems.BARREL.base(), barrel.results().getFirst().item());
        assertEquals("minecraft:barrel", barrel.results().getFirst().blockState().getString("name"));
    }

    @Test
    void equalValuesOfAVersionAreOneObject() {
        Map<Object, Object> first = new HashMap<>();
        for (Recipe recipe : VanillaRecipes.of(VERSIONS.getLast()).recipes()) {
            if (recipe instanceof Recipe.Shaped shaped) {
                List<Object> values = new ArrayList<>(shaped.ingredients());
                values.add(shaped.unlock());
                shaped.results().forEach(result -> values.addAll(List.of(result, result.item())));
                for (Object value : values) {
                    assertSame(first.computeIfAbsent(value, v -> v), value, value::toString);
                }
            }
        }
    }

    @Test
    void smeltingIsShapelessAtAFurnaceStation() {
        assertTrue(VanillaRecipes.of(VERSIONS.getLast()).recipes().stream()
            .anyMatch(recipe -> recipe instanceof Recipe.Shapeless shapeless && shapeless.station().equals(RecipeStations.FURNACE)));
    }

    @Test
    void recipesCheckTheirOwnShape() {
        Ingredient stick = new Ingredient.AnyVariant(BedrockItems.STICK, 1);
        Result result = Result.builder().item(BedrockItems.TORCH.base()).count(4).build();
        Recipe.Shaped.Builder shaped = Recipe.Shaped.builder().id("x").ingredients(List.of(stick)).results(List.of(result))
            .station(RecipeStations.CRAFTING_TABLE).assumeSymmetry(true);
        assertThrows(IllegalArgumentException.class, () -> shaped.grid(1, 2).build());
        assertThrows(IllegalArgumentException.class, () -> shaped.grid(1, 1).results(List.of()).build());
        assertThrows(IllegalArgumentException.class, () -> Recipe.Shapeless.builder().id("x").ingredients(List.of(stick))
            .station(RecipeStations.CRAFTING_TABLE).build());
        assertThrows(IllegalArgumentException.class, () -> new Ingredient.Tag("minecraft:planks", 0));
        assertThrows(IllegalArgumentException.class, () -> new Ingredient.AnyVariant(BedrockItems.STICK, 0));
        assertThrows(IllegalArgumentException.class, () -> Result.builder().item(BedrockItems.TORCH.base()).count(0).build());
        // The builder convention: a missing required field fails build(), a null fails its setter at once
        assertThrows(IllegalStateException.class, () -> Result.builder().build());
        assertThrows(IllegalStateException.class, () -> Recipe.Shapeless.builder().id("x").build());
        assertThrows(IllegalStateException.class, () -> Recipe.SmithingTrim.builder().build());
        assertThrows(NullPointerException.class, () -> Result.builder().item((dev.opencollab.paletter.vanilla.BedrockItemVariant) null));
        assertThrows(NullPointerException.class, () -> shaped.station(null));
        Recipe.Shaped built = shaped.grid(1, 1).results(List.of(result)).build();
        assertEquals(built, built.toBuilder().build());
        assertEquals(Unlock.of(UnlockingContext.NONE), built.unlock(), "the default unlock");
    }

    @Test
    void unlocksHaveIngredientsOnlyWithTheContextNone() {
        Ingredient stick = new Ingredient.AnyVariant(BedrockItems.STICK, 1);
        assertEquals(UnlockingContext.NONE, Unlock.byIngredients(List.of(stick)).context());
        assertEquals(List.of(stick), Unlock.byIngredients(List.of(stick)).ingredients());
        assertTrue(Unlock.of(UnlockingContext.PLAYER_IN_WATER).ingredients().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Unlock.read(UnlockingContext.ALWAYS_UNLOCKED, List.of(stick)));
    }
}
