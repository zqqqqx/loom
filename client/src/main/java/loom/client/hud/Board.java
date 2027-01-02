package loom.client.hud;

import java.util.Comparator;
import java.util.List;
import loom.client.Option;
import loom.client.Options;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;

/** The list servers show on the right, in Loom's look and movable. */
public final class Board extends HudPart {
	private static final Option ON = Options.get("board"), NUMBERS = Options.get("board.numbers"), OFF = Options.get("board.off");
	/** In pixels of the font. Servers build frames out of one strip per line, they only fit together at Minecraft's own height. */
	private static final int LINE = 9, SIDE = 5;
	private record Line(Component name, Component score) { }
	/** `seen` is everything that is drawn, measured from the corner of the text. `framed` means that the server brings its own background. */
	private record Shown(Component title, List<Line> lines, int text, ScreenRectangle seen, boolean framed) { }
	private Shown now, sample;
	private int tick = -1;

	Board() {
		super("board", 1, 0.5f, -12, 0);
	}
	/** Minecraft's own list is not drawn then. */
	public static boolean replaces() {
		return ON.active();
	}

	private static Objective objective() {
		var mc = Minecraft.getInstance();
		if (mc.level == null) return null;
		var board = mc.level.getScoreboard();
		PlayerTeam team = board.getPlayersTeam(mc.player.getScoreboardName());
		if (team != null && team.getColor().isPresent()) {
			Objective own = board.getDisplayObjective(team.getColor().get().displaySlot());
			if (own != null) return own;
		}
		return board.getDisplayObjective(DisplaySlot.SIDEBAR);
	}
	private static Shown made(Component title, List<Line> lines) {
		var font = Minecraft.getInstance().font;
		int w = font.width(title);
		for (Line l : lines) w = Math.max(w, font.width(l.name) + (l.score == null || font.width(l.score) == 0 ? 0 : font.width(l.score) + font.width(": ")));
		// Logos and frames are letters too, often far outside of the width their text claims to have.
		var head = drawn(title, (w - font.width(title)) / 2, 0);
		ScreenRectangle body = null;
		for (int i = 0; i < lines.size(); i++) {
			Line l = lines.get(i);
			body = both(body, drawn(l.name, 0, (i + 1) * LINE));
			if (l.score != null) body = both(body, drawn(l.score, w - font.width(l.score), (i + 1) * LINE));
		}
		int high = (lines.size() + 1) * LINE;
		var box = new ScreenRectangle(-SIDE, -SIDE, w + 2 * SIDE, high + 2 * SIDE);
		boolean framed = body != null && (body.left() < box.left() || body.right() > box.right()) || head != null && head.bottom() > Math.max(high / 2, 2 * LINE);
		var all = both(head, body);
		return new Shown(title, lines, w, framed ? all : both(box, all), framed);
	}
	private static ScreenRectangle drawn(Component text, int x, int y) {
		return Minecraft.getInstance().font.prepareText(text.getVisualOrderText(), x, y, -1, false, false, 0).bounds();
	}
	private static ScreenRectangle both(ScreenRectangle a, ScreenRectangle b) {
		if (a == null || b == null) return a == null ? b : a;
		int x = Math.min(a.left(), b.left()), y = Math.min(a.top(), b.top());
		return new ScreenRectangle(x, y, Math.max(a.right(), b.right()) - x, Math.max(a.bottom(), b.bottom()) - y);
	}
	private Shown shown(boolean example) {
		if (example) {
			if (sample == null) sample = made(Component.literal("Server"), List.of(new Line(Component.literal("Players: 128"), null), new Line(Component.literal("Kills: 12"), null), new Line(Component.literal("Coins: 2,450"), null), new Line(Component.literal("play.example.net"), null)));
			return sample;
		}
		int at = Minecraft.getInstance().gui.hud.getGuiTicks();
		if (at == tick) return now;
		tick = at;
		Objective o = OFF.active() ? null : objective();
		if (o == null) return now = null;
		var board = o.getScoreboard();
		var format = o.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT);
		// The same order as in Minecraft: by points, then by name.
		var order = Comparator.comparing(PlayerScoreEntry::value).reversed().thenComparing(PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER);
		var lines = board.listPlayerScores(o).stream().filter(s -> !s.isHidden()).sorted(order).limit(15)
			.map(s -> new Line(PlayerTeam.formatNameForTeam(board.getPlayersTeam(s.owner()), s.ownerName()), NUMBERS.active() ? null : s.formatValue(format))).toList();
		return now = made(o.getDisplayName(), lines);
	}

	@Override
	public float width(boolean sample) {
		Shown s = shown(sample);
		return s == null ? 0 : s.seen.width() * 3;
	}
	@Override
	public float height(boolean sample) {
		Shown s = shown(sample);
		return s == null ? 0 : s.seen.height() * 3;
	}
	@Override
	protected boolean boxed() {
		return true;
	}
	@Override
	protected void draw(Ui ui, boolean sample) {
		Shown s = shown(sample);
		int x = -s.seen.left(), y = -s.seen.top();
		if (back() > 0 && !s.framed) ui.box((x - SIDE) * 3, (y - SIDE) * 3, (s.text + 2 * SIDE) * 3, ((s.lines.size() + 1) * LINE + 2 * SIDE) * 3, Ui.alpha(0xFF090A0C, back()));
		var font = Minecraft.getInstance().font;
		// A shadow or another color would also change the server's pictures.
		int color = s.framed ? Ui.WHITE : color();
		ui.shadow &= !s.framed;
		// All in one go: lines that are rounded one by one leave gaps in other sizes.
		ui.letters();
		ui.letter(s.title, x + (s.text - font.width(s.title)) / 2, y, color);
		for (Line l : s.lines) {
			y += LINE;
			ui.letter(l.name, x, y, color);
			if (l.score != null) ui.letter(l.score, x + s.text - font.width(l.score), y, color);
		}
		ui.g.pose().popMatrix();
	}
}
