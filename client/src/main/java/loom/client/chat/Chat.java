package loom.client.chat;

import com.google.common.collect.MapMaker;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import loom.client.Game;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.objects.PlayerSprite;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.component.ResolvableProfile;

/** Everything Loom does with a message before it is shown. What is sent never changes. */
public final class Chat {
	private static final Option ON = Options.get("chat");
	private static final Option ME = Options.get("me"), AT = Options.get("me.at"), BOLD = Options.get("me.bold"), COLOR = Options.get("me.color"), PLING = Options.get("me.sound");
	private static final Option WORDS = Options.get("words"), LIST = Options.get("words.list"), PLAYERS = Options.get("words.players"), TONE = Options.get("words.color"), SOUND = Options.get("words.sound");
	private static final Option HIDE = Options.get("hide"), HIDDEN = Options.get("hide.list"), IGNORED = Options.get("hide.players");
	private static final Option HEADS = Options.get("heads"), STACK = Options.get("stack"), TIMES = Options.get("times"), SECONDS = Options.get("times.seconds"), HISTORY = Options.get("history");
	private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("HH:mm "), LONG = DateTimeFormatter.ofPattern("HH:mm:ss ");

	public enum Tab { ALL, PLAYERS, SERVER, MENTIONS, HIDDEN }
	/** What is known about a message besides its text. */
	private record Info(String plain, boolean player, boolean mention, boolean hidden) { }
	/** One part of a text that looks the same. */
	record Piece(Style style, String text) { }

	/** By the very object, because two messages can say the same. Goes away together with the message. */
	private static final Map<Component, Info> KNOWN = new MapMaker().weakKeys().makeMap();
	public static Tab tab = Tab.ALL;
	/** What is searched for, in lower case. Empty shows everything. */
	public static String search = "";
	private static String last = "";
	/** The last message that was not hidden, as it is shown. */
	private static Component shownLast;
	private static int times;

	private Chat() { }

	public static int limit(int usual) {
		return HISTORY.active() ? 10_000 : usual;
	}

	/** Changes a new message. `remove` takes away the one it replaces. */
	public static Component arrived(Component text, Consumer<Component> remove) {
		if (!ON.active()) return text;
		List<Piece> pieces = new ArrayList<>();
		Game.parts(text, (style, s) -> pieces.add(new Piece(style, s)));
		var plain = new StringBuilder();
		pieces.forEach(p -> plain.append(p.text));
		String all = plain.toString(), low = all.toLowerCase(Locale.ROOT);
		var mc = Minecraft.getInstance();
		PlayerInfo sender = sender(low);
		String from = sender == null ? "" : sender.getProfile().name().toLowerCase(Locale.ROOT), me = mc.getUser().getName();
		boolean mine = from.equals(me.toLowerCase(Locale.ROOT));
		boolean hidden = HIDE.active() && !mine && (contains(low, HIDDEN.parts()) || IGNORED.parts().contains(from));

		boolean named = false, marked = false;
		List<Piece> shown = pieces;
		if (ME.active() && !mine && !hidden) {
			Style style = Style.EMPTY.withColor((int) (long) COLOR.get() & 0xFFFFFF).withBold(BOLD.active());
			shown = replace(pieces, all, List.of(me), true, style, AT.active() ? "@" + me : null);
			named = shown != pieces;
		}
		if (WORDS.active() && !mine && !hidden) {
			Style style = Style.EMPTY.withColor((int) (long) TONE.get() & 0xFFFFFF);
			if (PLAYERS.parts().contains(from)) {
				shown = shown.stream().map(p -> new Piece(p.style.applyTo(Style.EMPTY).withColor(style.getColor()), p.text)).toList();
				marked = true;
			} else if (!LIST.parts().isEmpty()) {
				List<Piece> before = shown;
				shown = replace(before, join(before), LIST.parts(), false, style, null);
				marked = shown != before;
			}
		}
		if (named && PLING.active() || marked && SOUND.active()) Game.sound(SoundEvents.NOTE_BLOCK_PLING, 2, 0.25f);

		// Only what stands directly above counts as a repetition.
		boolean again = STACK.active() && !hidden && !all.isBlank() && all.equals(last);
		if (!hidden) {
			times = again ? times + 1 : 1;
			last = all;
		}
		if (again && shownLast != null) remove.accept(shownLast);

		MutableComponent out = Component.empty();
		if (TIMES.active()) out.append(Component.literal(LocalTime.now().format(SECONDS.active() ? LONG : SHORT)).withColor(0x8A8B8E));
		if (HEADS.active() && sender != null) out.append(Component.object(new PlayerSprite(ResolvableProfile.createResolved(sender.getProfile()), true))).append(" ");
		shown.forEach(p -> out.append(Component.literal(p.text).withStyle(p.style)));
		if (again) out.append(Component.literal(" (" + times + ")").withColor(0x8A8B8E));
		if (!hidden) shownLast = out;
		KNOWN.put(out, new Info(all, sender != null, named || marked, hidden));
		return out;
	}
	private static String join(List<Piece> pieces) {
		var s = new StringBuilder();
		pieces.forEach(p -> s.append(p.text));
		return s.toString();
	}
	private static boolean contains(String low, List<String> words) {
		for (String w : words) if (low.contains(w)) return true;
		return false;
	}

