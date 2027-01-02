package loom.client.hud;

import java.util.Comparator;
import java.util.List;
import loom.client.Option;
import loom.client.Options;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;

/** The list servers show on the right, in Loom's look and movable. */
public final class Board extends HudPart {
	private static final Option ON = Options.get("board"), NUMBERS = Options.get("board.numbers"), OFF = Options.get("board.off");
	private static final float LINE = 28, SIDE = 16;
	private record Line(Component name, Component score) { }
	private record Shown(Component title, List<Line> lines, float width) { }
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
		float w = font.width(title);
		for (Line l : lines) w = Math.max(w, font.width(l.name) + (l.score == null ? 0 : font.width(l.score) + 8));
		return new Shown(title, lines, w * 3 + 2 * SIDE);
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
		return s == null ? 0 : s.width;
	}
	@Override
	public float height(boolean sample) {
		Shown s = shown(sample);
		return s == null ? 0 : (s.lines.size() + 1) * LINE + 2 * SIDE;
	}
	@Override
	protected boolean boxed() {
		return true;
	}
	@Override
	protected void draw(Ui ui, boolean sample) {
		Shown s = shown(sample);
		if (back() > 0) ui.box(0, 0, s.width, height(sample), Ui.alpha(0xFF090A0C, back()));
		ui.line(s.title, (s.width - ui.width(s.title, 3)) / 2, SIDE + 10, 3, color());
		float y = SIDE + LINE + 14;
		for (Line l : s.lines) {
			ui.line(l.name, SIDE, y, 3, color());
			if (l.score != null) ui.line(l.score, s.width - SIDE - ui.width(l.score, 3), y, 3, color());
			y += LINE;
		}
	}
}
