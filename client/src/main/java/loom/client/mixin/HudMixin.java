package loom.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import loom.client.hud.Potions;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
abstract class HudMixin {
	@Inject(method = "extractRenderState", at = @At("RETURN"))
	private void loom$draw(CallbackInfo ci, @Local(argsOnly = true) GuiGraphicsExtractor g) {
		loom.client.hud.Hud.draw(g);
	}
	@Inject(method = "extractEffects", at = @At("HEAD"), cancellable = true)
	private void loom$effects(CallbackInfo ci) {
		if (Potions.replaces()) ci.cancel();
	}
}
