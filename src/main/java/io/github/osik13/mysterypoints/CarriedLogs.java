package io.github.osik13.mysterypoints;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MarkerEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

public final class CarriedLogs {
    private static final String TAG = "mystery_points_spruce_log";
    private static final String PLACEMENT_TAG = "mystery_points_spruce_log_stack";
    private static final int[] GROUND_OFFSETS = {0, 1, -1, 2, -2, -3, -4, -5};
    private static final Identifier LOAD_ID = Identifier.of("mystery_points", "log_weight");
    private static final EntityAttributeModifier LOAD =
        new EntityAttributeModifier(LOAD_ID, -0.45, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
    private static final EntityAttributeModifier JUMP_LOAD =
        new EntityAttributeModifier(LOAD_ID, -0.30, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);

    void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) ->
            dispatcher.register(CommandManager.literal("mysterypoints")
                .requires(source -> source.hasPermissionLevel(2))
                .then(CommandManager.literal("log")
                    .executes(context -> give(context.getSource().getPlayerOrThrow(), 64))
                    .then(CommandManager.argument("count", IntegerArgumentType.integer(1, 64))
                        .executes(context -> give(context.getSource().getPlayerOrThrow(),
                            IntegerArgumentType.getInteger(context, "count")))))));
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            ActionResult carrying = release(player, hand, hit);
            if (carrying != ActionResult.PASS) {
                return carrying;
            }
            if (player instanceof ServerPlayerEntity owner && !owner.isSpectator()) {
                if (isPlacementLog(owner.getMainHandStack()) || isPlacementLog(owner.getStackInHand(hand))) {
                    return ActionResult.PASS;
                }
                if (hand != Hand.MAIN_HAND) {
                    return ActionResult.PASS;
                }
                MarkerEntity log = marker(owner.getEntityWorld(), hit.getBlockPos());
                if (log != null) {
                    take(owner, log, hit.getBlockPos());
                    return ActionResult.SUCCESS;
                }
            }
            return ActionResult.PASS;
        });
        UseItemCallback.EVENT.register((player, world, hand) -> release(player, hand, null));
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> release(player, hand, null));
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) ->
            player.isCreative() || !(world instanceof ServerWorld server) || marker(server, pos) == null);
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (state.isOf(Blocks.SPRUCE_LOG) && world instanceof ServerWorld server) {
                MarkerEntity marker = markerAt(server, pos);
                if (marker != null) {
                    marker.discard();
                }
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server ->
            server.getPlayerManager().getPlayerList().forEach(CarriedLogs::updateWeight));
    }

    public static boolean isLog(ItemStack stack) {
        return hasTag(stack, TAG);
    }

    public static boolean isPlacementLog(ItemStack stack) {
        return hasTag(stack, PLACEMENT_TAG);
    }

    public static boolean isCarrying(PlayerEntity player) {
        return isLog(player.getMainHandStack()) || isLog(player.getOffHandStack());
    }

    static Vec3d nearestCluster(ServerPlayerEntity player, double radius) {
        var world = player.getEntityWorld();
        List<BlockPos> places = world.getEntitiesByClass(MarkerEntity.class, player.getBoundingBox().expand(radius),
                marker -> marker.getCommandTags().contains(TAG) && player.squaredDistanceTo(marker) <= radius * radius &&
                    world.getBlockState(marker.getBlockPos()).isOf(Blocks.SPRUCE_LOG))
            .stream().map(MarkerEntity::getBlockPos).distinct().sorted(Comparator.comparingLong(BlockPos::asLong)).toList();
        List<BlockPos> best = List.of();
        double nearest = Double.POSITIVE_INFINITY;
        for (BlockPos center : places) {
            List<BlockPos> cluster = new ArrayList<>();
            for (BlockPos candidate : places) {
                if (center.getSquaredDistance(candidate) <= 9) {
                    cluster.add(candidate);
                }
            }
            double distance = player.squaredDistanceTo(Vec3d.ofCenter(center));
            if (cluster.size() > best.size() || cluster.size() == best.size() && distance < nearest) {
                best = cluster;
                nearest = distance;
            }
        }
        if (best.isEmpty()) {
            return null;
        }
        Vec3d sum = Vec3d.ZERO;
        for (BlockPos block : best) {
            sum = sum.add(Vec3d.ofCenter(block));
        }
        return sum.multiply(1.0 / best.size());
    }

    private static boolean hasTag(ItemStack stack, String tag) {
        if (!stack.isOf(Items.SPRUCE_LOG)) {
            return false;
        }
        var data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return data != null && data.copyNbt().getBoolean(tag, false);
    }

    private static int give(ServerPlayerEntity player, int count) {
        player.getInventory().offerOrDrop(placementLogs(count));
        player.sendMessage(Text.literal("Получено особых еловых брёвен: " + count + ". Ставь их как обычные блоки."), false);
        return count;
    }

    private static ItemStack placementLogs(int count) {
        ItemStack logs = new ItemStack(Items.SPRUCE_LOG, count);
        NbtCompound data = new NbtCompound();
        data.putBoolean(PLACEMENT_TAG, true);
        logs.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(data));
        return logs;
    }

    private static void take(ServerPlayerEntity player, MarkerEntity marker, BlockPos pos) {
        ItemStack held = player.getMainHandStack();
        int free = player.getInventory().getEmptySlot();
        if (!held.isEmpty() && free < 0) {
            player.sendMessage(Text.literal("Освободи слот, чтобы взять бревно."), true);
            return;
        }
        ServerWorld world = player.getEntityWorld();
        if (!world.removeBlock(pos, false)) {
            return;
        }
        marker.discard();
        if (!held.isEmpty()) {
            player.getInventory().setStack(free, held);
        }
        ItemStack log = new ItemStack(Items.SPRUCE_LOG);
        NbtCompound data = new NbtCompound();
        data.putBoolean(TAG, true);
        log.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(data));
        log.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Тяжёлое еловое бревно"));
        log.set(DataComponentTypes.MAX_STACK_SIZE, 1);
        player.setStackInHand(Hand.MAIN_HAND, log);
        updateWeight(player);
        world.playSound(null, pos, SoundEvents.BLOCK_WOOD_HIT, SoundCategory.BLOCKS, 0.8F, 0.8F);
    }

    private static ActionResult release(PlayerEntity player, Hand hand, BlockHitResult hit) {
        if (player.isSpectator() || !isLog(player.getStackInHand(hand))) {
            return ActionResult.PASS;
        }
        if (player instanceof ServerPlayerEntity owner) {
            ServerWorld world = owner.getEntityWorld();
            if (hit != null) {
                var context = new ItemPlacementContext(owner, hand, placementLogs(1), hit);
                if (((BlockItem) Items.SPRUCE_LOG).place(context).isAccepted()) {
                    finishRelease(owner, hand);
                } else {
                    owner.sendMessage(Text.literal("Здесь нельзя поставить бревно."), true);
                }
                return ActionResult.SUCCESS;
            }
            BlockPos pos = findGround(world, owner);
            if (pos != null && place(world, pos)) {
                finishRelease(owner, hand);
                world.playSound(null, pos, SoundEvents.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 1.0F, 0.7F);
            } else {
                owner.sendMessage(Text.literal("Перед тобой нет места, чтобы сбросить бревно."), true);
            }
        }
        return ActionResult.SUCCESS;
    }

    private static void finishRelease(ServerPlayerEntity player, Hand hand) {
        player.setStackInHand(hand, ItemStack.EMPTY);
        updateWeight(player);
    }

    private static BlockPos findGround(ServerWorld world, PlayerEntity player) {
        Vec3d direction = Vec3d.fromPolar(0, player.getYaw());
        Vec3d origin = player.getEntityPos();
        BlockPos front = BlockPos.ofFloored(origin.add(direction.multiply(1.7)));
        for (BlockPos column : BlockPos.iterateOutwards(front, 2, 0, 2)) {
            if (Vec3d.ofCenter(column).subtract(origin).dotProduct(direction) < 0.65) {
                continue;
            }
            for (int offset : GROUND_OFFSETS) {
                BlockPos pos = column.up(offset);
                BlockPos below = pos.down();
                if (canPlace(world, player, pos) && !world.getBlockState(below).getCollisionShape(world, below).isEmpty()) {
                    return pos;
                }
            }
        }
        return null;
    }

    private static boolean canPlace(ServerWorld world, PlayerEntity player, BlockPos pos) {
        Box box = new Box(pos);
        return !world.isOutOfHeightLimit(pos) && world.getWorldBorder().contains(pos) && world.isAir(pos) &&
            !box.intersects(player.getBoundingBox()) && world.isSpaceEmpty(player, box);
    }

    private static boolean place(ServerWorld world, BlockPos pos) {
        if (!world.setBlockState(pos, Blocks.SPRUCE_LOG.getDefaultState())) {
            return false;
        }
        if (markPlaced(world, pos)) {
            return true;
        }
        world.removeBlock(pos, false);
        return false;
    }

    public static boolean markPlaced(ServerWorld world, BlockPos pos) {
        if (markerAt(world, pos) != null) {
            return true;
        }
        MarkerEntity marker = EntityType.MARKER.create(world, SpawnReason.COMMAND);
        if (marker == null) {
            return false;
        }
        marker.setPosition(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        marker.addCommandTag(TAG);
        return world.spawnEntity(marker);
    }

    private static MarkerEntity marker(ServerWorld world, BlockPos pos) {
        return world.getBlockState(pos).isOf(Blocks.SPRUCE_LOG) ? markerAt(world, pos) : null;
    }

    private static MarkerEntity markerAt(ServerWorld world, BlockPos pos) {
        var matches = world.getEntitiesByClass(MarkerEntity.class, new Box(pos),
            entity -> entity.getCommandTags().contains(TAG));
        return matches.isEmpty() ? null : matches.getFirst();
    }

    private static void updateWeight(ServerPlayerEntity player) {
        boolean carrying = !player.isSpectator() && isCarrying(player);
        applyLoad(player.getAttributeInstance(EntityAttributes.MOVEMENT_SPEED), LOAD, carrying);
        applyLoad(player.getAttributeInstance(EntityAttributes.JUMP_STRENGTH), JUMP_LOAD, carrying);
        if (carrying && player.isSprinting()) {
            player.setSprinting(false);
        }
    }

    private static void applyLoad(net.minecraft.entity.attribute.EntityAttributeInstance attribute,
                                  EntityAttributeModifier penalty, boolean carrying) {
        if (attribute != null && carrying != attribute.hasModifier(LOAD_ID)) {
            if (carrying) {
                attribute.addTemporaryModifier(penalty);
            } else {
                attribute.removeModifier(LOAD_ID);
            }
        }
    }
}
