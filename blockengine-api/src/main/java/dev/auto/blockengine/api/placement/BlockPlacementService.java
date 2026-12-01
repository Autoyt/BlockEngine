package dev.auto.blockengine.api.placement;

import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

import java.util.function.BooleanSupplier;

/**
 * Checked player construction on the server thread. Item and model accessors return fresh copies.
 * Successful operations debit one matching storage item in every game mode. A caller that returns
 * a displaced item must do so only after the operation returns true.
 */
public interface BlockPlacementService {
    /** True for a break permission check issued by a checked exchange. Protection listeners should still apply. */
    default boolean isReplacing(@NotNull BlockBreakEvent event) {
        return false;
    }

    /** A registered, placeable inventory item with the placement orientation captured at selection. */
    interface Source {
        String blockId();
        String stateId();
        ItemStack displayItem();
        Quaternionf rotation();
    }

    /** A token for exactly one recoverable block record, including its original item and display orientation. */
    interface Recovery {
        String blockId();
        String stateId();
        boolean isCurrent(@NotNull Block target);
        ItemStack returnItem();
        ItemStack displayItem();
        Quaternionf rotation();
    }

    /** Resolves genuine block items, including previously issued items; rejects placeholders and missing states. */
    @Nullable Source resolve(@Nullable ItemStack actual, @NotNull BlockFace horizontalFacing, @NotNull BlockFace lookFace);

    /** Reads loaded vanilla destinations without events, mutations or inventory debits. */
    boolean canPlace(@NotNull Player player, @NotNull Block target, @NotNull Source source, @NotNull BlockData expectedBefore);

    /** Checked placement of an ordinary inventory item onto a loaded vanilla target. */
    default boolean canPlace(@NotNull Player player, @NotNull Block target, @NotNull ItemStack incoming,
                             @NotNull BlockData after, @NotNull BlockData expectedBefore) {
        return canPlace(player, target, incoming, after, expectedBefore, BlockFace.UP);
    }

    /** The supplied face also selects the substrate for Adventure mode's placement predicate. */
    boolean canPlace(@NotNull Player player, @NotNull Block target, @NotNull ItemStack incoming,
                     @NotNull BlockData after, @NotNull BlockData expectedBefore, @NotNull BlockFace placementFace);

    /** Places the exact supplied block data, rechecking the source, destination and payer before committing. */
    boolean place(@NotNull Player player, @NotNull Block target, @NotNull ItemStack incoming, @NotNull BlockData after,
                  @NotNull BlockData expectedBefore, @NotNull BlockFace placementFace, @NotNull BooleanSupplier active);

    /** Checks permissions and placement events, revalidates the caller's operation and pays exactly one matching storage item at commit. */
    boolean place(@NotNull Player player, @NotNull Block target, @NotNull Source source, @NotNull BlockData expectedBefore,
                  @NotNull BooleanSupplier active);

    /** Offers only opt-in, stateless blocks whose current state has a recoverable item. */
    @Nullable Recovery recoverable(@NotNull Block target);

    /** Checks a proposed exchange against the live record without events or side effects. */
    boolean canExchange(@NotNull Player player, @NotNull Block target, @NotNull Recovery expected, @NotNull Source incoming);

    /** Checks vanilla placement on an exact recoverable record without events or side effects. */
    boolean canExchange(@NotNull Player player, @NotNull Block target, @NotNull Recovery expected,
                        @NotNull ItemStack incoming, @NotNull BlockData after);

    /** Exchanges a recoverable block for a registered custom block. On success the caller owns the original return item. */
    boolean exchange(@NotNull Player player, @NotNull Block target, @NotNull Recovery expected,
                     @NotNull Source incoming, @NotNull BooleanSupplier active);

    /** Exchanges a recoverable block for vanilla block data, consuming one matching vanilla item from storage. */
    default boolean exchange(@NotNull Player player, @NotNull Block target, @NotNull Recovery expected,
                             @NotNull ItemStack incoming, @NotNull BlockData after, @NotNull BooleanSupplier active) {
        return exchange(player, target, expected, incoming, after, BlockFace.UP, active);
    }

    /** Preserves the placement face for custody and protection events when exchanging for vanilla data. */
    boolean exchange(@NotNull Player player, @NotNull Block target, @NotNull Recovery expected, @NotNull ItemStack incoming,
                     @NotNull BlockData after, @NotNull BlockFace placementFace, @NotNull BooleanSupplier active);
}
