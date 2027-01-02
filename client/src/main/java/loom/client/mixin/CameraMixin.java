package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import loom.client.Zoom;
import loom.client.pvp.Freelook;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class CameraMixin {
	@ModifyReturnValue(method = "calculateFov", at = @At("RETURN"))
	private float loom$zoom(float fov) {
		return fov / Zoom.now();
	}
	@Inject(method = "update", at = @At("HEAD"))
	private void loom$freelook(CallbackInfo ci) {
		Freelook.update();
	}
	@WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getViewYRot(F)F"))
	private float loom$yaw(Entity entity, float part, Operation<Float> usual) {
		return Freelook.active() ? Freelook.yaw() : usual.call(entity, part);
	}
	@WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getViewXRot(F)F"))
	private float loom$pitch(Entity entity, float part, Operation<Float> usual) {
		return Freelook.active() ? Freelook.pitch() : usual.call(entity, part);
	}
}
