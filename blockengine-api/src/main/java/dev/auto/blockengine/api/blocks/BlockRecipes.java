package dev.auto.blockengine.api.blocks;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.jetbrains.annotations.NotNull;

import java.util.function.Consumer;

/** Recipes for the block currently being registered by {@link BlockAdapter#setRecipes(BlockRecipes)}. */
public interface BlockRecipes {
    /**
     * Declares a shaped recipe producing one normal default-state item for this block.
     * Configure the shape, ingredients and optional recipe book settings in the callback.
     * The key must be unique in the server recipe registry. BlockEngine handles registration,
     * discovery for players, and removal when the contributing plugin disables.
     */
    void shaped(@NotNull NamespacedKey key, @NotNull Consumer<ShapedRecipe> configure);

    /**
     * Builds an exact ingredient choice from one or more complete AutoLib item snapshots.
     * Each alternative matches one item with its native components and persistent data.
     * Requires the optional AutoLib item API. Ordinary Paper ingredients work independently.
     *
     * @throws IllegalArgumentException if the list is empty or a snapshot is invalid
     * @throws IllegalStateException if AutoLib's item API is unavailable
     */
    @NotNull RecipeChoice.ExactChoice exactEncoded(@NotNull String... snapshots);
}
