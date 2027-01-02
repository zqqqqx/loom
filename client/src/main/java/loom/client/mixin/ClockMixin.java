package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import loom.client.look.Look;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.client.ClientClockManager$ClientClockInstance")
abstract class ClockMixin {
	@ModifyReturnValue(method = "totalTicks", at = @At("RETURN"))
	private long loom$time(long ticks) {
		return Look.time(ticks);
	}
}
