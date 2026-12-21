package io.github.osik13.mysterypoints;

import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;

record InventoryView(float health, float maxHealth, float absorption, int food,
                     List<Slot> equipment, List<Slot> backpack, List<Slot> hotbar) {
    record Slot(String item, String name, int count) {
        static Slot from(ItemStack stack) {
            return stack.isEmpty() ? null : new Slot(Registries.ITEM.getId(stack.getItem()).toString(),
                stack.getName().getString(), stack.getCount());
        }
    }

    static InventoryView from(ServerPlayerEntity player) {
        List<Slot> equipment = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.OFFHAND).stream()
            .map(player::getEquippedStack).map(Slot::from).toList();
        var inventory = player.getInventory();
        return new InventoryView(player.getHealth(), player.getMaxHealth(), player.getAbsorptionAmount(),
            player.getHungerManager().getFoodLevel(), equipment,
            IntStream.range(9, 36).mapToObj(inventory::getStack).map(Slot::from).toList(),
            IntStream.range(0, 9).mapToObj(inventory::getStack).map(Slot::from).toList());
    }
}
