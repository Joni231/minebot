package de.minebot.meteor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Gespeichert in .minecraft/config/minebot.json: Schalter "Steine einlagern" und der Stand der Mine. */
public final class MineConfig {
	public static MineConfig C = new MineConfig();
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public boolean steineEinlagern = false;

	// Stand der Mine (zum Fortsetzen)
	public boolean hatMine = false;
	public int startX, startY, startZ, richtung;
	public List<Integer> treppe = new ArrayList<>(); // x,y,z,x,y,z,...
	public int hauptLaenge, hauptZiel, abstand, seite, seitenLaenge;
	public String phase = "DESCEND";

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("minebot.json");
	}

	public static void load() {
		try {
			Path f = file();
			if (Files.exists(f)) {
				try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
					MineConfig c = GSON.fromJson(r, MineConfig.class);
					if (c != null) C = c;
				}
			}
		} catch (Exception ignored) {
			C = new MineConfig();
		}
		if (C.treppe == null) C.treppe = new ArrayList<>();
		if (C.phase == null) C.phase = "DESCEND";
	}

	public static void save() {
		try {
			Path f = file();
			Files.createDirectories(f.getParent());
			try (Writer w = Files.newBufferedWriter(f, StandardCharsets.UTF_8)) {
				GSON.toJson(C, w);
			}
		} catch (Exception ignored) {
		}
	}
}
