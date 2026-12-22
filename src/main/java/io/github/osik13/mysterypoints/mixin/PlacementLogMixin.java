package io.github.osik13.mysterypoints.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.osik13.mysterypoints.CarriedLogs;
import io.github.osik13.mysterypoints.TurtleDestination;
import net.minecraft.block.Blocks;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ActionResult;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(BlockItem.class)
abstract class PlacementLogMixin {
    @WrapMethod(method = "place(Lnet/minecraft/item/ItemPlacementContext;)Lnet/minecraft/util/ActionResult;")
    private ActionResult markPlacement(ItemPlacementContext context, Operation<ActionResult> original) {
        boolean log = CarriedLogs.isPlacementLog(context.getStack());
        boolean structureVoid = context.getStack().isOf(Items.STRUCTURE_VOID);
        boolean destination = structureVoid && TurtleDestination.isDestination(context.getStack());
        var pos = context.getBlockPos();
        ActionResult result = original.call(context);
        if (result.isAccepted() && context.getWorld() instanceof ServerWorld world) {
            if (log && world.getBlockState(pos).isOf(Blocks.SPRUCE_LOG)) {
                CarriedLogs.markPlaced(world, pos);
            } else if (structureVoid && world.getBlockState(pos).isOf(Blocks.STRUCTURE_VOID)) {
                TurtleDestination.onPlaced(world, pos, destination);
            }
        }
        return result;
    }
}
