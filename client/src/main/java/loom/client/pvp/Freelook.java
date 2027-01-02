package loom.client.pvp;

import loom.client.Keys;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;

/** Looking around without turning the player. */
public final class Freelook {
	private static final Option ON = Options.get("freelook"), KEY = Options.get("freelook.key"), HOLD = Options.get("freelook.mode");
	private static boolean active, toggled;
	private static float yaw, pitch;
	private static CameraType before;

	private Freelook() { }

	public static boolean active() {
		return active;
	}
	public static float yaw() {
		return yaw;
	}
	public static float pitch() {
		return pitch;
	}
	public static void press(int code) {
		if (ON.active() && code == (int) KEY.get() && HOLD.get() == 1) toggled = !toggled;
	}
	/** Before every picture. */
	public static void update() {
		if (!active && !ON.active()) return;
		var mc = Minecraft.getInstance();
		if (!ON.active() || mc.player == null) toggled = false;
		boolean wanted = ON.active() && mc.player != null && (HOLD.get() == 1 ? toggled : Keys.down((int) KEY.get()) && mc.gui.screen() == null);
		if (wanted == active) return;
		active = wanted;
		if (wanted) {
			yaw = mc.player.getYRot();
			pitch = mc.player.getXRot();
			before = mc.options.getCameraType();
			if (before.isFirstPerson()) mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		} else mc.options.setCameraType(before);
	}
	/** The mouse moved, in Minecraft's own steps. */
	public static void turn(double x, double y) {
		yaw += (float) x * 0.15f;
		pitch = Math.clamp(pitch + (float) y * 0.15f, -90, 90);
	}
}
