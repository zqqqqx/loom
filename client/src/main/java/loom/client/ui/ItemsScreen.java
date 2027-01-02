package loom.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import loom.client.Game;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Every item of the game to choose from. A click adds or removes it. */
public final class ItemsScreen extends Game.LoomScreen {
	private static final float W = 1060, H = 760, CELL = 76;
	private static final int ROW = 13;
	private record Thing(String id, String name, ItemStack stack) { }

	private final Screen before;
	private final Option list;
	private final Ui ui = new Ui();
	private final Field search = new Field(40);
	private final List<String> chosen;
	private final List<Thing> all = new ArrayList<>();
	private List<Thing> found;
	private float scroll;

	public ItemsScreen(Screen before, Option list) {
		super(list.name);
		this.before = before;
		this.list = list;
		chosen = new ArrayList<>(list.parts());
		for (var item : BuiltInRegistries.ITEM) {
			ItemStack stack = item == Items.AIR ? ItemStack.EMPTY : Props.stack(item);
			if (!stack.isEmpty()) all.add(new Thing(BuiltInRegistries.ITEM.getKey(item).toString(), stack.getHoverName().getString(), stack));
		}
		// What is chosen already comes first.
		all.sort(java.util.Comparator.comparing(t -> !chosen.contains(t.id)));
		found = all;
		search.focused = true;
		Ui.jump("items", 0);
	}
	/** The first few of a list, for a small picture of it. */
	static List<ItemStack> first(Option list, int most) {
		return BuiltInRegistries.ITEM.stream().filter(i -> list.parts().contains(BuiltInRegistries.ITEM.getKey(i).toString())).limit(most).map(Props::stack).filter(s -> !s.isEmpty()).toList();
	}

	@Override
	protected void draw(GuiGraphicsExtractor g) {
		ui.begin(g);
		float shown = ui.move("items", 1, 0.16f);
		ui.alpha = shown;
		ui.fill(0, 0, ui.w, ui.h, 0x80050608);
		float x = (ui.w - W) / 2, y = (ui.h - H) / 2 + 14 * (1 - shown);
		ui.box(x, y, W, H, Ui.PANEL);
		ui.text(list.name, x + 36, y + 56, 4, Ui.WHITE);
		ui.box(x + W - 36 - 420, y + 30, 420, 52, Ui.alpha(Ui.WHITE, search.focused ? 0.14f : 0.09f));
		search.draw(ui, x + W - 36 - 402, y + 56, 384, "Search", x + W - 36 - 420, 420);
		float top = y + 108, height = H - 108 - 96, left = x + (W - ROW * CELL) / 2, room = (found.size() + ROW - 1) / ROW * CELL;
		scroll = Math.clamp(scroll, 0, Math.max(0, room - height));
		float from = top - ui.move("itemscroll", scroll, 0.1f);
		boolean inside = ui.over(x, top, W, height);
		Thing under = null;
		ui.clip(x + 12, top, W - 24, height);
		for (int i = Math.max(0, (int) ((top - from) / CELL) * ROW); i < found.size() && from + i / ROW * CELL < top + height; i++) {
			Thing t = found.get(i);
			float cx = left + i % ROW * CELL, cy = from + i / ROW * CELL;
			boolean on = chosen.contains(t.id), over = inside && ui.over(cx, cy, CELL, CELL);
			if (over) under = t;
			ui.box(cx + 4, cy + 4, CELL - 8, CELL - 8, Ui.alpha(Ui.WHITE, on ? 0.28f : over ? 0.16f : 0.05f));
			if (on) ui.frame(cx + 4, cy + 4, CELL - 8, CELL - 8, Ui.WHITE);
			ui.gameBox(cx + 14, cy + 14, 48);
			ui.g.fakeItem(t.stack, 0, 0);
			ui.unbox();
			if (over && ui.hit(cx, cy, CELL, CELL)) {
				if (!chosen.remove(t.id)) chosen.add(t.id);
				list.text(String.join(", ", chosen));
			}
		}
		ui.unclip();
		if (found.isEmpty()) ui.middle(all.isEmpty() ? "Join a world first" : "Nothing found", x + W / 2, top + height / 2, 3, Ui.FAINT);
		ui.text(ui.fit(under != null ? under.name : chosen.isEmpty() ? "Click what should get a beam" : chosen.size() + " chosen", 560, 3), x + 36, y + H - 48, 3, under != null ? Ui.WHITE : Ui.GREY);
		if (!chosen.isEmpty() && ui.button("Remove all", x + W - 36 - 150 - 212, y + H - 74, 200, 52, false)) {
			chosen.clear();
			list.text("");
		}
		if (ui.button("Done", x + W - 36 - 150, y + H - 74, 150, 52, true)) onClose();
		ui.end();
	}
	private void find() {
		String[] words = search.text().trim().toLowerCase(Locale.ROOT).split("\\s+");
		found = all.stream().filter(t -> java.util.Arrays.stream(words).allMatch(w -> t.name.toLowerCase(Locale.ROOT).contains(w) || t.id.contains(w))).toList();
		scroll = 0;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) ui.pressed = ui.down = true;
		return true;
	}
	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		ui.down = false;
		return true;
	}
	@Override
	public boolean mouseScrolled(double x, double y, double dx, double dy) {
		scroll -= (float) dy * CELL;
		return true;
	}
	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == InputConstants.KEY_ESCAPE) return super.keyPressed(event);
		search.focused = true;
		if (search.key(event)) find();
		return true;
	}
	@Override
	public boolean charTyped(CharacterEvent event) {
		search.focused = true;
		if (search.type(event)) find();
		return true;
	}
	@Override
	public void added() {
		super.added();
		minecraft.textInputManager().startTextInput(this);
	}
	@Override
	public void removed() {
		minecraft.textInputManager().stopTextInput(this);
		Options.save();
		super.removed();
	}
	@Override
	public boolean isPauseScreen() {
		return false;
	}
	@Override
	public void onClose() {
		minecraft.gui.setScreen(before);
	}
}
