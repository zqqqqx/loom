package loom.client.mixin;

import java.util.List;
import loom.client.ui.Chip;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Comes after other mods, so that their buttons are there already. */
@Mixin(value = JoinMultiplayerScreen.class, priority = 1500)
abstract class ServersMixin extends Screen {
	private ServersMixin(Component title) {
		super(title);
	}
	@Inject(method = "init", at = @At("RETURN"))
	private void loom$button(CallbackInfo ci) {
		if (children().stream().noneMatch(Chip::isLoom)) addRenderableWidget(Chip.loom(this));
		loom$arrange();
	}
	@Inject(method = "repositionElements", at = @At("RETURN"))
	private void loom$moved(CallbackInfo ci) {
		loom$arrange();
	}
	@Inject(method = "tick", at = @At("HEAD"))
	private void loom$late(CallbackInfo ci) {
		loom$arrange();
	}
	private void loom$arrange() {
		// ViaFabricPlus gets the same look and a place next to Loom. Its own button keeps doing the work behind it.
		for (var w : List.copyOf(children())) if (Chip.isVia(w)) {
			removeWidget(w);
			addRenderableWidget(Chip.via((Button) w));
		}
		Chip.settle(this);
	}
}