	/** The player who wrote it: a name from the list of players before the first `:`, `>` or `»`. Servers format chat in their own way, so there is nothing better. */
	private static PlayerInfo sender(String low) {
		var connection = Minecraft.getInstance().getConnection();
		if (connection == null) return null;
		int end = low.length();
		for (char c : new char[] { ':', '>', '»', '→' }) {
			int i = low.indexOf(c, 1);
			if (i > 0) end = Math.min(end, i);
		}
		// "[Name] text" is how the game itself shows /say.
		if (end == low.length()) end = low.indexOf(']') + 1;
		if (end <= 0 || end > 80) return null;
		PlayerInfo best = null;
		int length = 0;
		for (PlayerInfo p : connection.getOnlinePlayers()) {
			String name = p.getProfile().name();
			if (name.length() > length && find(low, name.toLowerCase(Locale.ROOT), 0, end, true) >= 0) {
				best = p;
				length = name.length();
			}
		}
		return best;
	}

	/** Where `word` starts between `from` and `to`, or -1. A whole word does not touch other letters. */
	static int find(String low, String word, int from, int to, boolean whole) {
		for (int i = from; (i = low.indexOf(word, i)) >= 0 && i + word.length() <= to; i++) {
			if (!whole || (i == 0 || !letter(low.charAt(i - 1))) && (i + word.length() == low.length() || !letter(low.charAt(i + word.length())))) return i;
		}
		return -1;
	}
	private static boolean letter(char c) {
		return Character.isLetterOrDigit(c) || c == '_';
	}

	/** Gives every place where a word stands another look, and another text if `with` is not null. Returns the same list if there is none. */
	static List<Piece> replace(List<Piece> pieces, String all, List<String> words, boolean whole, Style style, String with) {
		String low = all.toLowerCase(Locale.ROOT);
		List<int[]> places = new ArrayList<>();
		for (int at = 0; at < low.length(); ) {
			int best = -1, length = 0;
			for (String w : words) {
				int i = find(low, w.toLowerCase(Locale.ROOT), at, low.length(), whole);
				if (i >= 0 && (best < 0 || i < best)) {
					best = i;
					length = w.length();
				}
			}
			if (best < 0) break;
			// "@Name" is already what it would become.
			boolean has = with != null && best > 0 && low.charAt(best - 1) == '@';
			places.add(new int[] { has ? best - 1 : best, best + length });
			at = best + length;
		}
		// Lower case can have another length in a few languages, then the places would be wrong.
		if (places.isEmpty() || low.length() != all.length()) return pieces;
		List<Piece> out = new ArrayList<>();
		int start = 0, next = 0;
		for (Piece p : pieces) {
			int end = start + p.text.length(), at = start;
			while (next < places.size() && places.get(next)[0] < end) {
				int[] place = places.get(next);
				if (place[0] >= start) {
					if (place[0] > at) out.add(new Piece(p.style, all.substring(at, place[0])));
					out.add(new Piece(style.applyTo(p.style), with == null ? all.substring(place[0], place[1]) : with));
				}
				at = Math.min(end, Math.max(at, place[1]));
				if (place[1] > end) break;
				next++;
			}
			if (at < end) out.add(new Piece(p.style, all.substring(at, end)));
			start = end;
		}
		return out;
	}

	/** Whether the open tab and the search show a message. */
	public static boolean shows(GuiMessage m) {
		// Also what was hidden before comes back, and a chosen tab no longer counts.
		if (!ON.active()) return true;
		Info i = KNOWN.get(m.content());
		if (i == null) return tab == Tab.ALL && search.isEmpty();
		boolean fits = switch (tab) {
			case ALL -> !i.hidden;
			case PLAYERS -> i.player && !i.hidden;
			case SERVER -> !i.player && !i.hidden;
			case MENTIONS -> i.mention && !i.hidden;
			case HIDDEN -> i.hidden;
		};
		return fits && (search.isEmpty() || i.plain.toLowerCase(Locale.ROOT).contains(search));
	}
	/** The text as it was sent. */
	public static String plain(GuiMessage m) {
		Info i = KNOWN.get(m.content());
		return i == null ? m.content().getString() : i.plain;
	}
	public static void forget() {
		last = "";
		shownLast = null;
		times = 0;
	}
}
