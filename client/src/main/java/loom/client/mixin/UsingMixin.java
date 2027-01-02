package loom.client.mixin;

import loom.client.pvp.Shields;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class UsingMixin {
	@Shadow protected ItemStack useItem;
	@Shadow protected int useItemRemaining;
	/** Ticks since the server said that the hand is used. */
	@Unique private int loom$since;

	/** The game would give up here if the shield came later than the news that it is used, and never look again. */
	@Inject(method = "updatingUsingItem", at = @At("HEAD"))
	private void loom$shield(CallbackInfo ci) {
		if (!Shields.active() || !((Object) this instanceof RemotePlayer player)) return;
		if (!player.isUsingItem()) {
			loom$since = 0;
			return;
		}
		ItemStack held = player.getItemInHand(player.getUsedItemHand());
		if (Shields.raised(player) && !ItemStack.isSameItem(held, useItem)) {
			useItem = held;
			useItemRemaining = held.getUseDuration(player) - loom$since;
		}
		loom$since++;
	}
}
