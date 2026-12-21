package io.github.osik13.mysterypoints.mixin;

import io.github.osik13.mysterypoints.CarriedLogs;
import net.minecraft.network.packet.c2s.play.ClickSlotC2SPacket;
import net.minecraft.network.packet.c2s.play.CreativeInventoryActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PickItemFromBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.PickItemFromEntityC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.network.packet.s2c.play.UpdateSelectedSlotS2CPacket;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayNetworkHandler.class)
abstract class CarryPacketsMixin {
    private static final String MAIN_THREAD =
        "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/server/world/ServerWorld;)V";
    @Shadow public ServerPlayerEntity player;

    @Inject(method = "onUpdateSelectedSlot", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void lockHotbar(UpdateSelectedSlotC2SPacket packet, CallbackInfo callback) {
        if (locked()) {
            player.networkHandler.sendPacket(new UpdateSelectedSlotS2CPacket(player.getInventory().getSelectedSlot()));
            callback.cancel();
        }
    }

    @Inject(method = "onPlayerAction", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void lockDrop(PlayerActionC2SPacket packet, CallbackInfo callback) {
        switch (packet.getAction()) {
            case DROP_ITEM, DROP_ALL_ITEMS, SWAP_ITEM_WITH_OFFHAND -> keepInventory(callback);
            default -> { }
        }
    }

    @Inject(method = "onClickSlot", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void lockInventory(ClickSlotC2SPacket packet, CallbackInfo callback) {
        keepInventory(callback);
    }

    @Inject(method = "onCreativeInventoryAction", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void lockCreative(CreativeInventoryActionC2SPacket packet, CallbackInfo callback) {
        keepInventory(callback);
    }

    @Inject(method = "onPickItemFromBlock", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void lockBlockPick(PickItemFromBlockC2SPacket packet, CallbackInfo callback) {
        keepInventory(callback);
    }

    @Inject(method = "onPickItemFromEntity", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void lockEntityPick(PickItemFromEntityC2SPacket packet, CallbackInfo callback) {
        keepInventory(callback);
    }

    private boolean locked() {
        return CarriedLogs.isCarrying(player);
    }

    private void keepInventory(CallbackInfo callback) {
        if (locked()) {
            player.currentScreenHandler.syncState();
            callback.cancel();
        }
    }
}
