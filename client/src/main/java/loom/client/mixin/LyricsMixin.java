package loom.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import loom.client.lyrics.Lyrics;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class LyricsMixin {
	@Inject(method = "submitFeatures", at = @At("HEAD"))
	private void loom$lyrics(CallbackInfo ci, @Local(argsOnly = true) SubmitNodeCollector nodes) {
		Lyrics.world(nodes);
	}
}
