package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import loom.client.Zoom;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Camera.class)
abstract class CameraMixin {
	@ModifyReturnValue(method = "calculateFov", at = @At("RETURN"))
	private float loom$zoom(float fov) {
		return fov / Zoom.now();
	}
}
