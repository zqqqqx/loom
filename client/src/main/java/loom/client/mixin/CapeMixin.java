package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import loom.client.look.Cape;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.layers.CapeLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CapeLayer.class)
abstract class CapeMixin {
	@ModifyExpressionValue(method = "submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/client/renderer/entity/state/AvatarRenderState;FF)V", at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/entity/layers/CapeLayer;model:Lnet/minecraft/client/model/HumanoidModel;", opcode = Opcodes.GETFIELD))
	private HumanoidModel<AvatarRenderState> loom$waves(HumanoidModel<AvatarRenderState> usual) {
		Cape own = Cape.model();
		return own != null ? own : usual;
	}
}
