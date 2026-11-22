package dev.auto.blockengine.registry;

import dev.auto.blockengine.api.blocks.BlockRecipes;
import dev.auto.blockengine.items.ItemManager;
import dev.auto.blockengine.types.BlockDefinition;
import dev.auto.blockengine.types.BlockName;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** Installs the recipes declared by a block and removes them with its definition. */
final class BlockRecipeRegistry implements BlockRecipes {
    private static final Map<BlockName, List<ShapedRecipe>> registered = new HashMap<>();

    private final BlockDefinition block;
    private final Map<NamespacedKey, ShapedRecipe> declarations = new LinkedHashMap<>();
    private boolean open = true;

    private BlockRecipeRegistry(BlockDefinition block) {
        this.block = block;
    }

    static void register(BlockDefinition block) {
        BlockRecipeRegistry registrar = new BlockRecipeRegistry(block);
        try {
            block.adapter().setRecipes(registrar);
        } finally {
            registrar.open = false;
        }
        if (registrar.declarations.isEmpty()) {
            return;
        }

        // Check the entire batch before changing the server's recipe registry.
        for (NamespacedKey key : registrar.declarations.keySet()) {
            if (Bukkit.getRecipe(key) != null) {
                throw new IllegalArgumentException("Recipe key is already registered: " + key);
            }
        }

        List<NamespacedKey> added = new ArrayList<>();
        List<ShapedRecipe> installed = new ArrayList<>();
        try {
            for (ShapedRecipe recipe : registrar.declarations.values()) {
                if (!Bukkit.addRecipe(recipe, false)) {
                    throw new IllegalArgumentException("Could not add recipe " + recipe.getKey());
                }
                added.add(recipe.getKey());
                // Paper can normalize shapes and ingredient choices on registration.
                installed.add((ShapedRecipe) Objects.requireNonNull(Bukkit.getRecipe(recipe.getKey())));
            }
        } catch (RuntimeException failure) {
            for (NamespacedKey key : added) {
                Bukkit.removeRecipe(key, false);
            }
            throw failure;
        }

        registered.put(block.name(), installed);
        Bukkit.updateRecipes();
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.discoverRecipes(added);
        }
    }

    @Override
    public void shaped(@NotNull NamespacedKey key, @NotNull Consumer<ShapedRecipe> configure) {
        checkOpen();
        ShapedRecipe recipe = new ShapedRecipe(key, ItemManager.create(block));
        configure.accept(recipe);
        if (declarations.putIfAbsent(key, recipe) != null) {
            throw new IllegalArgumentException("Duplicate recipe declaration: " + key);
        }
    }

    @Override
    public @NotNull RecipeChoice.ExactChoice exactEncoded(@NotNull String... snapshots) {
        checkOpen();
        if (snapshots.length == 0) {
            throw new IllegalArgumentException("An exact ingredient needs at least one snapshot.");
        }
        List<ItemStack> choices = new ArrayList<>(snapshots.length);
        for (String snapshot : snapshots) {
            choices.add(ItemManager.decodeSnapshot(snapshot).asOne());
        }
        return RecipeChoice.exactChoice(choices);
    }

    private void checkOpen() {
        if (!open || !Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("Declare block recipes on the server thread inside setRecipes.");
        }
    }

    static void discover(Player player) {
        for (List<ShapedRecipe> recipes : registered.values()) {
            List<NamespacedKey> keys = installedKeys(recipes);
            if (!keys.isEmpty()) {
                player.discoverRecipes(keys);
            }
        }
    }

    static void remove(BlockName block) {
        List<ShapedRecipe> recipes = registered.remove(block);
        if (recipes == null) {
            return;
        }

        // Other plugins may have replaced a key after we installed it.
        List<NamespacedKey> keys = installedKeys(recipes);
        if (keys.isEmpty()) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.undiscoverRecipes(keys);
        }
        for (NamespacedKey key : keys) {
            Bukkit.removeRecipe(key, false);
        }
        Bukkit.updateRecipes();
    }

    private static List<NamespacedKey> installedKeys(List<ShapedRecipe> recipes) {
        return recipes.stream()
                .filter(recipe -> stillInstalled(recipe, Bukkit.getRecipe(recipe.getKey())))
                .map(ShapedRecipe::getKey)
                .toList();
    }

    private static boolean stillInstalled(ShapedRecipe installed, Recipe current) {
        return current instanceof ShapedRecipe shaped
                && installed.getResult().equals(shaped.getResult())
                && Arrays.equals(installed.getShape(), shaped.getShape())
                && installed.getCategory() == shaped.getCategory()
                && installed.getGroup().equals(shaped.getGroup())
                && sameIngredients(installed.getChoiceMap(), shaped.getChoiceMap());
    }

    private static boolean sameIngredients(Map<Character, RecipeChoice> installed, Map<Character, RecipeChoice> current) {
        for (var entry : installed.entrySet()) {
            RecipeChoice before = entry.getValue();
            RecipeChoice after = current.get(entry.getKey());
            // Paper wraps a native predicate in a fresh lambda each time it returns the recipe.
            if (before instanceof RecipeChoice.PredicateChoice && after instanceof RecipeChoice.PredicateChoice) {
                if (!before.getItemStack().equals(after.getItemStack())) {
                    return false;
                }
            } else if (!Objects.equals(before, after)) {
                return false;
            }
        }
        return installed.size() == current.size();
    }
}
