package loom.client.look;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;

/** The light over an item on the ground, as it is set right now. The pictures in the menu are painted later, so they keep their own. */
public record Beam(boolean fades, int height, float radius, float glow) {
	private static final Option LOOK = Options.get("loot.look"), HEIGHT = Options.get("loot.height"), WIDTH = Options.get("loot.width"), GLOW = Options.get("loot.glow");

	public static Beam now() {
		return new Beam(LOOK.get() == 1, (int) HEIGHT.get(), WIDTH.number() / 200, GLOW.number() / 100);
	}
	/** Stands on the middle of the pose. */
	public void submit(PoseStack pose, SubmitNodeCollector nodes, float age, int color) {
		pose.pushPose();
		if (fades) nodes.submitCustomGeometry(pose, RenderTypes.debugQuads(), (p, out) -> {
			sides(p, out, radius, color, 0.85f);
			if (glow > 0) sides(p, out, radius * (1 + 3 * glow), color, 0.25f);
		});
		else {
			// The beam is made for the corner of a block.
			pose.translate(-0.5f, 0, -0.5f);
			BeaconRenderer.submitBeaconBeam(pose, nodes, BeaconRenderer.BEAM_LOCATION, 1, age, 0, height, color, radius, radius * (1 + glow));
		}
		pose.popPose();
	}
	/** Four walls that vanish towards the top. */
	private void sides(PoseStack.Pose p, VertexConsumer out, float r, int color, float strength) {
		int low = Math.round(255 * strength) << 24 | color & 0xFFFFFF, high = color & 0xFFFFFF;
		float[][] corners = { { -r, -r }, { -r, r }, { r, r }, { r, -r } };
		for (int i = 0; i < 4; i++) {
			float[] a = corners[i], b = corners[(i + 1) % 4];
			out.addVertex(p, a[0], 0, a[1]).setColor(low);
			out.addVertex(p, b[0], 0, b[1]).setColor(low);
			out.addVertex(p, b[0], height, b[1]).setColor(high);
			out.addVertex(p, a[0], height, a[1]).setColor(high);
		}
	}
}
