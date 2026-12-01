package dev.auto.blockengine.placement;

import dev.auto.blockengine.Main;
import dev.auto.blockengine.api.event.BlockEngineBlockBreakEvent;
import dev.auto.blockengine.api.event.BlockEngineBlockRemovedEvent;
import dev.auto.blockengine.api.event.BlockEngineModificationEvent;
import dev.auto.blockengine.api.placement.BlockPlacementService;
import dev.auto.blockengine.event.BlockEngineEvents;
import dev.auto.blockengine.integrity.BlockIntegrityManager;
import dev.auto.blockengine.items.ItemManager;
import dev.auto.blockengine.listeners.GameListener;
import dev.auto.blockengine.registry.BlockRegistry;
import dev.auto.blockengine.registry.NamespaceRegistry;
import dev.auto.blockengine.runtime.BlockDataManager;
import dev.auto.blockengine.runtime.ChunkEngine;
import dev.auto.blockengine.runtime.GravityManager;
import dev.auto.blockengine.runtime.RuntimeBlockView;
import dev.auto.blockengine.structure.SudoBlockManager;
import dev.auto.blockengine.types.BlockDefinition;
import dev.auto.blockengine.types.BlockLocationKey;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockCanBuildEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;

public final class CheckedBlockPlacement implements BlockPlacementService {
    private final Set<BlockLocationKey> inProgress = new HashSet<>();
    private final NativeAccess access = NativeAccess.load();

    private record Registered(BlockDefinition definition, String stateId, ItemStack original, ItemStack display,
                              BlockFace face, BlockData physics, BlockOrientation orientation) implements Source {
        public String blockId() { return definition.id(); }
        public ItemStack displayItem() { return display.clone(); }
        public Quaternionf rotation() { return new Quaternionf(orientation.rotation()); }
        boolean current() {
            return BlockRegistry.getBlock(blockId()) == definition && NamespaceRegistry.loaded(definition.name().namespace());
        }
    }

    private record Recovered(BlockDefinition definition, String stateId, RuntimeBlockView view, ItemStack item,
                             ItemStack display) implements Recovery {
        public String blockId() { return definition.id(); }
        public ItemStack returnItem() { return item.clone(); }
        public ItemStack displayItem() { return display.clone(); }
        public Quaternionf rotation() { return new Quaternionf(view.storedBlock().orientation().rotation()); }

        boolean sameRecord(Block target) {
            if (!loaded(target) || !view.location().equals(key(target)) || BlockRegistry.getBlock(blockId()) != definition) return false;
            RuntimeBlockView now = ChunkEngine.getBlock(view.location());
            return now != null && now.storedBlock() == view.storedBlock() && blockId().equals(now.storedBlock().blockId())
                    && stateId.equals(now.storedBlock().stateId()) && stateless(now.storedBlock())
                    && definition.adapter().allowsItemRecovery() && SudoBlockManager.getInstance().markerBlockId(target) == null;
        }

        public boolean isCurrent(Block target) {
            Main.serverThread();
            return sameRecord(target) && target.getType() == Main.getBackingBlock();
        }
    }

    @Override
    public @Nullable Source resolve(@Nullable ItemStack actual, BlockFace horizontalFacing, BlockFace lookFace) {
        Main.serverThread();
        BlockDefinition definition = BlockRegistry.getBlock(ItemManager.blockId(actual));
        if (definition == null || !definition.apiDefinition().item().placeable() || !NamespaceRegistry.loaded(definition.name().namespace())
                || ItemManager.sudoBlockId(actual) != null || ItemManager.wand(actual)) return null;
        Material carrier = definition.apiDefinition().item().material();
        if (actual.getType() != carrier && !(actual.getType() == Material.KNOWLEDGE_BOOK && carrier == Material.PAPER)) return null;
        String state = ItemManager.stateId(actual);
        if (state == null) state = definition.apiDefinition().defaultState();
        if (!definition.apiDefinition().states().containsKey(state)) return null;
        return new Registered(definition, state, actual.asOne(), ItemManager.display(definition, state), lookFace,
                VanillaRules.orientedData(definition, horizontalFacing, lookFace),
                BlockOrientation.forPlacement(definition.apiDefinition().placement(), horizontalFacing, lookFace));
    }

