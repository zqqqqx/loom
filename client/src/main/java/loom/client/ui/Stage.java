package loom.client.ui;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import loom.client.Game;
import loom.client.mixin.PictureAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2fc;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/** A small 3D scene: where the camera stands and what it sees. Made while the menu is drawn, painted by the game afterwards. */
public final class Stage {
	public interface Piece {
		void submit(PoseStack pose, SubmitNodeCollector nodes, CameraRenderState camera);
	}

	/** Goes up when a screen opens, so that new skins and resource packs are seen. */
	static int round;
	/** Two scenes with the same key look the same, so the picture is kept. */
	final Object key;
	private final List<Piece> pieces = new ArrayList<>();
	private final Vec3 eye;
	private final float yaw, pitch, fov;
	/** Share of the picture that is taken from this scene, for several on top of each other. */
	float weight = 1;

	public Stage(Object key, Vec3 eye, Vec3 at, float fov) {
		this.key = key;
		this.eye = eye;
		this.fov = fov;
		Vec3 d = at.subtract(eye);
		yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
		pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z)));
	}
	public Stage add(Piece piece) {
		pieces.add(piece);
		return this;
	}

	record Shot(Stage stage, Object slot, Matrix3x2fc pose, int x0, int y0, int x1, int y1, float alpha, ScreenRectangle scissorArea, ScreenRectangle bounds) implements PictureInPictureRenderState {
		@Override
		public float scale() {
			return 1;
		}
	}

	/** Gives every place its own texture. The game has only one for each kind. */
	public static final class Renderer extends PictureInPictureRenderer<Shot> {
		private final Map<Object, Slot> slots = new HashMap<>();

		@Override
		public Class<Shot> getRenderStateClass() {
			return Shot.class;
		}
		@Override
		public void prepare(Shot shot, GuiRenderState gui, FeatureRenderDispatcher features, int guiScale) {
			long now = System.nanoTime();
			// Only what was not seen for a while, anything else could still be in use by the graphics card.
			if (!slots.containsKey(shot.slot)) slots.values().removeIf(s -> {
				boolean old = now - s.used > 3_000_000_000L;
				if (old) s.close();
				return old;
			});
			Slot slot = slots.computeIfAbsent(shot.slot, s -> new Slot());
			slot.used = now;
			// The places are real pixels already.
			slot.prepare(shot, gui, features, 1);
		}
		@Override
		protected void renderToTexture(Shot shot, PoseStack pose, SubmitNodeCollector nodes) { }
		@Override
		protected String getTextureLabel() {
			return "Loom";
		}
		@Override
		public void close() {
			slots.values().forEach(Slot::close);
			slots.clear();
			super.close();
		}
	}

	private static final class Slot extends PictureInPictureRenderer<Shot> {
		private final Projection projection = new Projection();
		private final ProjectionMatrixBuffer buffer = new ProjectionMatrixBuffer("Loom stage");
		private Object shown;
		private int round;
		private long used;

		@Override
		public Class<Shot> getRenderStateClass() {
			return Shot.class;
		}
		@Override
		protected boolean textureIsReadyToBlit(Shot shot) {
			return shot.stage.key != null && round == Stage.round && shot.stage.key.equals(shown);
		}
		@Override
		protected void renderToTexture(Shot shot, PoseStack unused, SubmitNodeCollector nodes) {
			Stage s = shot.stage;
			shown = s.key;
			round = Stage.round;
			Minecraft.getInstance().gameRenderer.lighting().setupFor(Lighting.Entry.LEVEL);
			projection.setupPerspective(0.05f, 200, s.fov, shot.x1 - shot.x0, shot.y1 - shot.y0);
			RenderSystem.setProjectionMatrix(buffer.getBuffer(projection), com.mojang.blaze3d.ProjectionType.PERSPECTIVE);
			var turn = new Quaternionf().rotationYXZ((float) Math.PI - (float) Math.toRadians(s.yaw), (float) -Math.toRadians(s.pitch), 0);
			RenderSystem.getModelViewStack().mul(new Matrix4f().rotation(turn.conjugate(new Quaternionf())));
			var camera = new CameraRenderState();
			camera.pos = s.eye;
			camera.xRot = s.pitch;
			camera.yRot = s.yaw;
			camera.orientation = turn;
			camera.initialized = true;
			var pose = new PoseStack();
			pose.translate(-s.eye.x, -s.eye.y, -s.eye.z);
			for (Piece p : s.pieces) {
				pose.pushPose();
				p.submit(pose, nodes, camera);
				pose.popPose();
			}
		}
		@Override
		protected void blitTexture(Shot shot, GuiRenderState gui) {
			int a = Math.round(255 * Math.clamp(shot.alpha * shot.stage.weight, 0, 1));
			// The colors of the texture are already multiplied, so the tint is the same for all channels.
			Game.blit(gui, ((PictureAccess) (Object) this).loom$texture(), shot.pose, shot.x0, shot.y0, shot.x1, shot.y1, a << 24 | a << 16 | a << 8 | a, shot.scissorArea, shot.bounds);
		}
		@Override
		protected String getTextureLabel() {
			return "Loom stage";
		}
		@Override
		public void close() {
			super.close();
			buffer.close();
		}
	}

	static void turn(PoseStack pose, float degrees) {
		pose.mulPose(new Matrix4f().rotation(Axis.YP.rotationDegrees(degrees)));
	}
}
