package loom.client.ui;

import java.util.HashMap;
import java.util.Map;
import loom.client.Game;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Draws Loom's look. All sizes are pixels of a 1080 high window, like in the launcher.
 * Independent of Minecraft's GUI scale, and letters always fall on whole pixels.
 */
public final class Ui {
	public static final int WHITE = 0xFFFFFFFF, GREY = 0xA8FFFFFF, FAINT = 0x85FFFFFF, DARK = 0xFF08080A, PANEL = 0xE8090A0C;
	private static final Option MOTION = Options.get("menu.motion");
	private static final Map<Object, float[]> MOVING = new HashMap<>();

	public GuiGraphicsExtractor g;
	public float w, h, mx, my, alpha = 1;
	/** Minecraft's shadow behind the letters. */
	public boolean shadow;
	/** Size of everything, for parts the player made bigger. */
	private float zoom = 1;
	private float k, unit, seconds;
	private long last;
	/** The mouse went down since the last picture, and whether it still is. */
	public boolean pressed, down;
	private final Minecraft mc = Minecraft.getInstance();
	private Font font;
	private final java.util.ArrayDeque<float[]> clips = new java.util.ArrayDeque<>();

	public void begin(GuiGraphicsExtractor graphics) {
		g = graphics;
		font = mc.font;
		var window = mc.getWindow();
		float scale = window.getGuiScale();
		unit = Math.max(1, Math.min(window.getHeight() / 360, window.getWidth() / 560));
		k = unit / 3;
		w = window.getWidth() / k;
		h = window.getHeight() / k;
		mx = (float) mc.mouseHandler.getScaledXPos(window) * scale / k;
		my = (float) mc.mouseHandler.getScaledYPos(window) * scale / k;
		long now = System.nanoTime();
		seconds = last == 0 ? 0 : Math.min((now - last) / 1e9f, 0.1f);
		last = now;
		g.pose().pushMatrix();
		g.pose().scale(1 / scale);
	}
	public void end() {
		g.pose().popMatrix();
		pressed = false;
	}
	/** Everything until `unzoom` is drawn around this corner in another size. */
	public void zoom(float x, float y, float size) {
		g.pose().pushMatrix();
		g.pose().translate(px(x), px(y));
		zoom = size;
		k *= size;
	}
	public void unzoom() {
		k /= zoom;
		zoom = 1;
		g.pose().popMatrix();
	}

	private int px(float v) {
		return Math.round(v * k);
	}
	private int tone(int color) {
		return alpha >= 1 ? color : Math.round((color >>> 24) * alpha) << 24 | color & 0xFFFFFF;
	}
	public static int alpha(int color, float a) {
		return Math.round((color >>> 24) * Math.clamp(a, 0, 1)) << 24 | color & 0xFFFFFF;
	}

	public void fill(float x, float y, float w, float h, int color) {
		int c = tone(color);
		if (c >>> 24 != 0) g.fill(px(x), px(y), px(x + w), px(y + h), c);
	}
	/** A box with slightly round corners. */
	public void box(float x, float y, float w, float h, int color) {
		int c = tone(color), x0 = px(x), y0 = px(y), x1 = px(x + w), y1 = px(y + h), r = Math.max(1, px(4));
		if (c >>> 24 == 0) return;
		// Only the lines that are really shorter cost an extra rectangle.
		int lines = 0;
		for (int in; lines < r && (in = r - (int) Math.round(Math.sqrt(r * r - (r - lines - 0.5) * (r - lines - 0.5)))) > 0; lines++) {
			g.fill(x0 + in, y0 + lines, x1 - in, y0 + lines + 1, c);
			g.fill(x0 + in, y1 - lines - 1, x1 - in, y1 - lines, c);
		}
		g.fill(x0, y0 + lines, x1, y1 - lines, c);
	}
	public void frame(float x, float y, float w, float h, int color) {
		fill(x, y, w, 2, color);
		fill(x, y + h - 2, w, 2, color);
		fill(x, y + 2, 2, h - 4, color);
		fill(x + w - 2, y + 2, 2, h - 4, color);
	}

