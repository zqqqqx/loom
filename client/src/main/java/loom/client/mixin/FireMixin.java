package loom.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import loom.client.Sight;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ScreenEffectRenderer.class)
abstract class FireMixin {
	@WrapMethod(method = "submitFire")
	private static void loom$lower(PoseStack pose, SubmitNodeCollector nodes, TextureAtlasSprite sprite, Operation<Void> usual) {
		pose.pushPose();
		pose.translate(0, Sight.fire(), 0);
		try {
			usual.call(pose, nodes, sprite);
		} finally {
			pose.popPose();
		}
	}
}