    @Override
    public @Nullable Recovery recoverable(Block target) {
        Main.serverThread();
        if (!loaded(target) || target.getType() != Main.getBackingBlock() || SudoBlockManager.getInstance().markerBlockId(target) != null) return null;
        RuntimeBlockView view = ChunkEngine.getBlock(key(target));
        if (view == null || !stateless(view.storedBlock())) return null;
        BlockDefinition definition = BlockRegistry.getBlock(view.storedBlock().blockId());
        String state = view.storedBlock().stateId();
        if (definition == null || !definition.adapter().allowsItemRecovery() || !definition.apiDefinition().item().placeable()
                || !NamespaceRegistry.loaded(definition.name().namespace()) || !definition.apiDefinition().states().containsKey(state)
                || ore(definition.name().name()) || ore(view.storedBlock().fallbackBlock().getKey().getKey())) return null;
        return new Recovered(definition, state, view, ItemManager.create(definition, state), ItemManager.display(definition, state));
    }

    private static boolean stateless(ChunkEngine.StoredBlock record) {
        return !record.unbreakable() && record.dropsItem() && record.payloadBytes() == 0 && record.displays().isEmpty()
                && record.data().stringData().isEmpty() && record.data().intData().isEmpty() && record.data().booleanData().isEmpty();
    }

    private static boolean ore(String name) {
        return name.endsWith("_ore") || name.equals("ancient_debris");
    }

    @Override
    public boolean canPlace(Player player, Block target, Source source, BlockData expectedBefore) {
        Main.serverThread();
        return source instanceof Registered registered && registered.current() && loaded(target)
                && target.getBlockData().equals(expectedBefore) && vanillaTarget(target)
                && allowed(player, target, registered.original, registered.physics, registered.face);
    }

    @Override
    public boolean canPlace(Player player, Block target, ItemStack incoming, BlockData after, BlockData expectedBefore, BlockFace face) {
        Main.serverThread();
        return loaded(target) && target.getBlockData().equals(expectedBefore) && vanillaTarget(target)
                && vanillaItem(incoming, after) && allowed(player, target, incoming, after, face);
    }

    @Override
    public boolean canExchange(Player player, Block target, Recovery expected, Source incoming) {
        Main.serverThread();
        return expected instanceof Recovered recovery && recovery.isCurrent(target)
                && incoming instanceof Registered registered && registered.current()
                && allowed(player, target, registered.original, registered.physics, registered.face);
    }

    @Override
    public boolean canExchange(Player player, Block target, Recovery expected, ItemStack incoming, BlockData after) {
        Main.serverThread();
        return expected instanceof Recovered recovery && recovery.isCurrent(target)
                && vanillaItem(incoming, after) && allowed(player, target, incoming, after, BlockFace.UP);
    }

    private static boolean vanillaItem(ItemStack incoming, BlockData after) {
        return incoming != null && !incoming.isEmpty() && incoming.getType().isBlock() && incoming.getType() == after.getMaterial()
                && singleCell(after) && incoming.getPersistentDataContainer().isEmpty()
                && !(incoming.getItemMeta() instanceof BlockStateMeta state && state.hasBlockState());
    }

    private boolean allowed(Player player, Block target, ItemStack item, BlockData physics, BlockFace face) {
        if (!player.isOnline() || player.getWorld() != target.getWorld() || player.getGameMode() == GameMode.SPECTATOR
                || target.getY() < target.getWorld().getMinHeight() || target.getY() >= target.getWorld().getMaxHeight()
                || access == null || !access.allows(player, target)) return false;
        if (player.getGameMode() == GameMode.ADVENTURE && ((!target.isReplaceable() && !target.isLiquid())
                || !AdventurePlacement.allows(item, target.getRelative(face.getOppositeFace())))) return false;
        return target.canPlace(physics) && !PlacementVerificationEngine.occupied(target, player);
    }

    private static boolean vanillaTarget(Block target) {
        Material material = target.getType();
        if (ore(material.getKey().getKey()) || material.getHardness() < 0 || material == Material.REINFORCED_DEEPSLATE
                || SudoBlockManager.getInstance().markerBlockId(target) != null || ChunkEngine.inspectLoadedBlock(target) != null) return false;
        if (material.isAir() || target.isLiquid()) return true;
        BlockData data = target.getBlockData();
        return material.isItem() && !(target.getState(false) instanceof TileState)
                && singleCell(data) && !(data instanceof Waterlogged waterlogged && waterlogged.isWaterlogged())
                && (target.isPassable() || material.isSolid() && data.isOccluding());
    }

    private static boolean singleCell(BlockData data) {
        // A bed, door or double-height plant can drop from its other half during a one-cell exchange.
        return !(data instanceof Bed) && (!(data instanceof Bisected) || data instanceof Stairs || data instanceof TrapDoor);
    }

