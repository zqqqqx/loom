package loom.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import loom.client.Game;
import loom.client.Option;
import loom.client.Servers;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;

/** Before going to a server that forbids something that is switched on. */
public final class WarnScreen extends Game.LoomScreen {
	private static final float W = 860;
	private final Screen before;
	private final String address;
	private final List<Option> about;
	private final Runnable go;
	private final Ui ui = new Ui();

	public WarnScreen(Screen before, String address, List<Option> about, Runnable go) {
		super("Server rules");
		this.before = before;
		this.address = address;
		this.about = about;
		this.go = go;
		Ui.jump("warn", 0);
	}
	@Override
	protected void draw(GuiGraphicsExtractor g) {
		ui.begin(g);
		float shown = ui.move("warn", 1, 0.16f);
		ui.fill(0, 0, ui.w, ui.h, 0xFF0B0C0F);
		ui.alpha = shown;
		float h = 300 + about.size() * 44, x = (ui.w - W) / 2, y = (ui.h - h) / 2 + 14 * (1 - shown);
		ui.box(x, y, W, h, Ui.alpha(Ui.WHITE, 0.07f));
		ui.text(ui.fit(Servers.name(address) + " does not allow", W - 88, 4), x + 44, y + 60, 4, Ui.WHITE);
		float line = y + 118;
		for (Option o : about) {
			ui.fill(x + 46, line - 4, 8, 8, 0xFFFFD479);
			ui.text(o.name, x + 72, line, 3, Ui.WHITE);
			line += 44;
		}
		ui.text("You could be banned. Loom remembers your choice for this server.", x + 44, line + 14, 2, Ui.FAINT);
		float by = y + h - 96;
		if (ui.button("Turn off there", x + 44, by, 270, 56, true)) answer(true);
		if (ui.button("Keep on", x + 330, by, 190, 56, false)) answer(false);
		if (ui.button("Back", x + W - 44 - 150, by, 150, 56, false)) onClose();
		ui.end();
	}
	private void answer(boolean off) {
		Servers.decide(address, about, off);
		minecraft.gui.setScreen(before);
		go.run();
	}
	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) ui.pressed = true;
		return true;
	}
	@Override
	public void onClose() {
		minecraft.gui.setScreen(before);
	}
}
