package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import loom.client.pvp.Shields;
import net.minecraft.client.model.HumanoidModel.ArmPose;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AvatarRenderer.class)
abstract class ArmMixin {
	@ModifyReturnValue(method = "getArmPose(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/client/model/HumanoidModel$ArmPose;", at = @At("RETURN"))
	private static ArmPose loom$shield(ArmPose usual, @Local(argsOnly = true) Avatar who, @Local(argsOnly = true) InteractionHand hand) {
		if (!Shields.active() || !Shields.raised(who)) return usual;
		boolean shown = Shields.shown(who);
		if (hand == who.getUsedItemHand()) return shown ? ArmPose.BLOCK : ArmPose.ITEM;
		// Something held with both hands, like a loaded crossbow, would push the shield down.
		return shown && usual.isTwoHanded() ? ArmPose.ITEM : usual;
	}
}
