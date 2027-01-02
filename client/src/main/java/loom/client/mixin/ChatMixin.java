package loom.client.mixin;

import java.util.List;
import loom.client.chat.Chat;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChatComponent.class)
abstract class ChatMixin {
	@Shadow @Final private List<GuiMessage> allMessages;
	@Shadow @Final private List<GuiMessage.Line> trimmedMessages;

	@ModifyVariable(method = "addMessage", at = @At("HEAD"), argsOnly = true)
	private Component loom$arrived(Component text) {
		return Chat.arrived(text, () -> {
			if (allMessages.isEmpty()) return;
			GuiMessage old = allMessages.removeFirst();
			while (!trimmedMessages.isEmpty() && trimmedMessages.getFirst().parent() == old) trimmedMessages.removeFirst();
		});
	}
	@Inject(method = "addMessageToDisplayQueue", at = @At("HEAD"), cancellable = true)
	private void loom$show(GuiMessage message, CallbackInfo ci) {
		if (!Chat.shows(message)) ci.cancel();
	}
	@ModifyConstant(method = { "addMessageToDisplayQueue", "addMessageToQueue" }, constant = @Constant(intValue = 100))
	private int loom$limit(int usual) {
		return Chat.limit(usual);
	}
	@Inject(method = "clearMessages", at = @At("HEAD"))
	private void loom$clear(CallbackInfo ci) {
		Chat.forget();
	}
}
