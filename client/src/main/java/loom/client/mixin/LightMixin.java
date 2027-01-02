package loom.client.mixin;

import loom.client.Sight;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LightmapRenderStateExtractor.class)
abstract class LightMixin {
	@Inject(method = "extract", at = @At("RETURN"))
	private void loom$bright(LightmapRenderState state, float delta, CallbackInfo ci) {
		Sight.light(state);
	}
}
