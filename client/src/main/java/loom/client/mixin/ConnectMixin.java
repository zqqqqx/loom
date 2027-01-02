package loom.client.mixin;

import java.util.List;
import loom.client.Option;
import loom.client.Servers;
import loom.client.ui.WarnScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ConnectScreen.class)
abstract class ConnectMixin {
	/** Every way to a server goes through here. Some forbid even joining with a certain feature, so the question comes first. */
	@Inject(method = "startConnecting", at = @At("HEAD"), cancellable = true)
	private static void loom$ask(Screen parent, Minecraft mc, ServerAddress address, ServerData data, boolean quick, TransferState transfer, CallbackInfo ci) {
		if (mc.gui.screen() instanceof ConnectScreen) return;
		// A server that hands the player on does not wait for an answer. What is forbidden is off then.
		List<Option> open = transfer != null ? List.of() : Servers.asks(data.ip);
		if (open.isEmpty()) {
			// A handed-on player still carries the old server's entry, only the address is the new one.
			Servers.joining(data, transfer != null ? address.getHost() : data.ip);
			return;
		}
		mc.gui.setScreen(new WarnScreen(parent, data.ip, open, () -> ConnectScreen.startConnecting(parent, mc, address, data, quick, null)));
		ci.cancel();
	}
}
