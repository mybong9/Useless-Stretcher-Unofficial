package com.sorrowmist.useless.stretcher.content.capsule;

import com.sorrowmist.useless.stretcher.content.item.DimensionCapsuleItem;
import com.sorrowmist.useless.stretcher.init.StretcherPhaseComponents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.PlayerRespawnLogic;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

/** Places validated templates in a per-player area and preserves a return point. */
public final class DimensionCapsuleService {
    private static final String RETURN_DIM = "useless_stretcher_capsule_return_dim";
    private static final String RETURN_RECOVERY = "useless_stretcher_capsule_return_failed";
    private static final String RETURN_X = "useless_stretcher_capsule_return_x";
    private static final String RETURN_Y = "useless_stretcher_capsule_return_y";
    private static final String RETURN_Z = "useless_stretcher_capsule_return_z";
    private static final String RETURN_YAW = "useless_stretcher_capsule_return_yaw";
    private static final String RETURN_PITCH = "useless_stretcher_capsule_return_pitch";
    /** Four million blocks is large enough for mod megastructures while remaining a finite input bound. */
    private static final long MAX_BLOCKS = 4_000_000L;
    /** Entity NBT is retained for loot, mobs and block entities, but cannot create an unbounded spawn burst. */
    private static final int MAX_ENTITIES = 32_768;

    private DimensionCapsuleService() { }

    public static void enter(ServerPlayer player, net.minecraft.world.item.ItemStack stack) {
        if (!DimensionCapsuleItem.is(stack)) return;
        if (hasReturnPoint(player)) returnToOwner(player);
        else com.sorrowmist.useless.stretcher.network.Port160Network.sendDimensionCapsuleCatalog(player, stack == player.getOffhandItem());
    }

