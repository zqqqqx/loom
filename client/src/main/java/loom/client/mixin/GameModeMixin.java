package loom.client.mixin;

import loom.client.items.Slots;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MultiPlayerGameMode.class)
abstract class GameModeMixin {
	@Inject(method = "handleContainerInput", at = @At("HEAD"), cancellable = true)
	private void loom$locked(int container, int slot, int button, ContainerInput input, Player player, CallbackInfo ci) {
		if (container == player.containerMenu.containerId && Slots.stops(player.containerMenu, slot, button, input)) ci.cancel();
	}
	@Inject(method = "dropItem", at = @At("HEAD"), cancellable = true)
	private void loom$drop(LocalPlayer player, boolean all, CallbackInfo ci) {
		if (Slots.stopsDrop(player.getInventory())) ci.cancel();
	}
}
