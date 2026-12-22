package io.github.osik13.mysterypoints;

import java.util.Comparator;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MarkerEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

public final class TurtleDestination {
    private static final String TAG = "mystery_points_turtle_destination";
    private static final int RADIUS = 64;

    static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) ->
            dispatcher.register(CommandManager.literal("mysterypoints")
                .requires(source -> source.hasPermissionLevel(2))
                .then(CommandManager.literal("destination")
                    .executes(context -> give(context.getSource().getPlayerOrThrow())))));
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (world instanceof ServerWorld server && state.isOf(Blocks.STRUCTURE_VOID)) {
                removeMarker(server, pos);
            }
        });
    }

    private static int give(ServerPlayerEntity player) {
        ItemStack stack = new ItemStack(Items.STRUCTURE_VOID);
        NbtCompound data = new NbtCompound();
        data.putBoolean(TAG, true);
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(data));
        stack.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Ориентир черепахи"));
        player.getInventory().offerOrDrop(stack);
        player.sendMessage(Text.literal("Ориентир черепахи выдан. Поставь его туда, куда нужно перенести брёвна."), false);
        return 1;
    }

    public static boolean isDestination(ItemStack stack) {
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return stack.isOf(Items.STRUCTURE_VOID) && data != null && data.copyNbt().getBoolean(TAG, false);
    }

    public static void onPlaced(ServerWorld world, BlockPos pos, boolean destination) {
        removeMarker(world, pos);
        if (destination) {
            MarkerEntity marker = EntityType.MARKER.create(world, SpawnReason.COMMAND);
            if (marker != null) {
                marker.setPosition(Vec3d.ofCenter(pos));
                marker.addCommandTag(TAG);
                world.spawnEntity(marker);
            }
        }
    }

    private static void removeMarker(ServerWorld world, BlockPos pos) {
        world.getEntitiesByClass(MarkerEntity.class, new Box(pos), marker -> marker.getCommandTags().contains(TAG))
            .forEach(MarkerEntity::discard);
    }

    static Vec3d nearest(ServerPlayerEntity player) {
        var world = player.getEntityWorld();
        return world.getEntitiesByClass(MarkerEntity.class, player.getBoundingBox().expand(RADIUS),
                marker -> marker.getCommandTags().contains(TAG) && player.squaredDistanceTo(marker) <= RADIUS * RADIUS &&
                    world.getBlockState(marker.getBlockPos()).isOf(Blocks.STRUCTURE_VOID))
            .stream().min(Comparator.comparingDouble(player::squaredDistanceTo))
            .map(marker -> Vec3d.ofCenter(marker.getBlockPos())).orElse(null);
    }
}
