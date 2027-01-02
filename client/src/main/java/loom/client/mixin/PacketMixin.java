package loom.client.mixin;

import loom.client.pvp.Fight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class PacketMixin {
	@Inject(method = "handleEntityEvent", at = @At("RETURN"))
	private void loom$totem(ClientboundEntityEventPacket packet, CallbackInfo ci) {
		if (packet.getEventId() != 35) return;
		var who = packet.getEntity(Minecraft.getInstance().level);
		if (who != null) Fight.popped(who);
	}
	@Inject(method = "handleDamageEvent", at = @At("RETURN"))
	private void loom$hurt(ClientboundDamageEventPacket packet, CallbackInfo ci) {
		Fight.hurt(packet.entityId(), packet.sourceCauseId());
	}
}
