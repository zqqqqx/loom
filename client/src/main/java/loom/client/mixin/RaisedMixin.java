package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import loom.client.pvp.Shields;
import net.minecraft.client.renderer.item.properties.conditional.IsUsingItem;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(IsUsingItem.class)
abstract class RaisedMixin {
	/** After a hit the shield is a new one with less durability, which the game takes for another that nobody uses. */
	@ModifyReturnValue(method = "get", at = @At("RETURN"))
	private boolean loom$raised(boolean usual, @Local(argsOnly = true) ItemStack stack, @Local(argsOnly = true) LivingEntity owner) {
		if (owner == null) return usual || Shields.picture;
		if (!Shields.active() || !(owner instanceof Player) || !Shields.blocks(stack) || stack != owner.getItemInHand(owner.getUsedItemHand())) return usual;
		return Shields.shown(owner);
	}
}
