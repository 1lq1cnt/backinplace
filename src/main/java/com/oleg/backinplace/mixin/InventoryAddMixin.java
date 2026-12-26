package com.oleg.backinplace.mixin;

import com.oleg.backinplace.SlotMemoryData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Inventory.class)
public abstract class InventoryAddMixin {
	@Shadow
	@Final
	public Player player;

	@Shadow
	public abstract boolean add(int slot, ItemStack itemStack);

	@Unique
	private boolean backinplace$restoring;

	@Inject(method = "add(ILnet/minecraft/world/item/ItemStack;)Z", at = @At("HEAD"), cancellable = true)
	private void backinplace$restoreRememberedSlot(int slot, ItemStack itemStack, CallbackInfoReturnable<Boolean> cir) {
		if (slot != Inventory.NOT_FOUND_INDEX || itemStack.isEmpty() || this.backinplace$restoring || this.player.isDeadOrDying()) {
			return;
		}
		if (!(this.player.level() instanceof ServerLevel serverLevel)) {
			return;
		}

		this.backinplace$restoring = true;
		try {
			if (SlotMemoryData.tryRestore((Inventory) (Object) this, serverLevel, itemStack)) {
				if (!itemStack.isEmpty()) {
					this.add(Inventory.NOT_FOUND_INDEX, itemStack);
				}
				cir.setReturnValue(true);
			}
		} finally {
			this.backinplace$restoring = false;
		}
	}
}
