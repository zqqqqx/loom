package loom.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import loom.client.Sight;
import loom.client.hud.Board;
import loom.client.hud.Potions;
import loom.client.items.Food;
import loom.client.pvp.Crosshair;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
abstract class HudMixin {
	@Inject(method = "extractRenderState", at = @At("RETURN"))
	private void loom$draw(CallbackInfo ci, @Local(argsOnly = true) GuiGraphicsExtractor g) {
		loom.client.hud.Hud.draw(g);
	}
	/** Only the picture of the pumpkin. Frost, spyglass and the rest stay. */
	@Inject(method = "extractTextureOverlay", at = @At("HEAD"), cancellable = true)
	private void loom$pumpkin(CallbackInfo ci, @Local(argsOnly = true) Identifier picture) {
		if (picture.getPath().contains("pumpkin") && Sight.pumpkin()) ci.cancel();
	}
	@Inject(method = "extractScoreboardSidebar", at = @At("HEAD"), cancellable = true)
	private void loom$board(CallbackInfo ci) {
		if (Board.replaces()) ci.cancel();
	}
	@Inject(method = "extractFood", at = @At("RETURN"))
	private void loom$food(GuiGraphicsExtractor g, Player player, int y, int right, CallbackInfo ci) {
		Food.bar(g, player, y, right);
	}
	/** The game's own crosshair gets no size, the bar below it stays. */
	@ModifyArg(method = "extractCrosshair", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite", ordinal = 0), index = 4)
	private int loom$crosshair(int width) {
		return Crosshair.replaces() ? 0 : width;
	}
	@Inject(method = "extractCrosshair", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite", ordinal = 0))
	private void loom$ownCrosshair(CallbackInfo ci, @Local(argsOnly = true) GuiGraphicsExtractor g) {
		Crosshair.draw(g);
	}
	@Inject(method = "extractEffects", at = @At("HEAD"), cancellable = true)
	private void loom$effects(CallbackInfo ci) {
		if (Potions.replaces()) ci.cancel();
	}
}
