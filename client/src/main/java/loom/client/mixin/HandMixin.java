package loom.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import loom.client.Sight;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(FirstPersonHandsAndItemsRenderer.class)
abstract class HandMixin {
	/** Around everything, so the position is put back even if another mod leaves early. */
	@WrapMethod(method = "submitArmWithItem")
	private void loom$lower(PlayerRenderState player, FirstPersonHandsAndItemsRenderState state, float part, float xRot, InteractionHand hand, float attack, ItemStack stack, float height, PoseStack pose, SubmitNodeCollector nodes, int light, Operation<Void> usual) {
		float down = Sight.shield(stack);
		if (down == 0) {
			usual.call(player, state, part, xRot, hand, attack, stack, height, pose, nodes, light);
			return;
		}
		pose.pushPose();
		pose.translate(0, down, 0);
		try {
			usual.call(player, state, part, xRot, hand, attack, stack, height, pose, nodes, light);
		} finally {
			pose.popPose();
		}
	}
}
