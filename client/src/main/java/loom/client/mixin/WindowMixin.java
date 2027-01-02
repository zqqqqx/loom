package loom.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Minecraft.class)
abstract class WindowMixin {
	@ModifyReturnValue(method = "createTitle", at = @At("RETURN"))
	private String loom$title(String usual) {
		return usual + " (Loom)";
	}
}
