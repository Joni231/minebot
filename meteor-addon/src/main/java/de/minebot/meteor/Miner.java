package de.minebot.meteor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Strip-Mining-Bot.
 * Ablauf: Treppe auf Y -58 -> Hauptgang (je 10 Blöcke) -> alle 4 Blöcke ein Seitentunnel 200 links und 200 rechts.
 * Erze werden immer komplett abgebaut. Inventar voll -> zurück zu den Kisten am Startpunkt, einlagern, weiter.
 */
public final class Miner {
	public static final Miner INSTANCE = new Miner();

	static final int TARGET_Y = -58;      // beste Diamant-Höhe (Füße)
	static final int SEGMENT = 10;        // Hauptgang wird in 10er-Schritten gegraben
	static final int SPACING = 4;         // oxxxo: 3 Blöcke zwischen zwei Tunneln
	static final int BRANCH_LEN = 200;    // Länge eines Seitentunnels
	static final int KEEP_BLOCKS = 64;    // so viele Blöcke behält er immer (Boden bauen, Lava abdecken)
	static final int MIN_DURA = 30;       // Werkzeuge nie unter diese Haltbarkeit benutzen
	static final int HOME_DURA = 8;       // auf dem Heimweg (alle abgenutzt) notfalls bis hierhin
	private static final Set<String> PEACEFUL = Set.of("enderman", "zombified_piglin", "piglin");
	private static final Set<String> RANGED = Set.of("skeleton", "stray", "bogged", "pillager");
	private static final Set<String> XP_ORES = Set.of("coal", "redstone", "lapis", "diamond", "emerald", "nether_quartz", "nether_gold");
	private static final Set<String> CONTAINERS = Set.of("chest", "trapped_chest", "barrel");

	enum Phase { DESCEND, MAIN, BRANCH, RETURN, HOME, DEPOSIT, BACK }

	enum Step { DONE, WORKING, BLOCKED }

	private static final class Fetch {
		int itemId, stage, need, dug, wait, ticks;
		boolean back;
		BlockPos base, ret;
		Direction d;
	}

	final Random rnd = new Random();
	final Ctl ctl = new Ctl();
	boolean active;
	String status = "";
	int tick, oresMined;

	// ---- Stand der Mine (wird gespeichert) ----
	BlockPos start;
	Direction dir = Direction.NORTH;
	final List<BlockPos> stairs = new ArrayList<>();
	int mainLen, mainTarget, offset, side, branchLen;
	Phase phase = Phase.DESCEND, resumePhase = Phase.DESCEND;

	// ---- Laufzeit ----
	final Deque<BlockPos> path = new ArrayDeque<>();
	BlockPos miningPos, lastOrePos, placeTarget;
	int miningTicks, placeTicks, stuckTicks, saveCounter;
	Vec3 lastPos;
	Predicate<ItemStack> eating;
	int eatTicks, eatStartCount = -1, nextEatCheck;
	boolean picksWorn, lastOreXp;
	int orbTicks;
	List<BlockPos> pocket;
	BlockPos pocketBase;
	int pocketTicks;
	Fetch fetch;
	final Set<Integer> skipItems = new HashSet<>();
	int rangedHold, rangedCooldownUntil;
	final List<BlockPos> chests = new ArrayList<>();
	final Set<BlockPos> fullChests = new HashSet<>();
	BlockPos openChest;
	int depStage, depTicks, lastQuickSlot = -1, lastQuickCount;

	private Miner() {
	}

	public boolean isActive() {
		return active;
	}

	// =====================================================================
	// Start / Fortsetzen / Stopp
	// =====================================================================

	public void startNew() {
		LocalPlayer p = Util.mc().player;
		if (p == null) return;
		start = p.blockPosition().immutable();
		dir = p.getDirection();
		stairs.clear();
		mainLen = 0;
		mainTarget = SEGMENT;
		offset = SPACING;
		side = 0;
		branchLen = 0;
		phase = start.getY() <= TARGET_Y ? Phase.MAIN : Phase.DESCEND;
		resetRuntime();
		active = true;
		toConfig();
		msg("Neue Mine Richtung " + dirName(dir) + ". Kisten bitte direkt neben diesen Startpunkt stellen. M = Stopp.");
	}

	public boolean canResume(LocalPlayer p) {
		MineConfig c = MineConfig.C;
		if (!c.hatMine || p == null) return false;
		Vec3 s = Vec3.atBottomCenterOf(new BlockPos(c.startX, c.startY, c.startZ));
		return p.position().distanceTo(s) <= 5.0;
	}

	public void resume() {
		LocalPlayer p = Util.mc().player;
		if (p == null || !canResume(p)) return;
		fromConfig();
		resetRuntime();
		resumePhase = phase;
		phase = Phase.BACK;
		path.add(start);
		path.addAll(backPath());
		active = true;
		msg("Fortsetzen – laufe zurück zur letzten Stelle.");
	}

	public void stop(String reason) {
		Minecraft mc = Util.mc();
		LocalPlayer p = mc.player;
		boolean was = active;
		active = false;
		ctl.releaseAll(mc);
		if (p != null && mc.gameMode != null) {
			if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
			if (p.isUsingItem()) mc.gameMode.releaseUsingItem(p);
			if (p.containerMenu != p.inventoryMenu) p.closeContainer();
		}
		if (start != null) toConfig();
		if (was) msg(reason);
	}

	private void resetRuntime() {
		path.clear();
		miningPos = lastOrePos = placeTarget = null;
		miningTicks = placeTicks = stuckTicks = 0;
		eating = null;
		eatStartCount = -1;
		picksWorn = false;
		orbTicks = 0;
		pocket = null;
		fetch = null;
		skipItems.clear();
		rangedHold = 0;
		chests.clear();
		fullChests.clear();
		depStage = 0;
	}

	// =====================================================================
	// Haupt-Tick
	// =====================================================================

