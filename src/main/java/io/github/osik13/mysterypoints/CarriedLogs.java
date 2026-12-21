package io.github.osik13.mysterypoints;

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
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

public final class CarriedLogs {
    private static final String TAG = "mystery_points_spruce_log";
    private static final int[] GROUND_OFFSETS = {0, 1, -1, 2, -2, -3, -4, -5};
    private static final Identifier LOAD_ID = Identifier.of("mystery_points", "log_weight");
    private static final EntityAttributeModifier LOAD =
        new EntityAttributeModifier(LOAD_ID, -0.22, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);

    void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) ->
            dispatcher.register(CommandManager.literal("mysterypoints")
                .requires(source -> source.hasPermissionLevel(2))
                .then(CommandManager.literal("log")
                    .executes(context -> spawn(context.getSource().getPlayerOrThrow())))));
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            ActionResult carrying = release(player, hand);
            if (carrying != ActionResult.PASS) {
                return carrying;
            }
            if (hand == Hand.MAIN_HAND && player instanceof ServerPlayerEntity owner && !owner.isSpectator()) {
                MarkerEntity log = marker(owner.getEntityWorld(), hit.getBlockPos());
                if (log != null) {
                    take(owner, log, hit.getBlockPos());
                    return ActionResult.SUCCESS;
                }
            }
            return ActionResult.PASS;
        });
        UseItemCallback.EVENT.register((player, world, hand) -> release(player, hand));
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> release(player, hand));
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) ->
            !(world instanceof ServerWorld server) || marker(server, pos) == null);
        ServerTickEvents.END_SERVER_TICK.register(server ->
            server.getPlayerManager().getPlayerList().forEach(CarriedLogs::updateWeight));
    }

    public static boolean isLog(ItemStack stack) {
        if (!stack.isOf(Items.SPRUCE_LOG)) {
            return false;
        }
        var data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return data != null && data.copyNbt().getBoolean(TAG, false);
    }

    private static int spawn(ServerPlayerEntity player) {
        ServerWorld world = player.getEntityWorld();
        HitResult hit = player.raycast(5.0, 1.0F, false);
        BlockPos target = hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
            ? block.getBlockPos().offset(block.getSide()) : null;
        if (target == null || !canPlace(world, player, target)) {
            target = findGround(world, player);
        }
        if (target == null || !place(world, target)) {
            player.sendMessage(Text.literal("Впереди нет свободной клетки для бревна. Отойди от стены или наведи прицел на открытую землю."), true);
            return 0;
        }
        player.sendMessage(Text.literal("Особое еловое бревно поставлено. Возьми его правой кнопкой."), false);
        return 1;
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

    private static ActionResult release(PlayerEntity player, Hand hand) {
        if (player.isSpectator() || !isLog(player.getStackInHand(hand))) {
            return ActionResult.PASS;
        }
        if (player instanceof ServerPlayerEntity owner) {
            ServerWorld world = owner.getEntityWorld();
            BlockPos pos = findGround(world, owner);
            if (pos != null && place(world, pos)) {
                owner.setStackInHand(hand, ItemStack.EMPTY);
                updateWeight(owner);
                world.playSound(null, pos, SoundEvents.BLOCK_WOOD_PLACE, SoundCategory.BLOCKS, 1.0F, 0.7F);
            } else {
                owner.sendMessage(Text.literal("Перед тобой нет места, чтобы сбросить бревно."), true);
            }
        }
        return ActionResult.SUCCESS;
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
        MarkerEntity marker = EntityType.MARKER.create(world, SpawnReason.COMMAND);
        if (marker == null || !world.setBlockState(pos, Blocks.SPRUCE_LOG.getDefaultState())) {
            return false;
        }
        marker.setPosition(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        marker.addCommandTag(TAG);
        if (world.spawnEntity(marker)) {
            return true;
        }
        world.removeBlock(pos, false);
        return false;
    }

    private static MarkerEntity marker(ServerWorld world, BlockPos pos) {
        if (!world.getBlockState(pos).isOf(Blocks.SPRUCE_LOG)) {
            return null;
        }
        var matches = world.getEntitiesByClass(MarkerEntity.class, new Box(pos),
            entity -> entity.getCommandTags().contains(TAG));
        return matches.isEmpty() ? null : matches.getFirst();
    }

    private static void updateWeight(ServerPlayerEntity player) {
        var speed = player.getAttributeInstance(EntityAttributes.MOVEMENT_SPEED);
        if (speed == null) {
            return;
        }
        boolean carrying = !player.isSpectator() && (isLog(player.getMainHandStack()) || isLog(player.getOffHandStack()));
        if (carrying && !speed.hasModifier(LOAD_ID)) {
            speed.addTemporaryModifier(LOAD);
        } else if (!carrying && speed.hasModifier(LOAD_ID)) {
            speed.removeModifier(LOAD_ID);
        }
    }
}
