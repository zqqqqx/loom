package loom.client.mixin;

import java.util.List;
import loom.client.look.Motion;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class MotionMixin {
	@Shadow @Final private List<Identifier> requestedPostEffects;

	/** First of all effects, so that the others are not smeared. */
	@Inject(method = "update", at = @At("RETURN"))
	private void loom$motion(CallbackInfo ci) {
		Identifier effect = Motion.update();
		if (effect != null) requestedPostEffects.addFirst(effect);
	}
}