	private float scale(float size) {
		float s = size * k;
		// Small windows would get letters nobody can read.
		return zoom == 1 ? Math.max(1, unit <= 2 && size < 3 ? unit : Math.round(s)) : s;
	}
	/** `y` is the middle of the letters. Size 2 is small, 3 normal, 6 a title. */
	public void text(String text, float x, float y, float size, int color) {
		int c = tone(color);
		if (c >>> 24 < 4 || text.isEmpty()) return;
		float s = scale(size);
		g.pose().pushMatrix();
		g.pose().translate(px(x), Math.round(y * k - 3.5f * s));
		g.pose().scale(s);
		g.text(font, text, 0, 0, c, shadow);
		g.pose().popMatrix();
	}
	/** A text that brings its own colors. */
	public void line(Component text, float x, float y, float size, int color) {
		float s = scale(size);
		g.pose().pushMatrix();
		g.pose().translate(px(x), Math.round(y * k - 3.5f * s));
		g.pose().scale(s);
		g.text(font, text, 0, 0, tone(color), shadow);
		g.pose().popMatrix();
	}
	/** From here on `letter` counts in pixels of the font, until the pose is popped. */
	public void letters() {
		g.pose().pushMatrix();
		g.pose().scale(3 * k);
	}
	public void letter(Component text, int x, int y, int color) {
		g.text(font, text, x, y, tone(color), shadow);
	}
	public float width(Component text, float size) {
		return font.width(text) * scale(size) / k;
	}
	public float width(String text, float size) {
		return font.width(text) * scale(size) / k;
	}
	public void right(String text, float x, float y, float size, int color) {
		text(text, x - width(text, size), y, size, color);
	}
	public void middle(String text, float x, float y, float size, int color) {
		text(text, x - width(text, size) / 2, y, size, color);
	}
	public String fit(String text, float room, float size) {
		if (width(text, size) <= room) return text;
		return font.plainSubstrByWidth(text, (int) ((room - width("...", size)) * k / scale(size))) + "...";
	}
	public void sprite(Identifier sprite, float x, float y, float size) {
		Game.sprite(g, sprite, px(x), px(y), px(size));
	}
	public void sprite(Identifier sprite, float x, float y, float size, float alpha) {
		Game.sprite(g, sprite, px(x), px(y), px(size), alpha);
	}
	public void flame(net.minecraft.client.renderer.texture.TextureAtlasSprite sprite, float x, float y, float size) {
		Game.sprite(g, sprite, px(x), px(y), px(x + size) - px(x));
	}
	/** A whole picture, stretched to the box. */
	public void picture(Identifier name, float x, float y, float w, float h) {
		g.blit(name, px(x), px(y), px(x + w), px(y + h), 0, 1, 0, 1);
	}
	/** What is drawn until `unbox` uses the game's own 16 pixel boxes. */
	public void gameBox(float x, float y, float size) {
		g.pose().pushMatrix();
		g.pose().translate(px(x), px(y));
		g.pose().scale(size * k / 16);
	}
	public void unbox() {
		g.pose().popMatrix();
	}

	public boolean over(float x, float y, float w, float h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}
	/** Pressed inside. The press is used up. */
	public boolean hit(float x, float y, float w, float h) {
		if (!pressed || !over(x, y, w, h)) return false;
		pressed = false;
		return true;
	}
	/** One inside another shows only what both share. */
	public void clip(float x, float y, float w, float h) {
		clips.push(new float[] { x, y, w, h });
		g.enableScissor(px(x), px(y), px(x + w), px(y + h));
	}
	public void unclip() {
		clips.pop();
		g.disableScissor();
	}
	/** A 3D picture. `slot` names its place, every place needs its own. */
	public void stage(Stage stage, Object slot, float x, float y, float w, float h) {
		int x0 = px(x), y0 = px(y), x1 = px(x + w), y1 = px(y + h);
		if (alpha <= 0 || x1 <= x0 || y1 <= y0) return;
		var pose = new org.joml.Matrix3x2f(g.pose());
		ScreenRectangle seen = null;
		for (float[] c : clips) {
			var one = new ScreenRectangle(px(c[0]), px(c[1]), px(c[2]), px(c[3])).transformMaxBounds(pose);
			seen = seen == null ? one : seen.intersection(one);
			if (seen == null) return;
		}
		var bounds = new ScreenRectangle(x0, y0, x1 - x0, y1 - y0).transformMaxBounds(pose);
		if (seen != null) bounds = seen.intersection(bounds);
		if (bounds != null) mc.gameRenderer.gameRenderState().guiRenderState.addPicturesInPictureState(new Stage.Shot(stage, slot, pose, x0, y0, x1, y1, alpha, seen, bounds));
	}
	public void gradient(float x, float y, float w, float h, int top, int bottom) {
		g.fillGradient(px(x), px(y), px(x + w), px(y + h), tone(top), tone(bottom));
	}

