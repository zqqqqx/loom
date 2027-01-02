package loom.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import loom.client.Keys;
import loom.client.items.Contents;
import loom.client.items.Slots;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractContainerScreen.class)
abstract class ContainerMixin extends Screen {
	@Shadow
	protected int leftPos;
	@Shadow
	protected int topPos;
	@Shadow
	@Final
	protected AbstractContainerMenu menu;

	private ContainerMixin(Component title) {
		super(title);
	}

	@Unique
	private Slot loom$under() {
		// The creative inventory numbers its slots in its own way.
		if ((Object) this instanceof CreativeModeInventoryScreen) return null;
		var mc = Minecraft.getInstance();
		double x = mc.mouseHandler.getScaledXPos(mc.getWindow()) - leftPos, y = mc.mouseHandler.getScaledYPos(mc.getWindow()) - topPos;
		for (Slot s : menu.slots) if (s.isActive() && x >= s.x - 1 && x < s.x + 17 && y >= s.y - 1 && y < s.y + 17) return s;
		return null;
	}
	@Inject(method = "extractContents", at = @At("RETURN"))
	private void loom$locks(CallbackInfo ci, @Local(argsOnly = true) GuiGraphicsExtractor g) {
		if (!((Object) this instanceof CreativeModeInventoryScreen)) Slots.draw(g, menu, leftPos, topPos);
	}
	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
	private void loom$key(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		if (Slots.press(menu, loom$under(), event.key())) cir.setReturnValue(true);
	}
	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
	private void loom$click(MouseButtonEvent event, boolean twice, CallbackInfoReturnable<Boolean> cir) {
		if (Slots.press(menu, loom$under(), Keys.MOUSE + event.button())) cir.setReturnValue(true);
	}
	@Inject(method = "removed", at = @At("HEAD"))
	private void loom$closed(CallbackInfo ci) {
		if (title.getContents() instanceof TranslatableContents t && t.getKey().equals("container.enderchest")) Contents.openedEnder(menu.slots.stream().limit(27).map(Slot::getItem).toList());
	}
}