	public void tick(Minecraft mc) {
		if (!active) return;
		LocalPlayer p = mc.player;
		if (p == null || mc.level == null || mc.gameMode == null) {
			active = false;
			return;
		}
		tick++;
		if (p.isDeadOrDying()) {
			stop("Du bist gestorben – Bot aus. Über das Meteor-Modul kannst du später fortsetzen.");
			return;
		}
		boolean ourChest = phase == Phase.DEPOSIT && p.containerMenu != p.inventoryMenu;
		if (mc.gui.screen() != null && !ourChest) { // Chat, Pause-Menü o. Ä. offen -> pausieren
			ctl.releaseAll(mc);
			if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
			status = "Pause (Menü offen)";
			return;
		}
		ctl.clear();
		try {
			work(mc, p);
		} catch (RuntimeException ignored) {
		}
		if (active) ctl.apply(mc);
		if (++saveCounter >= 200) {
			saveCounter = 0;
			toConfig();
		}
	}

	private void work(Minecraft mc, LocalPlayer p) {
		if (phase == Phase.DEPOSIT) {
			deposit(mc, p);
			return;
		}
		if (fight(mc, p)) return;
		if (eating != null || needEat(p)) {
			eatStep(mc, p);
			return;
		}
		if (collectXp(mc, p)) return;
		if (!picksWorn && phase != Phase.HOME && phase != Phase.BACK && allPicksWorn()) {
			picksWorn = true;
			goHome("Alle Spitzhacken unter " + MIN_DURA + " Haltbarkeit");
			return;
		}
		if (phase == Phase.HOME || phase == Phase.BACK) {
			travel(mc, p);
			return;
		}
		if (pocket != null) {
			dump(mc, p);
			return;
		}
		if (fetch != null) {
			fetchStep(mc, p);
			return;
		}
		if (mineOres(mc, p)) return;
		if (startFetch(p)) return;
		if (inventoryCheck(p)) return;
		switch (phase) {
			case DESCEND -> descend(mc, p);
			case MAIN -> mainStep(mc, p);
			case BRANCH -> branchStep(mc, p);
			case RETURN -> returnStep(mc, p);
			default -> {
			}
		}
	}

	// =====================================================================
	// Geometrie
	// =====================================================================

	BlockPos m0() {
		return stairs.isEmpty() ? start : stairs.get(stairs.size() - 1);
	}

	BlockPos mainCell(int k) {
		return m0().relative(dir, k);
	}

	Direction branchDir() {
		return side == 0 ? dir.getCounterClockWise() : dir.getClockWise();
	}

	BlockPos branchCell(int j) {
		return mainCell(offset).relative(branchDir(), j);
	}

	/** Weg vom aktuellen Arbeitsplatz zurück zum Startpunkt. */
	List<BlockPos> homePath(Phase from) {
		List<BlockPos> w = new ArrayList<>();
		if (from == Phase.BRANCH || from == Phase.RETURN) w.add(mainCell(Math.min(offset, mainLen)));
		if (from != Phase.DESCEND) w.add(m0());
		for (int i = stairs.size() - 2; i >= 0; i--) w.add(stairs.get(i));
		w.add(start);
		return w;
	}

	/** Weg vom Startpunkt zurück an die Arbeit. */
	List<BlockPos> backPath() {
		List<BlockPos> w = new ArrayList<>(stairs);
		switch (resumePhase) {
			case MAIN -> {
				if (mainLen > 0) w.add(mainCell(mainLen));
			}
			case BRANCH -> {
				w.add(mainCell(Math.min(offset, mainLen)));
				if (offset <= mainLen && branchLen > 0) w.add(branchCell(branchLen));
			}
			case RETURN -> w.add(mainCell(Math.min(offset, mainLen)));
			default -> {
			}
		}
		return w;
	}

	static boolean at(LocalPlayer p, BlockPos pos) {
		double dx = pos.getX() + 0.5 - p.getX(), dz = pos.getZ() + 0.5 - p.getZ();
		return dx * dx + dz * dz < 0.45 * 0.45 && Math.abs(p.getY() - pos.getY()) < 0.6;
	}

	// =====================================================================
	// Phasen
	// =====================================================================

	/** Treppe nach unten bis Y -58. */
	private void descend(Minecraft mc, LocalPlayer p) {
		BlockPos cur = m0();
		status = "Treppe nach unten (Y " + cur.getY() + " → " + TARGET_Y + ")";
		if (cur.getY() <= TARGET_Y) {
			phase = Phase.MAIN;
			toConfig();
			msg("Auf Y " + cur.getY() + " angekommen – jetzt der Hauptgang.");
			return;
		}
		if (!at(p, cur)) {
			walkTo(mc, p, cur);
			return;
		}
		BlockPos f = cur.relative(dir), down = f.below(), dd = down.below();
		for (BlockPos c : new BlockPos[]{f.above(), f}) {
			if (Util.lavaNear(c)) {
				stop("Lava auf dem Weg nach unten bei " + fmt(c) + " – Bot aus. Bitte an anderer Stelle oder in eine andere Richtung neu starten.");
				return;
			}
			if (!Util.isClear(c)) {
				if (Util.unbreakable(c)) {
					stop("Unzerstörbarer Block auf dem Weg nach unten – Bot aus.");
					return;
				}
				mineTick(mc, p, c);
				return;
			}
		}
		if (Util.isSupport(dd) || Util.isClear(down)) {
			// eine Stufe tiefer
			if (Util.isLava(down) || lavaNearExcept(down, Direction.DOWN)) {
				stop("Lava auf dem Weg nach unten bei " + fmt(down) + " – Bot aus. Bitte an anderer Stelle neu starten.");
				return;
			}
			if (!Util.isClear(down)) {
				if (Util.unbreakable(down)) {
					stop("Unzerstörbarer Block auf dem Weg nach unten – Bot aus.");
					return;
				}
				mineTick(mc, p, down);
				return;
			}
			if (!Util.isSupport(dd)) {
				// Loch unter der nächsten Stufe: Boden bauen, sonst eben weiter
				if (!placeTick(mc, p, dd, true) && !placeTick(mc, p, down, true)) {
					stop("Loch auf dem Weg nach unten und keine Blöcke zum Zubauen – Bot aus.");
				}
				return;
			}
			if (walkTo(mc, p, down)) {
				stairs.add(down.immutable());
				toConfig();
			}
		} else if (walkTo(mc, p, f)) { // darunter Höhle: eben weiter
			stairs.add(f.immutable());
			toConfig();
		}
	}

