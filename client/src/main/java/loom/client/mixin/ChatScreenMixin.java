package loom.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import loom.client.chat.ChatBar;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChatScreen.class)
abstract class ChatScreenMixin extends Screen {
	private ChatScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "extractRenderState", at = @At("RETURN"))
	private void loom$bar(CallbackInfo ci, @Local(argsOnly = true) GuiGraphicsExtractor g) {
		ChatBar.draw(g);
	}
	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
	private void loom$click(MouseButtonEvent event, boolean twice, CallbackInfoReturnable<Boolean> cir) {
		if (ChatBar.click(event)) cir.setReturnValue(true);
	}
	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
	private void loom$key(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (ChatBar.key(event)) cir.setReturnValue(true);
	}
	@Inject(method = "removed", at = @At("HEAD"))
	private void loom$closed(CallbackInfo ci) {
		ChatBar.closed();
	}
	@Override
	public boolean charTyped(CharacterEvent event) {
		return ChatBar.type(event) || super.charTyped(event);
	}
}
