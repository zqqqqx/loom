package loom.client.lyrics;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import loom.client.Game;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Quaternionf;

/** Where letters are written: flat on the screen, or into the world. `layer` 0 is in front, higher ones lie behind it. */
interface Ink {
	/** `x` and `y` are the middle of the text, `turn` is in radians. */
	void text(FormattedCharSequence text, float width, float x, float y, float scale, float turn, int color, int layer);
	/** Soft light around this point, without any edge. */
	void light(float x, float y, float width, float height, int color, int layer);
	void picture(Identifier name, float x, float y, float size, int color);
	void bar(float x, float y, float width, float height, int color);
	/** Words have to be drawn letter by letter then. */
	default boolean bends() {
		return false;
	}
	/** With `bend` the lines lie on an arc, 1 is a strong one. */
	static Ink bent(Ink ink, float bend) {
		return bend == 0 ? ink : new Bent(ink, bend * 0.003f);
	}

	record Bent(Ink ink, float k) implements Ink {
		private float low(float x) {
			return k * x * x;
		}
		@Override
		public boolean bends() {
			return true;
		}
		@Override
		public void text(FormattedCharSequence text, float width, float x, float y, float scale, float turn, int color, int layer) {
			ink.text(text, width, x, y + low(x), scale, turn + (float) Math.atan(2 * k * x), color, layer);
		}
		@Override
		public void light(float x, float y, float width, float height, int color, int layer) {
			ink.light(x, y + low(x), width, height, color, layer);
		}
		@Override
		public void picture(Identifier name, float x, float y, float size, int color) {
			ink.picture(name, x, y, size, color);
		}
		@Override
		public void bar(float x, float y, float width, float height, int color) {
			ink.bar(x, y + low(x), width, height, color);
		}
	}

	record Flat(GuiGraphicsExtractor g) implements Ink {
		@Override
		public void text(FormattedCharSequence text, float width, float x, float y, float scale, float turn, int color, int layer) {
			g.pose().pushMatrix();
			g.pose().translate(x, y);
			g.pose().rotate(turn);
			g.pose().scale(scale);
			g.pose().translate(-width / 2, -4.5f);
			g.text(Minecraft.getInstance().font, text, 0, 0, color, false);
			g.pose().popMatrix();
		}
		@Override
		public void light(float x, float y, float width, float height, int color, int layer) {
			g.pose().pushMatrix();
			g.pose().translate(x, y);
			g.pose().scale(width / 128, height / 128);
			g.blit(Game.TEXTURED, Light.picture(), -64, -64, 0, 0, 128, 128, 128, 128, color);
			g.pose().popMatrix();
		}
		@Override
		public void picture(Identifier name, float x, float y, float size, int color) {
			g.pose().pushMatrix();
			g.pose().translate(x, y);
			g.pose().scale(size / 96);
			g.blit(Game.TEXTURED, name, -48, -48, 0, 0, 96, 96, 96, 96, color);
			g.pose().popMatrix();
		}
		@Override
		public void bar(float x, float y, float width, float height, int color) {
			g.pose().pushMatrix();
			g.pose().translate(x, y);
			g.pose().scale(width / 64, height / 64);
			g.fill(0, 0, 64, 64, color);
			g.pose().popMatrix();
		}
	}

	record World(PoseStack pose, SubmitNodeCollector nodes) implements Ink {
		private static final int LIGHT = 0xF000F0;
		/** Distance of two layers, in pixels of the font. */
		private static final float DEEP = 0.06f;

		@Override
		public void text(FormattedCharSequence text, float width, float x, float y, float scale, float turn, int color, int layer) {
			pose.pushPose();
			pose.translate(x, y, -layer * DEEP);
			pose.rotate(new Quaternionf().rotationZ(turn));
			pose.scale(scale, scale, 1);
			// The game sorts text on its own: first the light, then the edge, then the letters.
			nodes.order(layer == 0 ? 3 : layer < 7 ? 2 : 1).submitText(pose, -width / 2, -4.5f, text, false, Font.DisplayMode.NORMAL, LIGHT, color, 0, 0);
			pose.popPose();
		}
		@Override
		public void light(float x, float y, float width, float height, int color, int layer) {
			float a = width / 2, b = height / 2, z = -layer * DEEP;
			// The game's text leaves out everything that is very thin, a beacon does not.
			nodes.order(0).submitCustomGeometry(pose, RenderTypes.beaconBeam(Light.picture(), true), (p, out) -> {
				corner(p, out, x - a, y - b, z, 0, 0, color);
				corner(p, out, x - a, y + b, z, 0, 1, color);
				corner(p, out, x + a, y + b, z, 1, 1, color);
				corner(p, out, x + a, y - b, z, 1, 0, color);
			});
		}
		private static void corner(PoseStack.Pose p, VertexConsumer out, float x, float y, float z, int u, int v, int color) {
			out.addVertex(p, x, y, z).setColor(color).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LIGHT).setNormal(p, 0, 1, 0);
		}
		@Override
		public void picture(Identifier name, float x, float y, float size, int color) {
			float a = size / 2;
			nodes.order(3).submitCustomGeometry(pose, RenderTypes.text(name), (p, out) -> {
				out.addVertex(p, x - a, y - a, 0).setColor(color).setUv(0, 0).setLight(LIGHT);
				out.addVertex(p, x - a, y + a, 0).setColor(color).setUv(0, 1).setLight(LIGHT);
				out.addVertex(p, x + a, y + a, 0).setColor(color).setUv(1, 1).setLight(LIGHT);
				out.addVertex(p, x + a, y - a, 0).setColor(color).setUv(1, 0).setLight(LIGHT);
			});
		}
		@Override
		public void bar(float x, float y, float width, float height, int color) {
			pose.pushPose();
			// In front of the letters it crosses, or both would flicker.
			pose.translate(0, 0, 4 * DEEP);
			nodes.order(4).submitTextBackground(pose, x, y, x + width, y + height, color, Font.DisplayMode.NORMAL, LIGHT);
			pose.popPose();
		}
	}

	/** A white spot that gets thinner towards its edge, made once. */
	final class Light {
		private static final Identifier NAME = Identifier.fromNamespaceAndPath("loom", "light");
		private static boolean made;

		private Light() { }

		static Identifier picture() {
			if (!made) {
				var image = new NativeImage(128, 128, false);
				for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) {
					double far = Math.min(1, Math.hypot(x - 63.5, y - 63.5) / 63), left = 1 - far * far;
					image.setPixel(x, y, (int) Math.round(255 * left * left * left) << 24 | 0xFFFFFF);
				}
				Game.picture(NAME, image);
				made = true;
			}
			return NAME;
		}
	}
}
