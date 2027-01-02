package loom.client.mixin;

import loom.client.ui.Chip;
import loom.client.Servers;
import loom.client.play.Home;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(TitleScreen.class)
abstract class TitleMixin extends Screen {
	private TitleMixin(Component title) {
		super(title);
	}
	/** The last server takes the place of Realms, or goes below it. */
	@Inject(method = "createNormalMenuOptions", at = @At("RETURN"), cancellable = true)
	private void loom$last(int top, int spacing, CallbackInfoReturnable<Integer> cir) {
		// From here the way can lead to Realms, which is not the last server.
		Servers.wasLive();
		addRenderableWidget(Chip.loom(this));
		int y = cir.getReturnValueI();
		if (Home.hidesRealms()) {
			for (var w : children()) {
				if (!(w instanceof Button b) || !(b.getMessage().getContents() instanceof TranslatableContents t) || !t.getKey().equals("menu.online")) continue;
				removeWidget(b);
				y -= spacing;
				break;
			}
		}
		String last = Home.last();
		if (last != null && minecraft.allowsMultiplayer()) {
			y += spacing;
			addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth("Back to " + last, 190)), b -> Home.join(this)).bounds(width / 2 - 100, y, 200, 20).build());
		}
		cir.setReturnValue(y);
	}
	@Inject(method = "tick", at = @At("HEAD"))
	private void loom$place(CallbackInfo ci) {
		Chip.settle(this);
	}
}
