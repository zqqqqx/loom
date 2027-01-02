package loom.client.mixin;

import loom.client.items.Slots;
import loom.client.pvp.Fight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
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
	@Inject(method = "handlePickItemFromBlock", at = @At("HEAD"), cancellable = true)
	private void loom$pick(BlockPos pos, boolean data, CallbackInfo ci) {
		var mc = Minecraft.getInstance();
		if (!mc.player.hasInfiniteMaterials() && Slots.stopsPick(mc.player.getInventory(), mc.level.getBlockState(pos).getCloneItemStack(mc.level, pos, data))) ci.cancel();
	}
	@Inject(method = "attack", at = @At("HEAD"))
	private void loom$hit(Player player, Entity target, CallbackInfo ci) {
		Fight.attack(player, target);
	}
	@Inject(method = "dropItem", at = @At("HEAD"), cancellable = true)
	private void loom$drop(LocalPlayer player, boolean all, CallbackInfo ci) {
		if (Slots.stopsDrop(player.getInventory())) ci.cancel();
	}
}
