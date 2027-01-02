package loom.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import loom.client.look.Look;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelExtractor.class)
abstract class OutlineMixin {
	@Inject(method = "extractBlockOutline", at = @At("RETURN"))
	private void loom$outline(CallbackInfo ci, @Local(argsOnly = true) LevelRenderState state) {
		if (Look.outline(state.blockOutlineRenderState)) state.blockOutlineRenderState = null;
	}
}
