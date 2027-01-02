package loom.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import loom.client.look.Lit;
import loom.client.look.Look;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.client.renderer.entity.ItemEntityRenderer;
import net.minecraft.client.renderer.entity.state.ItemEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemEntityRenderer.class)
abstract class LootMixin {
	@Inject(method = "extractRenderState(Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/client/renderer/entity/state/ItemEntityRenderState;F)V", at = @At("RETURN"))
	private void loom$color(ItemEntity entity, ItemEntityRenderState state, float part, CallbackInfo ci) {
		((Lit) state).loom$light(Look.loot(entity.getItem()));
	}
	@Inject(method = "submit(Lnet/minecraft/client/renderer/entity/state/ItemEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", at = @At("HEAD"))
	private void loom$beam(ItemEntityRenderState state, PoseStack pose, SubmitNodeCollector nodes, CameraRenderState camera, CallbackInfo ci) {
		int color = ((Lit) state).loom$light();
		if (color == 0 || state.item.isEmpty()) return;
		pose.pushPose();
		// The beam is made for the corner of a block, an item lies in the middle.
		pose.translate(-0.5f, 0, -0.5f);
		BeaconRenderer.submitBeaconBeam(pose, nodes, BeaconRenderer.BEAM_LOCATION, 1, state.ageInTicks, 0, (int) Look.LOOT_HEIGHT.get(), color, 0.025f, 0.045f);
		pose.popPose();
	}
}
