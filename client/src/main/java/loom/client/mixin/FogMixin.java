package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import loom.client.Sight;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FogRenderer.class)
abstract class FogMixin {
	@ModifyReturnValue(method = "setupFog", at = @At("RETURN"))
	private FogData loom$clear(FogData fog) {
		return Sight.fog(fog);
	}
}
