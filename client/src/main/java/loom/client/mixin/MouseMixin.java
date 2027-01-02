package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import loom.client.Keys;
import loom.client.Zoom;
import loom.client.pvp.Freelook;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class MouseMixin {
	@Inject(method = "onButton", at = @At("HEAD"))
	private void loom$button(long window, MouseButtonInfo button, int action, CallbackInfo ci) {
		Keys.event(Keys.MOUSE + button.button(), action != 0);
	}
	@Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
	private void loom$scroll(long window, double x, double y, CallbackInfo ci) {
		if (Zoom.scroll(y)) ci.cancel();
	}
	@ModifyExpressionValue(method = "turnPlayer", at = @At(value = "INVOKE", target = "Ljava/lang/Double;doubleValue()D", ordinal = 0))
	private double loom$turn(double sensitivity) {
		return Zoom.sensitivity(sensitivity);
	}
	@WrapOperation(method = "turnPlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
	private void loom$freelook(LocalPlayer player, double x, double y, Operation<Void> usual) {
		if (Freelook.active()) Freelook.turn(x, y);
		else usual.call(player, x, y);
	}
}
