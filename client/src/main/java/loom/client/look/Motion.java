package loom.client.look;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Motion blur in five kinds. Natural follows how the camera moves, Frames mixes the last pictures evenly like a film
 * camera, Mixed does both, Trail and Glow keep a part of the old picture. All are measured in time, so they look the same
 * at every frame rate.
 */
public final class Motion {
	public static final int NATURAL = 0, FRAMES = 1, MIXED = 2, TRAIL = 3, GLOW = 4;
	private static final Identifier[] EFFECTS = { effect("natural"), effect("frames"), effect("mixed"), effect("trail"), effect("glow") };
	private static final Option ON = Options.get("motion"), KIND = Options.get("motion.type"), STRENGTH = Options.get("motion.strength"), HAND = Options.get("motion.hand");
	/** A matrix, four numbers and how much each of the last pictures counts. */
	private static final int SIZE = 64 + 16 + 32;
	private static final int USAGE = GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE;
	/** How long the last pictures were seen, newest first. */
	private static final float[] TIMES = new float[6];
	private static MappableRingBuffer values;
	private static boolean written;
	private static long last;
	private static float step;
	private static Matrix4f before;
	private static Vec3 place = Vec3.ZERO;

	private Motion() { }

	private static Identifier effect(String name) {
		return Identifier.fromNamespaceAndPath("loom", "motion_" + name);
	}
	/** Once per picture. Returns the effect to use, or null for none. */
	public static Identifier update() {
		if (!ON.active() || Minecraft.getInstance().level == null) {
			last = 0;
			before = null;
			return null;
		}
		long now = System.nanoTime();
		step = last == 0 ? 0 : Math.min((now - last) / 1e9f, 0.25f);
		last = now;
		System.arraycopy(TIMES, 0, TIMES, 1, TIMES.length - 1);
		TIMES[0] = step;
		if (values != null && written) values.rotate();
		written = false;
		return EFFECTS[(int) KIND.get()];
	}

	/** How much of the old picture stays after this time, so that it looks the same at 60 and at 300 frames. */
	public static float kept(float seconds) {
		float time = (KIND.get() == MIXED ? 0.03f : 0.09f) * STRENGTH.number() / 100;
		return (float) Math.exp(-seconds / (0.001f + time));
	}
	/** The shares of this picture and the six before it. Each counts as long as it lies within the time the shutter is open. */
	public static float[] shares(float[] times) {
		float open = 0.06f * STRENGTH.number() / 100, age = 0, all = 1;
		float[] out = new float[times.length + 1];
		out[0] = 1;
		for (int i = 0; i < times.length; i++) {
			// A slow picture is not mixed at all, or the game would seem to lag behind.
			out[i + 1] = times[i] <= 0 || age >= open ? 0 : Math.clamp((open - age) / times[i], 0, 1);
			age += times[i];
			all += out[i + 1];
		}
		for (int i = 0; i < out.length; i++) out[i] /= all;
		return out;
	}
	/** From a point of this picture to where it was in the last one. */
	public static Matrix4f back(Matrix4f now, Vec3 at, Matrix4f before, Vec3 was) {
		return new Matrix4f(before).translate((float) (at.x - was.x), (float) (at.y - was.y), (float) (at.z - was.z)).mul(now.invert(new Matrix4f()));
	}

	/** What the effect reads, filled once per picture. */
	public static GpuBuffer values() {
		if (values == null) values = new MappableRingBuffer(() -> "Loom motion", USAGE, SIZE);
		if (written) return values.currentBuffer();
		written = true;
		var mc = Minecraft.getInstance();
		CameraRenderState camera = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
		Matrix4f now = camera.projectionMatrix.mul(camera.viewRotationMatrix, new Matrix4f());
		// After a jump to another place there is no way between the two pictures.
		Matrix4f back = before == null || camera.pos.distanceToSqr(place) > 64 ? new Matrix4f() : back(now, camera.pos, before, place);
		before = now;
		place = camera.pos;
		// The way of one picture becomes the way of the time the shutter is open.
		float length = step <= 0 ? 0 : 0.03f * STRENGTH.number() / 100 / step;
		// Nearer than this is the own hand, which moves with the camera.
		float hand = !HAND.active() && mc.options.getCameraType().isFirstPerson() ? 0.05f / 1.1f : 2;
		float[] s = shares(TIMES);
		try (var view = values.currentBuffer().map(false, true)) {
			Std140Builder.intoBuffer(view.data()).putMat4f(back).putVec4(step <= 0 ? 0 : kept(step), length, hand, RenderSystem.getDevice().getDeviceInfo().isZZeroToOne() ? 1 : 0)
				.putVec4(s[0], s[1], s[2], s[3]).putVec4(s[4], s[5], s[6], 0);
		}
		return values.currentBuffer();
	}
}
