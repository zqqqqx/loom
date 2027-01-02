package loom.client.mixin;

import loom.client.Keys;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class KeyboardMixin {
	@Inject(method = "keyPress", at = @At("HEAD"))
	private void loom$key(long window, int action, KeyEvent event, CallbackInfo ci) {
		Keys.event(event.key(), action != 0);
	}
}
