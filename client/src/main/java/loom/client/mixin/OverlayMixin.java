package loom.client.mixin;

import loom.client.look.Look;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(OverlayTexture.class)
abstract class OverlayMixin {
	@ModifyConstant(method = "<init>", constant = @Constant(intValue = 0xB2FF0000))
	private int loom$hit(int red) {
		return Look.hit();
	}
}
