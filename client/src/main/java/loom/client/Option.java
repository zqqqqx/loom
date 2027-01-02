package loom.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** One setting. Everything the menu, the search and the launcher know about it is in options.json. */
public class Option {
	public enum Type { TOGGLE, NUMBER, CHOICE, KEY, COLOR, TEXT, MACRO, BUTTON }

	public final String id, name, where, words;
	public final Type type;
	public final List<Option> options = new ArrayList<>();
	public List<String> choices = List.of();
	public double min, max = 1, step = 1, usual;
	public String unit = "", zero = "";
	/** The setting this one belongs to. It only counts while that one is on. */
	Option parent;
	private double value;
	/** What the player typed, for TEXT and MACRO. A macro also has a key, that is its number. */
	private String text = "";
	private List<String> parts = List.of();
	/** A grey example in an empty field. */
	public String hint = "";
	/** What a BUTTON does. */
	public Runnable run = () -> { };
	/** Said below the name, for example where it is not allowed. */
	public String note = "";
	/** Off because the server does not allow it, whatever the switch says. */
	private boolean blocked;
	/** Another mod in this pack does the same. Loom steps back, or everything would be there twice. */
	boolean taken;
	/** On, and so is everything above it. A plain field because features ask every frame. */
	private boolean active;

	public Option(String id, String name, String where, String words, Type type) {
		this.id = id;
		this.name = name;
		this.where = where;
		this.words = words;
		this.type = type;
	}

	/** The name below its feature, where "Zoom level" only has to say "Level". */
	public String shortName() {
		if (parent == null || !name.startsWith(parent.name + " ")) return name;
		String rest = name.substring(parent.name.length() + 1);
		return Character.toUpperCase(rest.charAt(0)) + rest.substring(1);
	}
	public final boolean active() {
		return active;
	}
	public final float number() {
		return (float) value;
	}
	public double get() {
		return value;
	}
	public void set(double v) {
		if (type == Type.NUMBER) v = Math.clamp(min + Math.round((v - min) / step) * step, min, max);
		if (type == Type.CHOICE) v = Math.clamp(v, 0, choices.size() - 1);
		value = v;
		refresh();
		Options.changed(this);
	}
	public String text() {
		return text;
	}
	/** The text at its commas, in lower case. Made once per change because the chat asks for every message. */
	public List<String> parts() {
		return parts;
	}
	public void text(String to) {
		text = to;
		parts = java.util.Arrays.stream(to.toLowerCase(Locale.ROOT).split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
		Options.changed(this);
	}
	/** Switched on by the player, whatever the server says. */
	boolean wanted() {
		return (type != Type.TOGGLE || value != 0) && (parent == null || parent.wanted());
	}
	public boolean blocked() {
		return blocked;
	}
	void block(boolean on) {
		blocked = on;
		refresh();
	}
	void refresh() {
		active = !blocked && !taken && (type != Type.TOGGLE || value != 0) && (parent == null || parent.active);
		options.forEach(Option::refresh);
	}

	/** Left and right arrow, or a click on something that only steps. */
	public void turn(int by) {
		switch (type) {
			case TOGGLE -> set(get() == 0 ? 1 : 0);
			case CHOICE -> set((get() + by + choices.size()) % choices.size());
			case NUMBER -> set(get() + by * step);
			default -> { }
		}
	}
	/** Where the slider stands, 0 to 1. */
	public double part() {
		return (get() - min) / (max - min);
	}
	public void setPart(double p) {
		set(min + p * (max - min));
	}
	public String shown() {
		return switch (type) {
			case NUMBER -> get() == 0 && !zero.isEmpty() ? zero : (step >= 1 ? Long.toString(Math.round(get())) : String.format(Locale.ROOT, step < 0.1 ? "%.2f" : "%.1f", get())) + unit;
			case CHOICE -> choices.get((int) get());
			case KEY, MACRO -> Keys.name((int) get());
			default -> "";
		};
	}
}
