package io.github.osik13.mysterypoints;

import java.util.function.Consumer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;

final class PointsRod {
    private static final String MARKER = "mystery_points_rod";
    private static final String NAME = "Вихревой стержень";

    static void register(Consumer<ServerPlayerEntity> use) {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) ->
            dispatcher.register(CommandManager.literal("mysterypoints")
                .requires(source -> source.hasPermissionLevel(2))
                .then(CommandManager.literal("rod")
                    .executes(context -> give(context.getSource().getPlayerOrThrow()))
                    .then(CommandManager.argument("player", EntityArgumentType.player())
                        .executes(context -> give(EntityArgumentType.getPlayer(context, "player")))))));

        UseItemCallback.EVENT.register((player, world, hand) -> interact(player, hand, use));
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> interact(player, hand, use));
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> interact(player, hand, use));
    }

    private static int give(ServerPlayerEntity player) {
        ItemStack rod = new ItemStack(Items.BREEZE_ROD);
        NbtCompound data = new NbtCompound();
        data.putBoolean(MARKER, true);
        rod.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(data));
        rod.set(DataComponentTypes.CUSTOM_NAME, Text.literal(NAME));
        rod.set(DataComponentTypes.MAX_STACK_SIZE, 1);
        player.getInventory().offerOrDrop(rod);
        player.sendMessage(Text.literal("Вихревой стержень получен. Выбери получателя на сайте."), false);
        return 1;
    }

    private static ActionResult interact(PlayerEntity player, Hand hand, Consumer<ServerPlayerEntity> use) {
        ItemStack stack = player.getStackInHand(hand);
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (player.isSpectator() || !stack.isOf(Items.BREEZE_ROD) || data == null ||
            !data.copyNbt().getBoolean(MARKER, false)) {
            return ActionResult.PASS;
        }
        if (player instanceof ServerPlayerEntity serverPlayer) {
            use.accept(serverPlayer);
        }
        return ActionResult.SUCCESS;
    }
}
