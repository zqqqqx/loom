package loom.client.mixin;

import java.util.ArrayList;
import java.util.List;
import loom.client.ui.Stage;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(GuiRenderer.class)
abstract class PicturesMixin {
	/** The game's list of what can paint 3D pictures into a screen, and Loom's own. */
	@ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true)
	private static List<PictureInPictureRenderer<?>> loom$stage(List<PictureInPictureRenderer<?>> usual) {
		var all = new ArrayList<>(usual);
		all.add(new Stage.Renderer());
		return all;
	}
}
