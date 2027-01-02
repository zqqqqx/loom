package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import loom.client.look.Look;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Level.class)
abstract class WeatherMixin {
	@Shadow
	protected float rainLevel;

	@ModifyReturnValue(method = "getRainLevel", at = @At("RETURN"))
	private float loom$clear(float level) {
		return (Object) this instanceof ClientLevel && Look.clear() ? 0 : level;
	}
	/** Whether it really rains still counts, for example for a trident with Riptide. */
	@WrapOperation(method = "isRaining", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getRainLevel(F)F"))
	private float loom$real(Level self, float part, Operation<Float> usual) {
		return self instanceof ClientLevel && Look.clear() ? rainLevel : usual.call(self, part);
	}
}