	private void mainStep(Minecraft mc, LocalPlayer p) {
		if (mainLen >= mainTarget) {
			phase = Phase.BRANCH;
			branchLen = 0;
			toConfig();
			return;
		}
		status = "Hauptgang " + mainLen + "/" + mainTarget;
		BlockPos cur = mainCell(mainLen);
		if (!at(p, cur)) {
			walkTo(mc, p, cur);
			return;
		}
		Step s = digStep(mc, p, mainCell(mainLen + 1));
		if (s == Step.DONE) {
			mainLen++;
			toConfig();
		} else if (s == Step.BLOCKED) {
			stop("Hauptgang blockiert (Lava oder Loch ohne Blöcke) bei " + fmt(mainCell(mainLen + 1))
				+ " – Bot aus. Am besten ein Stück versetzt neu starten.");
		}
	}

	private void branchStep(Minecraft mc, LocalPlayer p) {
		if (offset > mainLen) { // nächster Tunnel liegt hinter dem Hauptgang-Ende -> Hauptgang verlängern
			mainTarget = mainLen + SEGMENT;
			phase = Phase.MAIN;
			toConfig();
			return;
		}
		status = "Tunnel " + (offset / SPACING) + (side == 0 ? " links " : " rechts ") + branchLen + "/" + BRANCH_LEN;
		BlockPos cur = branchCell(branchLen);
		if (!at(p, cur)) {
			walkTo(mc, p, cur);
			return;
		}
		if (branchLen >= BRANCH_LEN) {
			phase = Phase.RETURN;
			toConfig();
			return;
		}
		Step s = digStep(mc, p, branchCell(branchLen + 1));
		if (s == Step.DONE) {
			branchLen++;
			if (branchLen % 5 == 0) toConfig();
		} else if (s == Step.BLOCKED) {
			msg("Tunnel endet früher (Lava, Bedrock oder Loch) – weiter mit dem nächsten.");
			phase = Phase.RETURN;
			toConfig();
		}
	}

	private void returnStep(Minecraft mc, LocalPlayer p) {
		status = "Zurück zum Hauptgang";
		if (walkTo(mc, p, mainCell(offset))) {
			if (side == 0) {
				side = 1;
			} else {
				side = 0;
				offset += SPACING;
			}
			branchLen = 0;
			phase = Phase.BRANCH;
			toConfig();
		}
	}

	private void travel(Minecraft mc, LocalPlayer p) {
		if (path.isEmpty()) {
			if (phase == Phase.HOME) {
				phase = Phase.DEPOSIT;
				startDeposit();
			} else {
				phase = resumePhase;
				toConfig();
			}
			return;
		}
		status = phase == Phase.HOME ? "Weg zu den Kisten (" + path.size() + ")" : "Zurück an die Arbeit (" + path.size() + ")";
		if (walkTo(mc, p, path.peek())) path.poll();
	}

	private void goHome(String reason) {
		Minecraft mc = Util.mc();
		if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
		resumePhase = phase;
		path.clear();
		path.addAll(homePath(resumePhase));
		phase = Phase.HOME;
		toConfig();
		msg(reason + " – bringe alles zu den Kisten.");
	}

	// =====================================================================
	// Graben, Laufen, Bauen
	// =====================================================================

	/** Nächstes Gangstück (2 hoch) freigraben, Boden sichern, dann hinlaufen. */
	private Step digStep(Minecraft mc, LocalPlayer p, BlockPos n) {
		for (BlockPos c : new BlockPos[]{n.above(), n}) {
			if (Util.isLava(c)) { // Lava im Gang: abdecken, dann ist hier Schluss
				if (placeTick(mc, p, c, true) && placeTicks < 25) return Step.WORKING;
				return Step.BLOCKED;
			}
			if (!Util.isClear(c)) {
				if (Util.lavaNear(c) || Util.unbreakable(c)) return Step.BLOCKED;
				if (c.equals(miningPos) && miningTicks > 400) return Step.BLOCKED;
				mineTick(mc, p, c);
				return Step.WORKING;
			}
		}
		BlockPos sup = n.below();
		if (!Util.isSupport(sup)) {
			if (Util.state(sup).is(Blocks.COBWEB)) {
				mineTick(mc, p, sup);
				return Step.WORKING;
			}
			return placeTick(mc, p, sup, true) ? Step.WORKING : Step.BLOCKED;
		}
		return walkTo(mc, p, n) ? Step.DONE : Step.WORKING;
	}

