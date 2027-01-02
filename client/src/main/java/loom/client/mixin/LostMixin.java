package loom.client.mixin;

import loom.client.play.Again;
import loom.client.play.Home;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DisconnectedScreen.class)
abstract class LostMixin extends Screen {
	@Shadow
	@Final
	private LinearLayout layout;
	@Shadow
	@Final
	private DisconnectionDetails details;
	@Shadow
	@Final
	private Screen parent;
	/** Counts down. A click stops it. */
	@Unique
	private Button loom$again;
	@Unique
	private boolean loom$waits;

	private LostMixin(Component title) {
		super(title);
	}
	@Inject(method = "init", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/layouts/LinearLayout;arrangeElements()V"))
	private void loom$button(CallbackInfo ci) {
		if (loom$again != null || !Again.start(details.reason())) return;
		loom$waits = true;
		loom$again = layout.addChild(Button.builder(Component.literal(Again.text()), b -> {
			if (loom$waits) {
				loom$waits = false;
				Again.stop();
				b.setMessage(Component.literal("Connect again"));
			} else Home.join(parent);
		}).width(200).build());
	}
	@Override
	public void tick() {
		if (!loom$waits) return;
		if (Again.seconds() == 0) {
			loom$waits = false;
			Home.join(parent);
		} else loom$again.setMessage(Component.literal(Again.text()));
	}
}