	/** Moves a value towards `goal`, the same on every frame rate. `time` is about how many seconds it takes. */
	public float move(Object key, float goal, float time) {
		float[] v = MOVING.get(key);
		if (v == null) MOVING.put(key, v = new float[] { goal });
		v[0] = MOTION.active() ? v[0] + (goal - v[0]) * (1 - (float) Math.exp(-seconds * 5 / time)) : goal;
		if (Math.abs(goal - v[0]) < 0.002f) v[0] = goal;
		return v[0];
	}
	public static void jump(Object key, float value) {
		MOVING.put(key, new float[] { value });
	}
	public static void forget() {
		MOVING.clear();
	}

	public boolean button(String label, float x, float y, float w, float h, boolean main) {
		float hover = move("b" + label, over(x, y, w, h) ? 1 : 0, 0.12f);
		box(x, y, w, h, main ? alpha(WHITE, 1 - 0.14f * hover) : alpha(WHITE, 0.1f + 0.08f * hover));
		middle(label, x + w / 2, y + h / 2, 3, main ? DARK : WHITE);
		return hit(x, y, w, h);
	}
	public void toggle(Object id, float x, float y, boolean on) {
		float t = move(id, on ? 1 : 0, 0.12f);
		box(x, y, 44, 24, alpha(WHITE, 0.22f + 0.78f * t));
		fill(x + 4 + 20 * t, y + 4, 16, 16, t > 0.5f ? DARK : WHITE);
	}
	public void lens(float x, float y, int color) {
		fill(x + 3, y, 9, 3, color);
		fill(x + 3, y + 12, 9, 3, color);
		fill(x, y + 3, 3, 9, color);
		fill(x + 12, y + 3, 3, 9, color);
		fill(x + 15, y + 15, 3, 3, color);
		fill(x + 18, y + 18, 3, 3, color);
	}
	/** How the player's crosshair looks right now. */
	public void crosshair(float x, float y) {
		loom.client.pvp.Crosshair.paint(g, px(x), px(y), k, alpha);
	}
	/** Loom's name, 128 wide. */
	public void mark(float x, float y, float woven) {
		Mark.draw(g, px(x), px(y), Math.max(1, px(4)), woven, alpha);
	}
	/** The player wants no animations. */
	public boolean still() {
		return !MOTION.active();
	}
	/** Two sliders, for settings. */
	public void sliders(float x, float y, int color) {
		fill(x, y + 4, 20, 3, color);
		fill(x + 12, y, 3, 11, color);
		fill(x, y + 15, 20, 3, color);
		fill(x + 5, y + 11, 3, 11, color);
	}
	public void plus(float x, float y, int color) {
		fill(x, y + 7, 17, 3, color);
		fill(x + 7, y, 3, 17, color);
	}
	public void cross(float x, float y, int color) {
		for (int i = 0; i < 5; i++) {
			fill(x + 3 * i, y + 3 * i, 4, 4, color);
			fill(x + 12 - 3 * i, y + 3 * i, 4, 4, color);
		}
	}
	public void chevron(float x, float y, boolean up, int color) {
		for (int i = 0; i < 4; i++) {
			float dy = (up ? 3 - i : i) * 3;
			fill(x - 12 + 3 * i, y - 6 + dy, 3, 3, color);
			fill(x + 9 - 3 * i, y - 6 + dy, 3, 3, color);
		}
	}
}