    private static void enterLegacy(ServerPlayer player, net.minecraft.world.item.ItemStack stack) {
        if (hasReturnPoint(player)) {
            returnToOwner(player);
            return;
        }
        String raw = com.sorrowmist.uselesscore.api.component.CoreItemComponents.get(stack, StretcherPhaseComponents.CAPSULE_STRUCTURE.get());
        DimensionCapsuleCatalog.Entry entry = DimensionCapsuleCatalog.find(player, raw);
        if (entry == null) {
            player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.select_first"), true);
            return;
        }
        ServerLevel target = targetLevel(player, entry.dimensionHint());
        if (target == null) {
            player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.dimension_missing",
                    entry.dimensionHint()), true);
            return;
        }
        StructureTemplate template = target.getStructureManager().get(entry.id()).orElse(null);
        if (template == null) {
            player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.not_found"), true);
            return;
        }
        var size = template.getSize();
        long volume = (long) size.getX() * size.getY() * size.getZ();
        CompoundTag serialized = template.save(new CompoundTag());
        long blockEntries = serialized.getList("blocks", Tag.TAG_COMPOUND).size();
        int entityEntries = serialized.getList("entities", Tag.TAG_COMPOUND).size();
        if (size.getX() <= 0 || size.getY() <= 0 || size.getZ() <= 0 || volume > MAX_BLOCKS
                || blockEntries > MAX_BLOCKS || entityEntries > MAX_ENTITIES
                || size.getX() > DimensionCapsuleCatalog.MAX_AXIS
                || size.getY() > DimensionCapsuleCatalog.MAX_AXIS
                || size.getZ() > DimensionCapsuleCatalog.MAX_AXIS
                || size.getY() + 4 > target.getHeight()) {
            player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.too_large",
                    MAX_BLOCKS), true);
            return;
        }
        int facing = com.sorrowmist.uselesscore.api.component.CoreItemComponents.getOrDefault(stack, StretcherPhaseComponents.CAPSULE_ROTATION.get(), 0) & 3;
        String roomKey = player.getUUID() + "|" + entry.id() + "|" + entry.dimensionHint() + "|" + facing;
        DimensionCapsuleData data = DimensionCapsuleData.get(player.getServer());
        DimensionCapsuleData.Room room = data.room(roomKey);
        if (room == null) {
            player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.failed"), true);
            return;
        }
        int y = Math.max(target.getMinBuildHeight() + 2,
                Math.min(64, target.getMaxBuildHeight() - size.getY() - 2));
        BlockPos origin = room.origin(y);
        Rotation rotation = rotation(facing);
        StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(rotation)
                .setIgnoreEntities(false).setFinalizeEntities(true).setKnownShape(false);
        var bounds = template.getBoundingBox(settings, origin);
        BlockPos entrance = new BlockPos(bounds.minX() + (bounds.maxX() - bounds.minX()) / 2,
                origin.getY() + 1, bounds.maxZ() + 3);
        if (!room.placed()) {
            if (DimensionCapsulePlacement.busyForPlayer(player.getUUID())) {
                player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.generating"), true);
                return;
            }
            boolean queued = DimensionCapsulePlacement.enqueue(roomKey, target, template, origin, settings,
                    room.started(), success -> {
                if (!success) {
                    player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.failed"), true);
                    return;
                }
                data.markPlaced(roomKey);
                if (player.isRemoved() || !player.isAlive() || hasReturnPoint(player)) return;
                if (!enterAt(player, target, entrance, player.getYRot(), player.getXRot())) return;
                player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.entered",
                        entry.id().toString(), entry.dimensionHint()), true);
                    });
            if (!queued) {
                player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.queue_full"), true);
                return;
            }
            data.markStarted(roomKey);
            player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.generating"), true);
            return;
        }

        if (!enterAt(player, target, entrance, player.getYRot(), player.getXRot())) return;
        player.displayClientMessage(Component.translatable("msg.useless_stretcher.dimension_capsule.entered",
                entry.id().toString(), entry.dimensionHint()), true);
    }

    private static void saveReturnPoint(ServerPlayer player) {
        player.getPersistentData().remove(RETURN_RECOVERY);
        player.getPersistentData().putString(RETURN_DIM, player.level().dimension().location().toString());
        player.getPersistentData().putDouble(RETURN_X, player.getX());
        player.getPersistentData().putDouble(RETURN_Y, player.getY());
        player.getPersistentData().putDouble(RETURN_Z, player.getZ());
        player.getPersistentData().putFloat(RETURN_YAW, player.getYRot());
        player.getPersistentData().putFloat(RETURN_PITCH, player.getXRot());
    }

    public static void enterAt(ServerPlayer player, ServerLevel target, BlockPos entrance, float yaw) {
        enterAt(player, target, entrance, yaw, 0);
    }

    private static boolean enterAt(ServerPlayer player, ServerLevel target, BlockPos entrance, float yaw, float pitch) {
        if (hasReturnPoint(player)) return false;
        entrance = prepareEntrance(player, target, entrance);
        if (entrance == null) {
            player.displayClientMessage(Component.translatable(
                    "msg.useless_stretcher.dimension_capsule.entrance_blocked"), true);
            return false;
        }
        saveReturnPoint(player);
        boolean arrived = false;
        try {
            double x = entrance.getX() + 0.5D;
            double z = entrance.getZ() + 0.5D;
            player.teleportTo(target, x, entrance.getY(), z, yaw, pitch);
            arrived = player.serverLevel() == target && player.distanceToSqr(x, entrance.getY(), z) <= 4;
            return arrived;
        } finally {
            if (!arrived) clearReturnPoint(player);
        }
    }

    /** Only an untouched void footprint may be initialized. Never cut a path through a build. */
    private static BlockPos prepareEntrance(ServerPlayer player, ServerLevel level, BlockPos center) {
        boolean empty = true;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-1, -1, -1), center.offset(1, 2, 1))) {
            if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) return null;
            if (!level.isEmptyBlock(pos) || level.getBlockEntity(pos) != null) empty = false;
        }
        if (empty) {
            for (BlockPos floor : BlockPos.betweenClosed(center.offset(-1, -1, -1), center.offset(1, -1, 1))) {
                if (level.isEmptyBlock(floor) && level.getBlockEntity(floor) == null)
                    level.setBlock(floor.immutable(), Blocks.OBSIDIAN.defaultBlockState(), 2);
            }
        }
        // Prefer the selected side's center, then an unoccupied part of the same platform.
        if (safeLanding(player, level, center)) return center;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-1, 0, -1), center.offset(1, 0, 1))) {
            if (safeLanding(player, level, pos)) return pos.immutable();
        }
        return null;
    }

    private static boolean safeLanding(ServerPlayer player, ServerLevel level, BlockPos pos) {
        if (pos == null || !level.isInWorldBounds(pos.below()) || !level.isInWorldBounds(pos.above())
                || !level.getWorldBorder().isWithinBounds(pos)) return false;
        BlockPos floor = pos.below();
        var support = level.getBlockState(floor);
        return support.isFaceSturdy(level, floor, Direction.UP) && !support.is(Blocks.MAGMA_BLOCK)
                && support.getFluidState().isEmpty() && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.above())
                && level.noCollision(player, player.getDimensions(Pose.STANDING).makeBoundingBox(
                        pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D));
    }

    public static boolean hasReturnPoint(ServerPlayer player) {
        return !player.getPersistentData().getString(RETURN_DIM).isEmpty();
    }

    private static ServerLevel targetLevel(ServerPlayer player, String hint) {
        ResourceLocation id;
        try { id = new ResourceLocation(hint); } catch (Exception ignored) { return null; }
        ResourceKey<Level> key = ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, id);
        return player.getServer().getLevel(key);
    }

    private static Rotation rotation(int value) {
        return switch (value & 3) {
            case 1 -> Rotation.CLOCKWISE_90;
            case 2 -> Rotation.CLOCKWISE_180;
            case 3 -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    private static void returnToOwner(ServerPlayer player) {
        CompoundTag data = player.getPersistentData();
        // A failed return remains retryable. Only a second, explicit sneak-use opts into recovery.
        if (data.getBoolean(RETURN_RECOVERY) && player.isShiftKeyDown()) {
            ServerLevel home = player.serverLevel().getServer().overworld();
            BlockPos spawn = home.getSharedSpawnPos();
            if (!safeLanding(player, home, spawn))
                spawn = PlayerRespawnLogic.getSpawnPosInChunk(home, new ChunkPos(spawn));
            if (safeLanding(player, home, spawn) && returnTo(player, home,
                    spawn.getX() + 0.5D, spawn.getY(), spawn.getZ() + 0.5D, home.getSharedSpawnAngle(), 0)) return;
            player.displayClientMessage(Component.translatable(
                    "msg.useless_stretcher.dimension_capsule.recovery_failed"), true);
            return;
        }
        ServerLevel target = targetLevel(player, data.getString(RETURN_DIM));
        if (target != null && data.contains(RETURN_X, Tag.TAG_ANY_NUMERIC)
                && data.contains(RETURN_Y, Tag.TAG_ANY_NUMERIC) && data.contains(RETURN_Z, Tag.TAG_ANY_NUMERIC)
                && returnTo(player, target, data.getDouble(RETURN_X), data.getDouble(RETURN_Y),
                        data.getDouble(RETURN_Z), data.getFloat(RETURN_YAW), data.getFloat(RETURN_PITCH))) return;
        data.putBoolean(RETURN_RECOVERY, true);
        player.displayClientMessage(Component.translatable(
                "msg.useless_stretcher.dimension_capsule.return_failed"), true);
    }

    private static boolean returnTo(ServerPlayer player, ServerLevel target, double x, double y, double z,
                                    float yaw, float pitch) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)) return false;
        BlockPos pos = BlockPos.containing(x, y, z);
        if (!target.isInWorldBounds(pos) || !target.getWorldBorder().isWithinBounds(pos)) return false;
        player.teleportTo(target, x, y, z, yaw, pitch);
        if (player.serverLevel() != target || player.distanceToSqr(x, y, z) >= 4) return false;
        clearReturnPoint(player);
        return true;
    }

    private static void clearReturnPoint(ServerPlayer player) {
        player.getPersistentData().remove(RETURN_RECOVERY);
        player.getPersistentData().remove(RETURN_DIM);
        player.getPersistentData().remove(RETURN_X);
        player.getPersistentData().remove(RETURN_Y);
        player.getPersistentData().remove(RETURN_Z);
        player.getPersistentData().remove(RETURN_YAW);
        player.getPersistentData().remove(RETURN_PITCH);
    }
}
