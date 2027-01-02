package loom.client.mixin;

import loom.client.look.Look;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.debug.DebugRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DebugRenderer.class)
abstract class ShapesMixin {
	@Inject(method = "emitGizmos", at = @At("RETURN"))
	private void loom$shapes(Frustum seen, double x, double y, double z, float part, CallbackInfo ci) {
		Look.shapes(seen, part);
	}
}
