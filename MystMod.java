package myst;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import myst.mixin.BossAccessor;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

public class MystMod implements ClientModInitializer {
	static final int LIMIT = 1000;
	// три числа подряд: x y z (можно с подписями X: Y: Z:)
	static final Pattern COORDS = Pattern.compile(
		"(?<![\\d.])(-?\\d{1,4})(?:\\.\\d+)?[\\s,;|/]+(?:[Yy]\\s*[:=]?\\s*)?(-?\\d{1,3})(?:\\.\\d+)?[\\s,;|/]+(?:[Zz]\\s*[:=]?\\s*)?(-?\\d{1,4})(?!\\d)");

	final Map<String, int[]> homes = new LinkedHashMap<>(); // имя -> x,z
	final List<int[]> plan = new ArrayList<>();
	final Path file = FabricLoader.getInstance().getConfigDir().resolve("mystmod.txt");
	int step = 0, waiting = 0, ticks = 0;

	@Override
	public void onInitializeClient() {
		load();
		KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("mystmod", "keys"));
		KeyMapping go = KeyBindingHelper.registerKeyBinding(new KeyMapping("Тп к мисту", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_PERIOD, cat));

		ClientReceiveMessageEvents.GAME.register((msg, overlay) -> {
			if (waiting > 0) tryGo(msg.getString());
		});

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (mc.player == null) return;
			while (go.consumeClick()) start(mc);
			if (waiting > 0 && --waiting == 0) say("Корды не найдены. Миста нет или другой формат сообщения.");
			if (step < plan.size()) guide(mc);
		});

		ClientCommandRegistrationCallback.EVENT.register((d, access) -> d.register(
			ClientCommandManager.literal("mm")
				.then(ClientCommandManager.literal("plan")
					.then(ClientCommandManager.argument("n", IntegerArgumentType.integer(1, 900))
						.executes(c -> { makePlan(IntegerArgumentType.getInteger(c, "n")); save(); announce(); return 1; })))
				.then(ClientCommandManager.literal("skip").executes(c -> { step++; save(); return 1; }))
				.then(ClientCommandManager.literal("stop").executes(c -> { plan.clear(); step = 0; save(); return 1; }))
				.then(ClientCommandManager.literal("list").executes(c -> {
					homes.forEach((n, p) -> say(n + ": " + p[0] + " " + p[1]));
					return 1;
				}))));
	}

	void makePlan(int n) {
		plan.clear();
		step = 0;
		int rows = (int) Math.sqrt(n);
		for (int r = 0; r < rows; r++) {
			int cols = n / rows + (r < n % rows ? 1 : 0);
			for (int i = 0; i < cols; i++) {
				int c = r % 2 == 0 ? i : cols - 1 - i; // змейкой, чтобы меньше лететь
				plan.add(new int[] { -LIMIT + (2 * c + 1) * LIMIT / cols, -LIMIT + (2 * r + 1) * LIMIT / rows });
			}
		}
	}

	void announce() {
		say("Нужно хомов: " + plan.size() + ". Иди по стрелке и встань на землю внутри столба, хом поставится сам.");
	}

	void guide(Minecraft mc) {
		int[] p = plan.get(step);
		double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
		double dx = p[0] + 0.5 - px, dz = p[1] + 0.5 - pz, d = Math.hypot(dx, dz);
		if (d <= 3 && mc.player.onGround()) { setHome(mc); return; }
		if (++ticks % 5 != 0) return;
		double turn = Math.toDegrees(Math.atan2(-dx, dz)) - mc.player.getYRot();
		String arrow = new String[] { "↑", "→", "↓", "←" }[Math.floorMod((int) Math.round(turn / 90), 4)];
		String hint = d <= 3 ? "встань на землю" : arrow + " " + (int) d;
		mc.player.displayClientMessage(Component.literal("myst" + (step + 1) + " | X " + p[0] + " Z " + p[1] + " | " + hint), true);
		// столб-метка из частиц, виден только тебе
		for (int y = -30; y <= 30; y += 2) {
			mc.level.addAlwaysVisibleParticle(ParticleTypes.END_ROD, true, p[0] + 0.5, py + y, p[1] + 0.5, 0, 0, 0);
		}
	}

	void setHome(Minecraft mc) {
		String name = "myst" + (step + 1);
		mc.player.connection.sendCommand("sethome " + name);
		homes.put(name, new int[] { mc.player.getBlockX(), mc.player.getBlockZ() });
		step++;
		save();
		say("Поставлен " + name + " (" + step + "/" + plan.size() + ")");
		if (step >= plan.size()) say("Все хомы расставлены! Теперь только G.");
	}

	void start(Minecraft mc) {
		if (waiting > 0) return;
		if (homes.isEmpty()) { say("Нет хомов. /mm plan <число>"); return; }
		waiting = 100; // ждём 5 секунд
		for (var bar : ((BossAccessor) mc.gui.getBossOverlay()).mystEvents().values()) {
			if (tryGo(bar.getName().getString())) return;
		}
		mc.player.connection.sendCommand("myst");
	}

	boolean tryGo(String text) {
		Matcher m = COORDS.matcher(text.replaceAll("§.", ""));
		if (!m.find()) return false;
		int x = Integer.parseInt(m.group(1)), z = Integer.parseInt(m.group(3));
		if (Math.abs(x) > LIMIT || Math.abs(z) > LIMIT) return false;
		waiting = 0;
		Minecraft mc = Minecraft.getInstance();
		String best = null;
		double dist = Double.MAX_VALUE;
		for (var e : homes.entrySet()) {
			double d = Math.hypot(e.getValue()[0] - x, e.getValue()[1] - z);
			if (d < dist) { dist = d; best = e.getKey(); }
		}
		String where = "Мист: " + x + " " + m.group(2) + " " + z + ". ";
		if (Math.hypot(mc.player.getX() - x, mc.player.getZ() - z) <= dist) {
			say(where + "Ты уже ближе любого хома, иди пешком.");
		} else {
			say(where + "Тп на " + best + ", оттуда " + (int) dist + " блоков.");
			mc.player.connection.sendCommand("home " + best);
		}
		return true;
	}

	static void say(String s) {
		var p = Minecraft.getInstance().player;
		if (p != null) p.displayClientMessage(Component.literal("[Myst] " + s), false);
	}

	void load() {
		try {
			if (!Files.exists(file)) return;
			for (String line : Files.readAllLines(file)) {
				String[] a = line.split(" ");
				if (a[0].equals("#plan")) {
					makePlan(Integer.parseInt(a[1]));
					step = Integer.parseInt(a[2]);
					continue;
				}
				homes.put(a[0], new int[] { Integer.parseInt(a[1]), Integer.parseInt(a[2]) });
			}
		} catch (IOException | RuntimeException e) {
			System.err.println("mystmod: " + e);
		}
	}

	void save() {
		List<String> out = new ArrayList<>();
		homes.forEach((n, p) -> out.add(n + " " + p[0] + " " + p[1]));
		if (!plan.isEmpty()) out.add("#plan " + plan.size() + " " + step);
		try { Files.write(file, out); } catch (IOException e) { say("Не смог сохранить хомы: " + e); }
	}
}
