package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import loom.client.pvp.Tiers;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityRenderer.class)
abstract class NameTextMixin {
	@ModifyReturnValue(method = "getNameTag", at = @At("RETURN"))
	private Component loom$tier(Component name, @Local(argsOnly = true) Entity entity) {
		return name != null && entity instanceof Player ? Tiers.name(entity.getUUID(), name) : name;
	}
}
