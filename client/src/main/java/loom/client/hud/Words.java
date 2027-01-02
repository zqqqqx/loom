package loom.client.hud;

import loom.client.lyrics.Lyrics;
import loom.client.ui.Ui;

/** The lyrics, if they are on the screen and not in the world. */
final class Words extends HudPart {
	Words() {
		super("lyrics", 0.5f, 0, 0, 134);
	}
	@Override
	public boolean active() {
		return Lyrics.flat();
	}
	@Override
	public void add() {
		super.add();
		Lyrics.toScreen();
	}
	@Override
	public float width(boolean sample) {
		return sample || Lyrics.here() ? Lyrics.wide() * 3 : 0;
	}
	@Override
	public float height(boolean sample) {
		return Lyrics.high() * 3;
	}
	@Override
	protected boolean boxed() {
		return true;
	}
	@Override
	protected void draw(Ui ui, boolean sample) {
		ui.letters();
		Lyrics.part(ui.g, sample);
		ui.g.pose().popMatrix();
	}
}
