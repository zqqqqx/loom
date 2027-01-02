package loom.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import loom.client.Sight;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ScreenEffectRenderer.class)
abstract class FireMixin {
	@Inject(method = "submitFire", at = @At("HEAD"))
	private static void loom$lower(PoseStack pose, net.minecraft.client.renderer.SubmitNodeCollector nodes, net.minecraft.client.renderer.texture.TextureAtlasSprite sprite, CallbackInfo ci) {
		pose.pushPose();
		pose.translate(0, Sight.fire(), 0);
	}
	@Inject(method = "submitFire", at = @At("RETURN"))
	private static void loom$back(PoseStack pose, net.minecraft.client.renderer.SubmitNodeCollector nodes, net.minecraft.client.renderer.texture.TextureAtlasSprite sprite, CallbackInfo ci) {
		pose.popPose();
	}
}
