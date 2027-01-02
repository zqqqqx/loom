package loom.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import loom.client.Sight;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FirstPersonHandsAndItemsRenderer.class)
abstract class HandMixin {
	@Inject(method = "submitArmWithItem", at = @At("HEAD"))
	private void loom$lower(CallbackInfo ci, @Local(argsOnly = true) ItemStack stack, @Local(argsOnly = true) PoseStack pose) {
		pose.pushPose();
		pose.translate(0, Sight.shield(stack), 0);
	}
	@Inject(method = "submitArmWithItem", at = @At("RETURN"))
	private void loom$back(CallbackInfo ci, @Local(argsOnly = true) PoseStack pose) {
		pose.popPose();
	}
}
