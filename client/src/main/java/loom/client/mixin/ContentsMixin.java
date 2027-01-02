package loom.client.mixin;

import loom.client.items.Contents;
import net.minecraft.world.item.component.ItemContainerContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemContainerContents.class)
abstract class ContentsMixin {
	/** The picture says it better than five lines of text. */
	@Inject(method = "addToTooltip", at = @At("HEAD"), cancellable = true)
	private void loom$lines(CallbackInfo ci) {
		if (Contents.shown()) ci.cancel();
	}
}
