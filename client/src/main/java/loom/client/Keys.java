package loom.client;

import com.mojang.blaze3d.platform.InputConstants;
import loom.client.items.Slots;
import loom.client.play.Points;
import loom.client.play.Shortcuts;
import loom.client.pvp.Freelook;
import net.minecraft.client.Minecraft;

/** Keys and mouse buttons as one number: mouse buttons start at 1000. */
public final class Keys {
	public static final int MOUSE = 1000, NONE = 0;
	private static final Option MENU = Options.get("menu.key"), ZOOM = Options.get("zoom.key"), BLUR = Options.get("motion.key");
	private static final boolean[] DOWN = new boolean[MOUSE + 32];
	private static final long[][] CLICKS = new long[2][32];
	private static final int[] NEXT = new int[2];

	private Keys() { }

	/** Called for every press and release, also while a screen is open. */
	public static void event(int code, boolean down) {
		if (code <= 0 || code >= DOWN.length) return;
		boolean first = down && !DOWN[code];
		DOWN[code] = down;
		if (!first) return;
		if (code == MOUSE + InputConstants.MOUSE_BUTTON_LEFT) click(0);
		if (code == MOUSE + InputConstants.MOUSE_BUTTON_RIGHT) click(1);
		if (Minecraft.getInstance().gui.screen() == null) Freelook.press(code);
		if (code == (int) BLUR.get() && Minecraft.getInstance().gui.screen() == null) {
			Options.get("motion").turn(1);
			Options.save();
		}
		if (code == (int) MENU.get()) Loom.toggleMenu();
		else if (Minecraft.getInstance().gui.screen() == null && !Slots.press(code) && !Points.press(code)) Shortcuts.press(code);
	}
	public static boolean down(int code) {
		return code > 0 && code < DOWN.length && DOWN[code];
	}
	public static boolean control() {
		return DOWN[InputConstants.KEY_LCONTROL] || DOWN[InputConstants.KEY_RCONTROL];
	}
	public static boolean zooming() {
		return DOWN[(int) ZOOM.get()];
	}

	private static void click(int side) {
		CLICKS[side][NEXT[side]++ & 31] = System.nanoTime();
	}
	/** Clicks in the last second. */
	public static int clicks(int side) {
		long now = System.nanoTime();
		int n = 0;
		for (long t : CLICKS[side]) if (t != 0 && now - t < 1_000_000_000L) n++;
		return n;
	}

	public static String name(int code) {
		if (code == NONE) return "None";
		var type = code >= MOUSE ? InputConstants.Type.MOUSE : InputConstants.Type.KEYBOARD;
		return type.getOrCreate(code % MOUSE).getDisplayName().getString();
	}
}
