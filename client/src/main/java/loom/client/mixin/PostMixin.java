package loom.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import loom.client.look.Motion;
import net.minecraft.client.renderer.PostPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PostPass.class)
abstract class PostMixin {
	/** The strength changes with the frame rate, the values in the effect's file cannot. */
	@WrapOperation(method = "lambda$addToFrame$1", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/RenderPass;setUniform(Ljava/lang/String;Lcom/mojang/renderpearl/api/buffers/GpuBuffer;)V"))
	private void loom$strength(RenderPass pass, String name, GpuBuffer buffer, Operation<Void> usual) {
		usual.call(pass, name, name.equals("LoomMotion") ? Motion.values() : buffer);
	}
}
