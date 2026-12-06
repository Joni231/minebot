package de.minebot.meteor;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Fenster nach Druck auf M: neu starten, fortsetzen, Steine einlagern an/aus. */
public class MineScreen extends Screen {
	public MineScreen() {
		super(Component.literal("Mining-Bot"));
	}

	@Override
	protected void init() {
		MineConfig c = MineConfig.C;
		int cx = this.width / 2;
		int y = 70;
		this.addRenderableWidget(Button.builder(Component.literal("Neue Mine – hier starten, in Blickrichtung"), b -> {
			this.onClose();
			Miner.INSTANCE.startNew();
		}).pos(cx - 130, y).size(260, 20).build());
		y += 24;
		Button resume = Button.builder(Component.literal("Gespeicherte Mine fortsetzen"), b -> {
			this.onClose();
			Miner.INSTANCE.resume();
		}).pos(cx - 130, y).size(260, 20).build();
		resume.active = Miner.INSTANCE.canResume(this.minecraft.player);
		this.addRenderableWidget(resume);
		y += 24;
		this.addRenderableWidget(Button.builder(Component.literal(stoneText()), b -> {
			c.steineEinlagern = !c.steineEinlagern;
			MineConfig.save();
			b.setMessage(Component.literal(stoneText()));
		}).pos(cx - 130, y).size(260, 20).build());
		this.addRenderableWidget(Button.builder(Component.literal("Abbrechen"), b -> this.onClose())
			.pos(cx - 60, this.height - 28).size(120, 20).build());
	}

	private static String stoneText() {
		return "Steine einlagern: " + (MineConfig.C.steineEinlagern ? "AN" : "AUS (liegen lassen)");
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		MineConfig c = MineConfig.C;
		int cx = this.width / 2;
		graphics.centeredText(this.font, "Mining-Bot", cx, 12, 0xFFFFFFFF);
		graphics.centeredText(this.font, "Kisten direkt neben den Startpunkt stellen. Während der Bot läuft: M = Stopp.", cx, 28, 0xFFAAAAAA);
		if (c.hatMine) {
			String s = "Gespeicherte Mine: Start bei X " + c.startX + "  Y " + c.startY + "  Z " + c.startZ;
			if (!Miner.INSTANCE.canResume(this.minecraft.player)) s += "  (zum Fortsetzen dorthin gehen)";
			graphics.centeredText(this.font, s, cx, 46, 0xFFFFFFFF);
		} else {
			graphics.centeredText(this.font, "Noch keine Mine gespeichert.", cx, 46, 0xFFAAAAAA);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