	private void mineTick(Minecraft mc, LocalPlayer p, BlockPos pos) {
		BlockState s = Util.state(pos);
		if (!selectTool(s)) return;
		Util.Hit h = Util.breakHit(p.getEyePosition(), pos);
		float[] r = Util.rotationsTo(p.getEyePosition(), h.vec());
		Util.turn(p, rnd, r[0], r[1], 45f);
		if (Util.angle(p.getYRot(), p.getXRot(), r[0], r[1]) > 10f) return;
		if (!pos.equals(miningPos) || !mc.gameMode.isDestroying()) {
			if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
			mc.gameMode.startDestroyBlock(pos, h.side());
			if (!pos.equals(miningPos)) miningTicks = 0;
			miningPos = pos.immutable();
		}
		mc.gameMode.continueDestroyBlock(pos, h.side());
		p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), false);
		miningTicks++;
	}

	/** Schnellstes erlaubtes Werkzeug (nie unter der Mindest-Haltbarkeit). */
	private boolean selectTool(BlockState s) {
		Inventory in = Util.inv();
		int best = -1;
		float bestSpeed = 0f;
		int min = picksWorn ? HOME_DURA : MIN_DURA;
		int bestRem = -1;
		for (int i = 0; i < 36; i++) {
			ItemStack st = in.getItem(i);
			if (!Util.isTool(st) || !Util.durable(st, min)) continue;
			float sp = st.getDestroySpeed(s);
			int rem = st.isDamageableItem() ? Util.remaining(st) : Integer.MAX_VALUE;
			if (sp > bestSpeed || (sp == bestSpeed && sp > 0 && rem > bestRem)) {
				bestSpeed = sp;
				best = i;
				bestRem = rem;
			}
		}
		if (best < 0) return false;
		final ItemStack chosen = in.getItem(best);
		int slot = best < 9 ? best : Util.ensureHotbar(st -> st == chosen);
		if (slot < 0) return false;
		Util.select(slot);
		return true;
	}

	/** Block setzen. true = arbeitet noch / erledigt, false = geht nicht. */
	private boolean placeTick(Minecraft mc, LocalPlayer p, BlockPos target, boolean allowFluid) {
		if (!Util.replaceable(target, allowFluid)) return true;
		Util.Hit h = Util.placeHit(target, p.getEyePosition(), p.blockInteractionRange() - 0.3);
		if (h == null) return false;
		int slot = Util.ensureHotbar(Util::isPatch);
		if (slot < 0) return false;
		if (!target.equals(placeTarget)) {
			placeTarget = target.immutable();
			placeTicks = 0;
		}
		if (++placeTicks > 60) return false;
		if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
		float[] r = Util.rotationsTo(p.getEyePosition(), h.vec());
		Util.turn(p, rnd, r[0], r[1], 40f);
		if (Util.angle(p.getYRot(), p.getXRot(), r[0], r[1]) > 8f) return true;
		Util.select(slot);
		InteractionResult res = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(h.vec(), h.side(), h.pos(), false));
		if (res instanceof InteractionResult.Success) p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getInteractAnimation(), false);
		return true;
	}

	/** Zur Mitte eines Blocks laufen (ohne Sprinten – spart Essen). true = angekommen. */
	private boolean walkTo(Minecraft mc, LocalPlayer p, BlockPos target) {
		double dx = target.getX() + 0.5 - p.getX(), dz = target.getZ() + 0.5 - p.getZ();
		double hd = Math.sqrt(dx * dx + dz * dz);
		if (hd < 0.35 && Math.abs(p.getY() - target.getY()) < 0.6 && p.onGround()) {
			stuckTicks = 0;
			return true;
		}
		float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
		Util.turn(p, rnd, yaw, hd < 1.5 ? 25f : 10f, 30f);
		float diff = Math.abs(Mth.wrapDegrees(yaw - p.getYRot()));
		ctl.forward = diff < 35f && hd > 0.2;
		if (p.onGround() && ((target.getY() > p.getY() + 0.5 && hd < 1.6) || (p.horizontalCollision && ctl.forward))) ctl.jump = true;
		// Festgehangen (z. B. Kies nachgerutscht)? -> freigraben
		if (lastPos != null && p.position().distanceToSqr(lastPos) < 0.0004) stuckTicks++;
		else stuckTicks = 0;
		lastPos = p.position();
		if (stuckTicks > 30 && hd > 0.5) {
			BlockPos front = BlockPos.containing(p.getX() + dx / hd * 0.8, p.getY() + 0.1, p.getZ() + dz / hd * 0.8);
			for (BlockPos q : new BlockPos[]{front.above(), front}) {
				if (!Util.isClear(q) && !Util.lavaNear(q) && !Util.unbreakable(q)) {
					ctl.forward = false;
					ctl.jump = false;
					mineTick(mc, p, q);
					return false;
				}
			}
		}
		return false;
	}

	// =====================================================================
	// Erze und Drops
	// =====================================================================

	/** Sichtbare Erze in Reichweite abbauen – so wird die ganze Ader mitgenommen. */
	private boolean mineOres(Minecraft mc, LocalPlayer p) {
		if (lastOrePos != null && Util.isClear(lastOrePos)) {
			oresMined++;
			lastOrePos = null;
			if (lastOreXp) orbTicks = 30; // Erfahrung fliegt gleich heran
		}
		Vec3 eye = p.getEyePosition();
		double reach = p.blockInteractionRange() - 0.6;
		BlockPos feet = p.blockPosition();
		BlockPos target = null;
		if (lastOrePos != null && Util.isOre(Util.state(lastOrePos)) && eye.distanceTo(Vec3.atCenterOf(lastOrePos)) <= reach
			&& !(lastOrePos.equals(miningPos) && miningTicks > 400)) {
			target = lastOrePos;
		} else {
			double best = Double.MAX_VALUE;
			for (BlockPos q : BlockPos.betweenClosed(feet.offset(-5, -2, -5), feet.offset(5, 3, 5))) {
				BlockState s = Util.state(q);
				if (!Util.isOre(s)) continue;
				double d = eye.distanceTo(Vec3.atCenterOf(q));
				if (d > reach || d >= best) continue;
				if (q.equals(feet.below()) || !Util.exposed(q) || Util.lavaNear(q) || Util.unbreakable(q)) continue;
				if (q.getY() < feet.getY() && !Util.isSupport(q.below())) continue; // nicht in Höhlen fallen
				best = d;
				target = q.immutable();
			}
		}
		if (target == null) return false;
		lastOrePos = target;
		String oreId = Util.blockId(Util.state(target));
		lastOreXp = XP_ORES.stream().anyMatch(oreId::contains);
		status = "Erz: " + Util.state(target).getBlock().getName().getString();
		mineTick(mc, p, target);
		return true;
	}

	/** Liegt ein Drop (kein Stein) tiefer in der Wand, gräbt er sich kurz hin und holt ihn. */
	private boolean startFetch(LocalPlayer p) {
		if (phase != Phase.BRANCH && phase != Phase.MAIN) return false;
		if (Util.freeSlots() == 0) return false;
		Direction axis = phase == Phase.MAIN ? dir : branchDir();
		int len = phase == Phase.MAIN ? mainLen : branchLen;
		BlockPos t = phase == Phase.MAIN ? mainCell(mainLen) : branchCell(branchLen);
		if (!at(p, t)) return false;
		Direction perp = axis.getClockWise();
		for (ItemEntity it : Util.level().getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(6, 3, 6))) {
			if (skipItems.contains(it.getId()) || Util.isJunk(it.getItem())) continue;
			BlockPos c = it.blockPosition();
			int rx = c.getX() - t.getX(), rz = c.getZ() - t.getZ(), dy = c.getY() - t.getY();
			int along = rx * axis.getStepX() + rz * axis.getStepZ();
			int lat = rx * perp.getStepX() + rz * perp.getStepZ();
			if (along > 0 || lat == 0) continue; // vor uns oder im Gang: wird ohnehin eingesammelt
			double hx = it.getX() - p.getX(), hz = it.getZ() - p.getZ();
			if (hx * hx + hz * hz < 1.4 * 1.4) continue; // wird gleich von selbst aufgehoben
			skipItems.add(it.getId());
			if (dy < -1 || dy > 1 || Math.abs(lat) > 4 || len + along < 0) continue;
			Fetch f = new Fetch();
			f.itemId = it.getId();
			f.base = t.relative(axis, along);
			f.ret = t;
			f.d = lat > 0 ? perp : perp.getOpposite();
			f.need = dy < 0 ? Math.abs(lat) : Math.max(1, Math.abs(lat) - 1);
			fetch = f;
			return true;
		}
		return false;
	}

	private void fetchStep(Minecraft mc, LocalPlayer p) {
		Fetch f = fetch;
		status = "Drop einsammeln";
		if (++f.ticks > 600) f.stage = 2;
		Entity e = Util.level().getEntity(f.itemId);
		boolean gone = e == null || e.isRemoved();
		if (f.stage < 2 && gone) f.stage = 2;
		switch (f.stage) {
			case 0 -> {
				if (walkTo(mc, p, f.base)) f.stage = 1;
			}
			case 1 -> {
				if (f.dug >= f.need) {
					if (++f.wait > 15) f.stage = 2;
					return;
				}
				BlockPos from = f.base.relative(f.d, f.dug);
				if (!at(p, from)) {
					walkTo(mc, p, from);
					return;
				}
				Step s = digStep(mc, p, from.relative(f.d));
				if (s == Step.DONE) f.dug++;
				else if (s == Step.BLOCKED) f.stage = 2;
			}
			default -> {
				if (!f.back) {
					if (walkTo(mc, p, f.base)) f.back = true;
				} else if (walkTo(mc, p, f.ret)) {
					fetch = null;
				}
			}
		}
	}

	// =====================================================================
	// Inventar: Steine ablegen oder zu den Kisten
	// =====================================================================

	private boolean inventoryCheck(LocalPlayer p) {
		if (phase != Phase.BRANCH && phase != Phase.MAIN && phase != Phase.RETURN) return false;
		int free = Util.freeSlots();
		if (free > 1) return false;
		if (!MineConfig.C.steineEinlagern && phase == Phase.BRANCH && branchLen >= 3 && nextJunkSlot() >= 0) {
			startPocket();
			if (pocket != null) return true;
		}
		if (free == 0) {
			goHome("Inventar voll");
			return true;
		}
		return false;
	}

	/** Kleine Nische Richtung vorheriger Tunnel (dort läuft der Bot nie wieder) – da kommen die Steine rein. */
	private void startPocket() {
		Direction pd = dir.getOpposite();
		BlockPos t = branchCell(branchLen);
		List<BlockPos> cells = List.of(t.relative(pd, 1), t.relative(pd, 2), t.relative(pd, 3));
		for (BlockPos c : cells) {
			if (Util.lavaNear(c) || Util.lavaNear(c.above())) return;
		}
		pocket = cells;
		pocketBase = t;
		pocketTicks = 0;
	}

	private void dump(Minecraft mc, LocalPlayer p) {
		status = "Steine ablegen";
		if (!at(p, pocketBase)) {
			walkTo(mc, p, pocketBase);
			return;
		}
		for (BlockPos c : pocket) {
			for (BlockPos q : new BlockPos[]{c.above(), c}) {
				if (Util.isClear(q)) continue;
				if (Util.lavaNear(q) || Util.unbreakable(q)) {
					pocket = null;
					if (Util.freeSlots() == 0) goHome("Inventar voll");
					return;
				}
				mineTick(mc, p, q);
				return;
			}
		}
		if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
		Vec3 aim = Vec3.atBottomCenterOf(pocket.get(2)).add(0, 0.2, 0);
		float[] r = Util.rotationsTo(p.getEyePosition(), aim);
		Util.turn(p, rnd, r[0], r[1], 30f);
		if (Util.angle(p.getYRot(), p.getXRot(), r[0], r[1]) > 4f) return;
		if (++pocketTicks % 2 != 0 || !Util.usable()) return;
		int slot = nextJunkSlot();
		if (slot < 0) {
			pocket = null;
			return;
		}
		Util.click(Util.menuSlot(slot), 1, ContainerInput.THROW);
	}

	/** Nächster Stapel Steine zum Wegwerfen (eine Reserve an Bau-Blöcken bleibt immer). */
	private int nextJunkSlot() {
		Inventory in = Util.inv();
		int patchTotal = Util.count(Util::isPatch);
		for (int i = 0; i < 36; i++) {
			ItemStack s = in.getItem(i);
			if (!Util.isJunk(s)) continue;
			if (Util.isPatch(s) && patchTotal - s.getCount() < KEEP_BLOCKS) continue;
			return i;
		}
		return -1;
	}

	// =====================================================================
	// Einlagern am Startpunkt
	// =====================================================================

	private void startDeposit() {
		chests.clear();
		fullChests.clear();
		for (BlockPos q : BlockPos.betweenClosed(start.offset(-4, -1, -4), start.offset(4, 2, 4))) {
			if (CONTAINERS.contains(Util.blockId(Util.state(q)))) chests.add(q.immutable());
		}
		chests.sort(Comparator.comparingDouble(q -> q.distSqr(start)));
		depStage = 0;
		depTicks = 0;
		lastQuickSlot = -1;
	}

	private void deposit(Minecraft mc, LocalPlayer p) {
		status = "Einlagern";
		depTicks++;
		switch (depStage) {
			case 0 -> { // Steine liegen lassen (wenn nicht eingelagert wird): nach hinten wegwerfen
				if (!MineConfig.C.steineEinlagern) {
					Util.turn(p, rnd, dir.getOpposite().toYRot(), 0f, 30f);
					if (Util.angle(p.getYRot(), p.getXRot(), dir.getOpposite().toYRot(), 0f) > 5f) return;
					if (depTicks % 2 != 0 || !Util.usable()) return;
					int s = nextJunkSlot();
					if (s >= 0) {
						Util.click(Util.menuSlot(s), 1, ContainerInput.THROW);
						return;
					}
				}
				depStage = 1;
			}
			case 1 -> { // nächste Kiste öffnen
				if (!hasDepositItems(p)) {
					finishDeposit(p);
					return;
				}
				BlockPos c = null;
				for (BlockPos q : chests) {
					if (!fullChests.contains(q) && CONTAINERS.contains(Util.blockId(Util.state(q)))) {
						c = q;
						break;
					}
				}
				if (c == null) {
					stop(chests.isEmpty()
						? "Keine Kiste am Startpunkt gefunden – stell Kisten direkt neben den Startpunkt. Bot aus."
						: "Alle Kisten sind voll – Bot aus. Über das Meteor-Modul kannst du nach dem Ausräumen fortsetzen.");
					return;
				}
				Vec3 eye = p.getEyePosition();
				if (eye.distanceTo(Vec3.atCenterOf(c)) > p.blockInteractionRange() - 0.5) {
					BlockPos stand = standNear(c);
					if (stand == null) {
						fullChests.add(c);
						return;
					}
					walkTo(mc, p, stand);
					return;
				}
				Util.Hit h = Util.breakHit(eye, c);
				float[] r = Util.rotationsTo(eye, h.vec());
				Util.turn(p, rnd, r[0], r[1], 30f);
				if (Util.angle(p.getYRot(), p.getXRot(), r[0], r[1]) > 6f) return;
				int tool = Util.ensureHotbar(Util::isTool);
				if (tool >= 0) Util.select(tool);
				mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(h.vec(), h.side(), c, false));
				openChest = c;
				depStage = 2;
				depTicks = 0;
			}
			case 2 -> { // warten, bis die Kiste offen ist
				if (p.containerMenu != p.inventoryMenu) {
					depStage = 3;
					depTicks = 0;
					lastQuickSlot = -1;
				} else if (depTicks > 40) {
					fullChests.add(openChest);
					depStage = 1;
				}
			}
			default -> { // umfüllen (ein Stapel alle 2 Ticks)
				AbstractContainerMenu menu = p.containerMenu;
				if (menu == p.inventoryMenu) {
					depStage = 1;
					return;
				}
				if (depTicks % 2 != 0) return;
				if (lastQuickSlot >= 0) { // hat sich nichts bewegt -> Kiste voll
					ItemStack st = menu.slots.get(lastQuickSlot).getItem();
					if (!st.isEmpty() && st.getCount() == lastQuickCount) {
						fullChests.add(openChest);
						p.closeContainer();
						depStage = 1;
						return;
					}
				}
				int keep = keptPatchSlot(p);
				Slot target = null;
				for (Slot s : menu.slots) {
					if (!(s.container instanceof Inventory)) continue;
					int idx = s.getContainerSlot();
					if (idx < 0 || idx > 35 || idx == keep) continue;
					if (shouldDeposit(s.getItem())) {
						target = s;
						break;
					}
				}
				if (target == null) {
					p.closeContainer();
					depStage = 1;
					return;
				}
				lastQuickSlot = target.index;
				lastQuickCount = target.getItem().getCount();
				mc.gameMode.handleContainerInput(menu.containerId, target.index, 0, ContainerInput.QUICK_MOVE, p);
			}
		}
	}

	private boolean shouldDeposit(ItemStack s) {
		if (s.isEmpty() || Util.isEquipment(s)) return false;
		return !Util.isJunk(s) || MineConfig.C.steineEinlagern;
	}

	/** Der größte Stapel Bau-Blöcke bleibt immer im Inventar. */
	private int keptPatchSlot(LocalPlayer p) {
		Inventory in = p.getInventory();
		int best = -1, bestCount = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack s = in.getItem(i);
			if (Util.isPatch(s) && s.getCount() > bestCount) {
				bestCount = s.getCount();
				best = i;
			}
		}
		return best;
	}

	private boolean hasDepositItems(LocalPlayer p) {
		Inventory in = p.getInventory();
		int keep = keptPatchSlot(p);
		for (int i = 0; i < 36; i++) {
			if (i != keep && shouldDeposit(in.getItem(i))) return true;
		}
		return false;
	}

	private BlockPos standNear(BlockPos chest) {
		for (Direction d : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
			BlockPos s = chest.relative(d);
			if (Util.isClear(s) && Util.isClear(s.above()) && Util.isSupport(s.below())) return s;
		}
		return null;
	}

	private void finishDeposit(LocalPlayer p) {
		if (p.containerMenu != p.inventoryMenu) p.closeContainer();
		if (picksWorn && allPicksWorn()) {
			// Alle Spitzhacken abgenutzt: Stand speichern und ausloggen (sicher über Nacht)
			picksWorn = false;
			phase = Phase.BACK;
			stop("Alles eingelagert, alle Spitzhacken abgenutzt – logge aus. Über das Meteor-Modul → \"Fortsetzen\" geht es später hier weiter.");
			ClientLevel lvl = Util.level();
			if (lvl != null) lvl.disconnect(ClientLevel.DEFAULT_QUIT_MESSAGE);
			return;
		}
		picksWorn = false;
		phase = Phase.BACK;
		path.clear();
		path.add(start);
		path.addAll(backPath());
		toConfig();
		msg("Eingelagert – zurück an die Arbeit.");
	}

	// =====================================================================
	// Kampf, Essen, Reparieren
	// =====================================================================

	/** Gegen Mobs wehren: Schwert + Schild. */
	private boolean fight(Minecraft mc, LocalPlayer p) {
		ClientLevel level = Util.level();
		Vec3 eye = p.getEyePosition();
		LivingEntity mob = null, ranged = null;
		double best = 5.0, bestRanged = 16.0;
		for (Entity en : level.getEntities(p, p.getBoundingBox().inflate(16), x -> x instanceof Enemy && x instanceof LivingEntity && x.isAlive())) {
			String id = BuiltInRegistries.ENTITY_TYPE.getKey(en.getType()).getPath();
			if (PEACEFUL.contains(id)) continue;
			double d = Util.distEyeToBox(p, en.getBoundingBox());
			if (!Util.hasLOS(eye, en.getBoundingBox().getCenter())) continue;
			if (d < best) {
				best = d;
				mob = (LivingEntity) en;
			} else if (RANGED.contains(id) && d < bestRanged) {
				bestRanged = d;
				ranged = (LivingEntity) en;
			}
		}
		boolean hasShield = p.getOffhandItem().is(Items.SHIELD);
		if (mob == null) {
			// Skelett & Co. auf Abstand: kurz Schild hoch, dann weiterarbeiten
			if (ranged == null || !hasShield || tick < rangedCooldownUntil) {
				rangedHold = 0;
				return false;
			}
			if (++rangedHold > 60) {
				rangedHold = 0;
				rangedCooldownUntil = tick + 200;
				return false;
			}
			if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
			status = "Schild hoch (" + ranged.getName().getString() + ")";
			float[] r = Util.rotationsTo(eye, ranged.getEyePosition());
			Util.turn(p, rnd, r[0], r[1], 40f);
			selectWeapon();
			ctl.use = true;
			return true;
		}
		rangedHold = 0;
		if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
		status = "Kampf: " + mob.getName().getString();
		selectWeapon();
		AABB b = mob.getBoundingBox();
		Vec3 aim = new Vec3((b.minX + b.maxX) / 2, b.minY + (b.maxY - b.minY) * 0.6, (b.minZ + b.maxZ) / 2);
		float[] r = Util.rotationsTo(eye, aim);
		Util.turn(p, rnd, r[0], r[1], 40f);
		float charge = p.getAttackStrengthScale(0f);
		if (best <= 2.9 && charge >= 0.98f && Util.lookHits(p, mob, 2.95)) {
			mc.gameMode.attack(p, mob);
			p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), false);
			p.connection.send(ServerboundPunchPacket.INSTANCE);
			return true;
		}
		ctl.use = hasShield && charge < 0.9f && best < 4.0;
		ctl.forward = best > 2.6;
		ctl.back = best < 1.2;
		if (ctl.forward) { // nicht in Löcher oder Lava laufen
			Vec3 look = p.getViewVector(1.0f);
			BlockPos front = BlockPos.containing(p.getX() + look.x * 0.8, p.getY() + 0.1, p.getZ() + look.z * 0.8);
			if (!Util.isSupport(front.below()) || Util.isLava(front) || Util.isLava(front.below())) ctl.forward = false;
		}
		return true;
	}

	private void selectWeapon() {
		int s = Util.ensureHotbar(Util::isSword);
		if (s < 0) s = Util.ensureHotbar(st -> Util.isAxe(st) || (Util.isPickaxe(st) && Util.durable(st, MIN_DURA)));
		if (s >= 0) Util.select(s);
	}

	/** Sparsam essen: erst bei echtem Hunger, und das Essen, das am besten passt (nichts verschwenden). */
	private boolean needEat(LocalPlayer p) {
		if (tick < nextEatCheck) return false;
		nextEatCheck = tick + 20;
		int food = p.getFoodData().getFoodLevel();
		int missing = 20 - food;
		float hp = p.getHealth();
		if (hp <= 6f && Util.count(Util::isGapple) > 0) { // Notfall
			eating = Util.count(st -> st.is(Items.GOLDEN_APPLE)) > 0 ? st -> st.is(Items.GOLDEN_APPLE) : Util::isGapple;
			return true;
		}
		Inventory in = p.getInventory();
		ItemStack fit = null, smallest = null;
		for (int i = 0; i < 36; i++) {
			ItemStack s = in.getItem(i);
			if (!Util.isGoodFood(s)) continue;
			int n = Util.nutrition(s);
			if (n <= missing && (fit == null || n > Util.nutrition(fit)
				|| (n == Util.nutrition(fit) && Util.saturation(s) > Util.saturation(fit)))) fit = s;
			if (smallest == null || n < Util.nutrition(smallest)) smallest = s;
		}
		ItemStack pick = null;
		if (fit != null && (food <= 14 || (hp < p.getMaxHealth() - 4f && food < 18))) pick = fit;
		else if (food <= 6) pick = smallest;
		if (pick == null) return false;
		final var item = pick.getItem();
		eating = st -> st.is(item);
		return true;
	}

	private void eatStep(Minecraft mc, LocalPlayer p) {
		status = "Essen";
		if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
		int now = Util.count(eating);
		if (eatStartCount < 0) {
			eatStartCount = now;
			eatTicks = 0;
		}
		eatTicks++;
		if (now < eatStartCount || now == 0 || eatTicks > 60) {
			eating = null;
			eatStartCount = -1;
			return;
		}
		int slot = Util.ensureHotbar(eating);
		if (slot < 0) {
			eating = null;
			eatStartCount = -1;
			return;
		}
		Util.select(slot);
		ctl.use = true;
		if (!p.isUsingItem() && eatTicks % 5 == 1) mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
	}

	/** Keine Spitzhacke mehr mit genug Haltbarkeit? */
	private boolean allPicksWorn() {
		return Util.count(st -> Util.isPickaxe(st) && Util.durable(st, MIN_DURA)) == 0;
	}

	/**
	 * Nach einem Erz mit Erfahrung: kurz die am meisten abgenutzte Spitzhacke in die Hand nehmen, während die
	 * Erfahrungskugeln heranfliegen. Mending repariert nur, was man hält – so werden alle Spitzhacken wieder heil.
	 */
	private boolean collectXp(Minecraft mc, LocalPlayer p) {
		if (orbTicks <= 0) return false;
		orbTicks--;
		boolean orbs = !Util.level().getEntities(p, p.getBoundingBox().inflate(7),
			e -> BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath().equals("experience_orb")).isEmpty();
		if (!orbs) {
			if (orbTicks < 20) orbTicks = 0; // nichts (mehr) unterwegs
			return false;
		}
		Inventory in = p.getInventory();
		int worst = -1, worstRem = Integer.MAX_VALUE;
		for (int i = 0; i < 36; i++) {
			ItemStack st = in.getItem(i);
			if (!Util.isPickaxe(st) || !st.isDamageableItem() || st.getDamageValue() == 0) continue;
			int rem = Util.remaining(st);
			if (rem < worstRem) {
				worstRem = rem;
				worst = i;
			}
		}
		if (worst < 0) {
			orbTicks = 0;
			return false;
		}
		final ItemStack chosen = in.getItem(worst);
		int slot = worst < 9 ? worst : Util.ensureHotbar(st -> st == chosen);
		if (slot < 0) return false;
		if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
		Util.select(slot);
		status = "Erfahrung sammeln (Spitzhacke reparieren)";
		return true;
	}

	// =====================================================================
	// Speichern, Anzeige, Kleinkram
	// =====================================================================

	void toConfig() {
		MineConfig c = MineConfig.C;
		c.hatMine = start != null;
		if (start == null) return;
		c.startX = start.getX();
		c.startY = start.getY();
		c.startZ = start.getZ();
		c.richtung = dir.get3DDataValue();
		c.treppe = new ArrayList<>();
		for (BlockPos b : stairs) {
			c.treppe.add(b.getX());
			c.treppe.add(b.getY());
			c.treppe.add(b.getZ());
		}
		c.hauptLaenge = mainLen;
		c.hauptZiel = mainTarget;
		c.abstand = offset;
		c.seite = side;
		c.seitenLaenge = branchLen;
		Phase save = (phase == Phase.HOME || phase == Phase.DEPOSIT || phase == Phase.BACK) ? resumePhase : phase;
		c.phase = save.name();
		MineConfig.save();
	}

	private void fromConfig() {
		MineConfig c = MineConfig.C;
		start = new BlockPos(c.startX, c.startY, c.startZ);
		dir = Direction.from3DDataValue(c.richtung);
		stairs.clear();
		for (int i = 0; i + 2 < c.treppe.size(); i += 3) stairs.add(new BlockPos(c.treppe.get(i), c.treppe.get(i + 1), c.treppe.get(i + 2)));
		mainLen = c.hauptLaenge;
		mainTarget = Math.max(c.hauptZiel, SEGMENT);
		offset = Math.max(c.abstand, SPACING);
		side = c.seite;
		branchLen = c.seitenLaenge;
		try {
			phase = Phase.valueOf(c.phase);
		} catch (IllegalArgumentException ex) {
			phase = Phase.DESCEND;
		}
	}

	public void drawHud(GuiGraphicsExtractor g) {
		if (!active) return;
		Minecraft mc = Util.mc();
		if (mc.player == null) return;
		String s = "Mining-Bot | " + status + " | Y " + mc.player.blockPosition().getY() + " | Erze: " + oresMined;
		int w = mc.font.width(s);
		g.fill(2, 18, 8 + w, 31, 0x90000000);
		g.text(mc.font, s, 5, 21, 0xFFFFFFFF);
	}

	void msg(String s) {
		LocalPlayer p = Util.mc().player;
		if (p != null) p.sendSystemMessage(Component.literal("§b[Mining-Bot]§r " + s));
	}

	private static boolean lavaNearExcept(BlockPos pos, Direction except) {
		for (Direction d : Direction.values()) {
			if (d != except && Util.isLava(pos.relative(d))) return true;
		}
		return false;
	}

	static String fmt(BlockPos b) {
		return b.getX() + " " + b.getY() + " " + b.getZ();
	}

	static String dirName(Direction d) {
		return switch (d) {
			case NORTH -> "Norden";
			case SOUTH -> "Süden";
			case EAST -> "Osten";
			case WEST -> "Westen";
			default -> d.getName();
		};
	}
}
