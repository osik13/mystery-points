package io.github.osik13.mysterypoints.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.osik13.mysterypoints.CarriedLogs;
import net.minecraft.block.Blocks;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ActionResult;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(BlockItem.class)
abstract class PlacementLogMixin {
    @WrapMethod(method = "place(Lnet/minecraft/item/ItemPlacementContext;)Lnet/minecraft/util/ActionResult;")
    private ActionResult markSpecialLog(ItemPlacementContext context, Operation<ActionResult> original) {
        boolean special = CarriedLogs.isPlacementLog(context.getStack());
        var pos = context.getBlockPos();
        ActionResult result = original.call(context);
        if (special && result.isAccepted() && context.getWorld() instanceof ServerWorld world &&
            world.getBlockState(pos).isOf(Blocks.SPRUCE_LOG)) {
            CarriedLogs.markPlaced(world, pos);
        }
        return result;
    }
}
