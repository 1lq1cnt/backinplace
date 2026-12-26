package com.oleg.backinplace.mixin;

import com.oleg.backinplace.SlotMemoryData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Priority 500 captures the inventory before grave mods intercept or cancel drops.
@Mixin(value = Player.class, priority = 500)
public abstract class PlayerDropEquipmentMixin {
	@Inject(method = "dropEquipment", at = @At("HEAD"))
	private void backinplace$captureBeforeDrop(ServerLevel level, CallbackInfo ci) {
		SlotMemoryData.capture((Player) (Object) this, level);
	}
}