    private static boolean loaded(Block block) {
        return block.getWorld().isChunkLoaded(block.getX() >> 4, block.getZ() >> 4);
    }

    private static BlockLocationKey key(Block block) {
        return new BlockLocationKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
    }

    @Override
    public boolean place(Player player, Block target, Source source, BlockData expectedBefore, BooleanSupplier active) {
        if (!(source instanceof Registered registered)) return false;
        BlockData original = expectedBefore.clone();
        return build(player, target, null, registered, registered.original, registered.physics, registered.face, active,
                () -> canPlace(player, target, source, original));
    }

    @Override
    public boolean place(Player player, Block target, ItemStack incoming, BlockData after, BlockData expectedBefore,
                         BlockFace placementFace, BooleanSupplier active) {
        if (incoming == null || incoming.isEmpty()) return false;
        ItemStack item = incoming.asOne();
        BlockData placement = after.clone();
        BlockData original = expectedBefore.clone();
        return build(player, target, null, null, item, placement, placementFace, active,
                () -> canPlace(player, target, item, placement, original, placementFace));
    }

    @Override
    public boolean exchange(Player player, Block target, Recovery expected, Source incoming, BooleanSupplier active) {
        if (!(expected instanceof Recovered recovery) || !(incoming instanceof Registered registered)) return false;
        return build(player, target, recovery, registered, registered.original, registered.physics, registered.face, active,
                () -> canExchange(player, target, expected, incoming));
    }

    @Override
    public boolean exchange(Player player, Block target, Recovery expected, ItemStack incoming, BlockData after,
                            BlockFace placementFace, BooleanSupplier active) {
        if (!(expected instanceof Recovered recovery) || incoming == null || incoming.isEmpty()) return false;
        ItemStack item = incoming.asOne();
        BlockData placement = after.clone();
        return build(player, target, recovery, null, item, placement, placementFace, active,
                () -> canExchange(player, target, expected, item, placement));
    }

    @Override
    public boolean isReplacing(BlockBreakEvent event) {
        return event instanceof ReplacementBreak;
    }

    private static final class ReplacementBreak extends BlockBreakEvent {
        ReplacementBreak(Block block, Player player) { super(block, player); }
    }

    private boolean build(Player player, Block target, @Nullable Recovered previous, @Nullable Registered registered,
                          ItemStack item, BlockData physics, BlockFace face, BooleanSupplier active, BooleanSupplier valid) {
        Main.serverThread();
        BlockLocationKey location = key(target);
        if (!valid.getAsBoolean() || !inProgress.add(location)) return false;
        Payment payment = new Payment(player, item);
        boolean committed = false;
        try {
            if (!active.getAsBoolean() || !valid.getAsBoolean()) return false;
            if (!target.getType().isAir() && !target.isLiquid()) {
                ReplacementBreak check = new ReplacementBreak(target, player);
                if (!check.callEvent() || !check.isDropItems() || !valid.getAsBoolean()) return false;
                if (previous != null && !allowRecovery(target, player, previous)) return false;
            }

            BlockCanBuildEvent canBuild = new BlockCanBuildEvent(target, player, physics.clone(), true, EquipmentSlot.HAND);
            canBuild.callEvent();
            if (!canBuild.isBuildable() || !valid.getAsBoolean()) return false;
            Block support = target.getRelative(face.getOppositeFace());
            BlockData preview = registered == null ? physics : Main.getBackingBlock().createBlockData();
            // A callback may edit a surviving custom record in place. Its backing block still needs restoring.
            BooleanSupplier restorePreview = () -> loaded(target) && ((ChunkEngine.inspectLoadedBlock(target) != null) == (previous != null));
            if (!GameListener.bukkitAllowsPlacement(target, support, item.clone(), player, EquipmentSlot.HAND, preview,
                    restorePreview)
                    || !valid.getAsBoolean()) return false;

            // Custom placement has additional vetoes and adapter callbacks. Debit only after the last one.
            BooleanSupplier pay = () -> active.getAsBoolean() && valid.getAsBoolean() && payment.take();
            if (registered != null) {
                committed = PlacementManager.getInstance().place(target, registered.definition, player, registered.face,
                        registered.stateId, pay, registered.orientation);
            } else if (previous == null) {
                var original = target.getBlockData();
                if (!pay.getAsBoolean()) return false;
                try {
                    target.setBlockData(physics);
                } catch (RuntimeException failure) {
                    if (target.getBlockData().equals(physics)) target.setBlockData(original, false);
                    throw failure;
                }
                committed = true;
            } else {
                ChunkEngine.Data chunk = ChunkEngine.data(target.getChunk());
                if (!pay.getAsBoolean()) return false;
                var original = previous.view.storedBlock();
                chunk.removeBlock(original.localX(), original.y(), original.localZ());
                try {
                    target.setBlockData(physics);
                    ChunkEngine.changed(target);
                } catch (RuntimeException failure) {
                    chunk.setBlock(original);
                    target.setType(Main.getBackingBlock(), false);
                    throw failure;
                }
                committed = true;
            }

            if (committed && previous != null) {
                BlockEngineEvents.call(new BlockEngineBlockRemovedEvent(target, previous.blockId(), previous.stateId(),
                        BlockEngineBlockRemovedEvent.Reason.PLUGIN_REQUEST, List.of()));
                if (registered == null) BlockIntegrityManager.getInstance().callEvent(BlockEngineModificationEvent.Action.REMOVE_CUSTOM_BLOCK,
                        target, previous.blockId(), previous.stateId(), null, null);
                GravityManager.getInstance().queueCascadeAfterFlush(target);
            }
            return committed;
        } catch (RuntimeException failure) {
            Main.getInstance().getLogger().log(Level.WARNING, "Checked placement failed at " + location, failure);
            return committed;
        } finally {
            inProgress.remove(location);
            if (!committed) payment.restore();
        }
    }

    private static boolean allowRecovery(Block target, Player player, Recovered previous) {
        var manager = BlockDataManager.getInstance();
        var context = manager.context(target, previous.view, player);
        if (context == null || !previous.isCurrent(target)) return false;
        boolean accepted = !BlockEngineEvents.callCancellable(new BlockEngineBlockBreakEvent(target, context, player))
                && previous.isCurrent(target) && context.adapter().onBreak(context);
        if (!previous.isCurrent(target)) return false;
        // An adapter can add state in its callback. It is no longer safe to return a plain block item.
        var old = previous.view.storedBlock();
        byte[] payload = context.adapter().save(context.data());
        if (!old.data().equalsData(context.data()) || payload != null && payload.length != 0) {
            manager.save(target, context, previous.view);
            return false;
        }
        return accepted;
    }

    private static final class Payment {
        private final Player player;
        private final ItemStack item;
        private int slot = -1;

        Payment(Player player, ItemStack item) {
            this.player = player;
            this.item = item;
        }

        boolean take() {
            var inventory = player.getInventory();
            int held = inventory.getHeldItemSlot();
            if (PlacementInventory.consumeOne(inventory, held, item)) {
                slot = held;
            } else {
                for (int i = 0; i < 36; i++) {
                    if (i != held && PlacementInventory.consumeOne(inventory, i, item)) {
                        slot = i;
                        break;
                    }
                }
            }
            return slot >= 0;
        }

        void restore() {
            if (slot < 0) return;
            var inventory = player.getInventory();
            var current = inventory.getItem(slot);
            if (current == null || current.isEmpty()) {
                inventory.setItem(slot, item.asOne());
            } else if (current.isSimilar(item) && current.getAmount() < current.getMaxStackSize()) {
                inventory.setItem(slot, current.asQuantity(current.getAmount() + 1));
            } else {
                for (ItemStack remainder : inventory.addItem(item.asOne()).values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), remainder);
                }
            }
        }
    }

    /** Paper exposes block survival but not the server's spawn-protection predicate on Bukkit's World. */
    private record NativeAccess(Method world, Method player, Method pos, Method mayInteract) {
        static @Nullable NativeAccess load() {
            try {
                Method world = Class.forName("org.bukkit.craftbukkit.CraftWorld").getMethod("getHandle");
                Method player = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle");
                Method pos = Class.forName("org.bukkit.craftbukkit.block.CraftBlock").getMethod("getPosition");
                Method permission = world.getReturnType().getMethod("mayInteract", Class.forName("net.minecraft.world.entity.Entity"), pos.getReturnType());
                return new NativeAccess(world, player, pos, permission);
            } catch (ReflectiveOperationException failure) {
                Main.getInstance().getLogger().log(Level.SEVERE, "Could not bind server placement permission", failure);
                return null;
            }
        }

        boolean allows(Player actor, Block target) {
            try {
                return (boolean) mayInteract.invoke(world.invoke(target.getWorld()), player.invoke(actor), pos.invoke(target));
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Could not check server placement permission", failure);
            }
        }
    }
}
