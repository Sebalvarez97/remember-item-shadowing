package rememberitemshadowing.test;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import rememberitemshadowing.LinkData;
import rememberitemshadowing.LinkManager;
import rememberitemshadowing.LinkSlot;
import rememberitemshadowing.client.RisClient;
import rememberitemshadowing.client.RisScreen;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Prueba de punta a punta en el cliente real: ./gradlew runClientGameTest
 *
 * <p>Arma dos estaciones (cofre de provisión → tolva → cofre espejo), linkea, y verifica
 * después de cada paso que (a) el slot del jugador y el del cofre son la MISMA instancia y
 * (b) el total de cada ítem en el mundo es exactamente el esperado, o sea que nunca hay dupe.
 */
public class RisClientTest implements FabricClientGameTest {
	private static final Logger LOG = LoggerFactory.getLogger("rememberitemshadowing-test");

	// Lejos del spawn para que el chunk se pueda descargar.
	private static final BlockPos STAND = new BlockPos(3000, 150, 3000);
	private static final BlockPos MIRROR = STAND.offset(3, 0, 0);
	private static final BlockPos HOPPER = MIRROR.above();
	private static final BlockPos PROVISION = MIRROR.above(2);
	// Segunda estación (bloques para la barra 9).
	private static final BlockPos MIRROR2 = STAND.offset(3, 0, 3);
	private static final BlockPos HOPPER2 = MIRROR2.above();
	private static final BlockPos PROVISION2 = MIRROR2.above(2);
	private static final BlockPos FAR = new BlockPos(9000, 150, 9000);

	private static final int OFF = LinkSlot.OFFHAND;
	private static final int BAR9 = 8;

	@Override
	public void runTest(ClientGameTestContext ctx) {
		TestWorldSave save;

		// ---------------------------------------------------------------- sesión 1
		try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
			save = sp.getWorldSave();
			TestServerContext srv = sp.getServer();
			srv.runCommand("gamemode survival @a");
			srv.runCommand("effect give @a minecraft:resistance infinite 255 true");
			srv.runCommand("effect give @a minecraft:saturation infinite 255 true");
			goTo(ctx, sp, STAND);
			buildStation(srv, MIRROR, HOPPER, PROVISION);
			srv.runCommand("item replace entity @a weapon.offhand with minecraft:firework_rocket 10");
			ctx.waitTicks(2);

			step("1. linkear");
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				check(LinkManager.link(p, p.level(), MIRROR, OFF), "link() devolvió false");
				assertShared(s, OFF, MIRROR, 10);
				assertTotal(s, Items.FIREWORK_ROCKET, 10);
			});

			step("2. la tolva llena el cofre y aparece en la mano");
			srv.runCommand(cmd("item replace block %s container.0 with minecraft:firework_rocket 30", PROVISION));
			srv.waitFor(s -> player(s).getOffhandItem().getCount() == 40, 600);
			srv.runOnServer(s -> {
				assertShared(s, OFF, MIRROR, 40);
				assertTotal(s, Items.FIREWORK_ROCKET, 40);
			});
			ctx.waitTicks(5);
			int clientCount = ctx.computeOnClient(mc -> mc.player.getOffhandItem().getCount());
			check(clientCount == 40, "el cliente ve " + clientCount + " en la mano, esperaba 40");

			step("3. usar cohetes descuenta del cofre");
			srv.runOnServer(s -> player(s).getOffhandItem().shrink(5));
			srv.runOnServer(s -> {
				assertShared(s, OFF, MIRROR, 35);
				assertTotal(s, Items.FIREWORK_ROCKET, 35);
			});
		}

		// Simula un mundo guardado con el nombre viejo del mod (Rocket Link): el link tiene que sobrevivir.
		step("3b. migración: data/rememberitemshadowing/links.dat → data/rocketlink/links.dat (como un save de Rocket Link)");
		try {
			Path data = save.getSaveDirectory().resolve("data");
			Path now = data.resolve("rememberitemshadowing").resolve("links.dat");
			check(Files.exists(now), "no se guardó " + now);
			Files.createDirectories(data.resolve("rocketlink"));
			Files.move(now, data.resolve("rocketlink").resolve("links.dat"));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}

		// ---------------------------------------------------------------- sesión 2: recargar
		try (TestSingleplayerContext sp = save.open()) {
			TestServerContext srv = sp.getServer();
			sp.getConnection().waitForChunksRender();

			step("4. guardar y recargar: se re-vincula sin duplicar");
			srv.waitFor(s -> isActive(s, OFF), 400);
			check(!Files.exists(save.getSaveDirectory().resolve("data/rocketlink/links.dat")), "no se migró data/rocketlink/links.dat");
			srv.runOnServer(s -> {
				assertShared(s, OFF, MIRROR, 35);
				assertTotal(s, Items.FIREWORK_ROCKET, 35);
			});

			step("5. alejarse: el chunk se descarga y el link queda suspendido");
			goTo(ctx, sp, FAR);
			for (int i = 0; i < 120 && srv.computeOnServer(s -> isActive(s, OFF)); i++) ctx.waitTicks(20);
			srv.runOnServer(s -> {
				check(!isActive(s, OFF), "el chunk de la base nunca se descargó");
				check(link(s, OFF) != null && link(s, OFF).enabled, "el link desapareció al descargar el chunk");
				player(s).getOffhandItem().shrink(5); // vuelo lejos: 30
				check(player(s).getOffhandItem().getCount() == 30, "mano != 30");
			});
		}

		// Ahora como un save de ItemShadows (el nombre intermedio del mod).
		step("5b. migración: data/rememberitemshadowing/links.dat → data/itemshadows/links.dat");
		try {
			Path data = save.getSaveDirectory().resolve("data");
			Path now = data.resolve("rememberitemshadowing").resolve("links.dat");
			check(Files.exists(now), "no se guardó " + now);
			Files.createDirectories(data.resolve("itemshadows"));
			Files.move(now, data.resolve("itemshadows").resolve("links.dat"));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}

		// ---------------------------------------------------------------- sesión 3: recargar lejos
		try (TestSingleplayerContext sp = save.open()) {
			check(!Files.exists(save.getSaveDirectory().resolve("data/itemshadows/links.dat")), "no se migró data/itemshadows/links.dat");
			TestServerContext srv = sp.getServer();
			sp.getConnection().waitForChunksRender();

			step("6. recargar estando lejos y volver: el cofre descarta su sombra vieja (35) y queda en 30");
			srv.runOnServer(s -> check(player(s).getOffhandItem().getCount() == 30, "mano != 30 tras recargar"));
			goTo(ctx, sp, STAND);
			srv.waitFor(s -> isActive(s, OFF), 1200);
			srv.runOnServer(s -> {
				assertShared(s, OFF, MIRROR, 30);
				assertTotal(s, Items.FIREWORK_ROCKET, 30);
			});

			step("7. vaciar la mano y que la tolva vuelva a llenar (stack nuevo adoptado)");
			srv.runOnServer(s -> player(s).getOffhandItem().shrink(30));
			ctx.waitTicks(5);
			srv.runOnServer(s -> check(isActive(s, OFF), "el link se cortó al llegar a 0"));
			srv.runCommand(cmd("item replace block %s container.0 with minecraft:firework_rocket 20", PROVISION));
			srv.waitFor(s -> player(s).getOffhandItem().getCount() == 20, 600);
			srv.runOnServer(s -> {
				assertShared(s, OFF, MIRROR, 20);
				assertTotal(s, Items.FIREWORK_ROCKET, 20);
			});

			step("8. clic en la mano secundaria: se desactiva, los ítems quedan con el jugador");
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				p.inventoryMenu.clicked(45, 0, ContainerInput.PICKUP, p);
				check(link(s, OFF) != null && !link(s, OFF).enabled, "el link no quedó desactivado");
				check(chest(s, MIRROR).getItem(0).isEmpty(), "el slot del cofre no quedó vacío");
				check(p.inventoryMenu.getCarried().getCount() == 20, "el cursor no tiene los 20");
				assertTotal(s, Items.FIREWORK_ROCKET, 20);
				ItemStack carried = p.inventoryMenu.getCarried();
				p.inventoryMenu.setCarried(ItemStack.EMPTY);
				p.setItemInHand(InteractionHand.OFF_HAND, carried);
			});

			step("9. romper el cofre: no se dupea");
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				check(LinkManager.link(p, p.level(), MIRROR, OFF), "re-link falló");
				assertShared(s, OFF, MIRROR, 20);
			});
			srv.runCommand(cmd("setblock %s minecraft:air destroy", MIRROR));
			ctx.waitTicks(5);
			srv.runOnServer(s -> {
				check(link(s, OFF) == null, "el link sigue con el cofre roto");
				check(player(s).getOffhandItem().getCount() == 20, "la mano perdió los cohetes");
				assertTotal(s, Items.FIREWORK_ROCKET, 20);
			});

			step("10. morir: los cohetes vuelven al cofre");
			srv.runCommand(cmd("setblock %s minecraft:chest", MIRROR));
			ctx.waitTicks(2);
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				check(LinkManager.link(p, p.level(), MIRROR, OFF), "link para la muerte falló");
				assertShared(s, OFF, MIRROR, 20);
			});
			srv.runCommand("kill @a");
			ctx.waitTicks(5);
			srv.runOnServer(s -> {
				check(link(s, OFF) != null && !link(s, OFF).enabled, "el link no quedó desactivado al morir");
				check(chest(s, MIRROR).getItem(0).getCount() == 20, "el cofre no recibió los 20");
				assertTotal(s, Items.FIREWORK_ROCKET, 20);
			});
			ctx.waitForScreen(DeathScreen.class);
			ctx.clickScreenButton("deathScreen.respawn");
			ctx.waitTicks(20);
			srv.runCommand("effect give @a minecraft:resistance infinite 255 true");
			srv.runCommand("effect give @a minecraft:saturation infinite 255 true");

			step("11. activar desde lejos (respawn en el spawn): se conecta al volver y toma los 20 del cofre");
			srv.runCommand("execute as @a run rocketlink on mano");
			srv.runOnServer(s -> check(link(s, OFF).enabled && !link(s, OFF).active, "no quedó SUSPENDIDO tras activar lejos"));
			goTo(ctx, sp, STAND);
			srv.waitFor(s -> isActive(s, OFF), 1200);
			srv.runOnServer(s -> {
				assertShared(s, OFF, MIRROR, 20);
				assertTotal(s, Items.FIREWORK_ROCKET, 20);
			});

			step("12. dos links a la vez: cohetes en la mano + piedra en la barra 9");
			srv.runCommand("rememberitemshadowing items add minecraft:cobblestone");
			buildStation(srv, MIRROR2, HOPPER2, PROVISION2);
			srv.runCommand("item replace entity @a hotbar.8 with minecraft:cobblestone 10");
			ctx.waitTicks(2);
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				check(LinkManager.link(p, p.level(), MIRROR2, BAR9), "link de la barra 9 falló");
				assertShared(s, BAR9, MIRROR2, 10);
				assertShared(s, OFF, MIRROR, 20);
			});
			srv.runCommand(cmd("item replace block %s container.0 with minecraft:cobblestone 20", PROVISION2));
			srv.waitFor(s -> player(s).getInventory().getItem(BAR9).getCount() == 30, 600);
			srv.runOnServer(s -> {
				assertShared(s, BAR9, MIRROR2, 30);
				assertShared(s, OFF, MIRROR, 20);
				assertTotal(s, Items.COBBLESTONE, 30);
				assertTotal(s, Items.FIREWORK_ROCKET, 20);
			});

			step("13. un cofre por link: no deja usar un cofre ya linkeado");
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				check(!LinkManager.link(p, p.level(), MIRROR2, 7), "dejó linkear la barra 8 a un cofre en uso");
				check(!LinkManager.link(p, p.level(), MIRROR, 7), "dejó linkear la barra 8 al cofre de la mano");
				check(link(s, 7) == null, "quedó un link fantasma en la barra 8");
			});

			step("14. barra vacía + ítems que entran al slot (ej. del piso): el cofre los adopta");
			srv.runOnServer(s -> player(s).getInventory().getItem(BAR9).shrink(30));
			ctx.waitTicks(3);
			srv.runOnServer(s -> {
				check(isActive(s, BAR9), "el link de la barra 9 se cortó al llegar a 0");
				player(s).getInventory().setItem(BAR9, new ItemStack(Items.COBBLESTONE, 5));
			});
			ctx.waitTicks(3);
			srv.runOnServer(s -> {
				assertShared(s, BAR9, MIRROR2, 5);
				assertTotal(s, Items.COBBLESTONE, 5);
			});

			step("15. tecla numérica 9 sobre otro slot del inventario: se desactiva sin duplicar");
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				p.inventoryMenu.clicked(9, BAR9, ContainerInput.SWAP, p); // slot 9 del menú = inventario 9
				check(link(s, BAR9) != null && !link(s, BAR9).enabled, "el link de la barra 9 no se desactivó");
				check(chest(s, MIRROR2).getItem(0).isEmpty(), "el cofre 2 no quedó vacío");
				assertTotal(s, Items.COBBLESTONE, 5);
				assertShared(s, OFF, MIRROR, 20); // el otro link sigue intacto
			});

			step("16. menú: abre con el estado del servidor (capturas en build/run/clientGameTest/screenshots)");
			ctx.runOnClient(mc -> mc.gui.setScreen(new RisScreen(null)));
			ctx.waitFor(mc -> RisClient.lastState != null && RisClient.lastState.links().size() == 2, 200);
			ctx.waitTicks(20);
			ctx.takeScreenshot("rememberitemshadowing-menu-links");
			ctx.clickScreenButton(net.minecraft.network.chat.Component.translatable("rememberitemshadowing.screen.tab.items").getString());
			ctx.waitTicks(10);
			ctx.takeScreenshot("rememberitemshadowing-menu-items");
			ctx.runOnClient(mc -> mc.gui.setScreen(null));
			ctx.waitTicks(5);
		}

		LOG.info("[rememberitemshadowing-test] TODOS LOS PASOS OK");
	}

	// ---------------------------------------------------------------- helpers

	private static void step(String name) {
		LOG.info("[rememberitemshadowing-test] {}", name);
	}

	private static void buildStation(TestServerContext srv, BlockPos mirror, BlockPos hopper, BlockPos provision) {
		srv.runCommand(cmd("setblock %s minecraft:chest", provision));
		srv.runCommand(cmd("setblock %s minecraft:hopper[facing=down]", hopper));
		srv.runCommand(cmd("setblock %s minecraft:chest", mirror));
		for (int i = 1; i < 27; i++) {
			srv.runCommand(cmd("item replace block %s container." + i + " with minecraft:stick 64", mirror));
		}
	}

	private static void goTo(ClientGameTestContext ctx, TestSingleplayerContext sp, BlockPos pos) {
		TestServerContext srv = sp.getServer();
		srv.runCommand(cmd("tp @a %s", pos)); // carga/genera los chunks
		ctx.waitTicks(20);
		sp.getConnection().waitForChunksRender();
		srv.runCommand(String.format("fill %d %d %d %d %d %d minecraft:stone",
				pos.getX() - 4, pos.getY() - 1, pos.getZ() - 4, pos.getX() + 6, pos.getY() - 1, pos.getZ() + 6));
		srv.runCommand(cmd("tp @a %s", pos)); // de vuelta arriba de la plataforma
		ctx.waitTicks(10);
	}

	private static String cmd(String format, BlockPos pos) {
		return String.format(format, pos.getX() + " " + pos.getY() + " " + pos.getZ());
	}

	private static ServerPlayer player(MinecraftServer s) {
		return s.getPlayerList().getPlayers().getFirst();
	}

	private static LinkData.Link link(MinecraftServer s, int invIndex) {
		return LinkData.get(s).get(player(s).getUUID(), invIndex);
	}

	private static boolean isActive(MinecraftServer s, int invIndex) {
		LinkData.Link l = link(s, invIndex);
		return l != null && l.enabled && l.active;
	}

	private static Container chest(MinecraftServer s, BlockPos pos) {
		Container c = LinkManager.eligible(s.overworld().getBlockEntity(pos));
		check(c != null, "no hay cofre en " + pos);
		return c;
	}

	private static void assertShared(MinecraftServer s, int invIndex, BlockPos mirror, int count) {
		ItemStack mine = player(s).getInventory().getItem(invIndex);
		ItemStack slot = chest(s, mirror).getItem(0);
		String n = LinkSlot.displayName(invIndex).getString();
		check(isActive(s, invIndex), n + ": el link no está activo");
		check(mine == slot, n + ": jugador y cofre NO son la misma instancia (jugador=" + mine + ", cofre=" + slot + ")");
		check(mine.getCount() == count, n + ": esperaba " + count + ", hay " + mine.getCount());
	}

	/** Suma cada instancia una sola vez: jugador, cursor, cofres, tolvas e ítems sueltos. */
	private static void assertTotal(MinecraftServer s, Item item, int expected) {
		Set<ItemStack> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		ServerPlayer p = player(s);
		Inventory inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) seen.add(inv.getItem(i));
		seen.add(p.inventoryMenu.getCarried());
		seen.add(p.containerMenu.getCarried());
		ServerLevel level = s.overworld();
		for (BlockPos pos : new BlockPos[]{MIRROR, HOPPER, PROVISION, MIRROR2, HOPPER2, PROVISION2}) {
			if (level.getBlockEntity(pos) instanceof Container c) {
				for (int i = 0; i < c.getContainerSize(); i++) seen.add(c.getItem(i));
			}
		}
		for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class, new AABB(MIRROR).inflate(16))) {
			seen.add(e.getItem());
		}
		int total = 0;
		for (ItemStack st : seen) if (st.is(item)) total += st.getCount();
		check(total == expected, "DUPE/PÉRDIDA de " + item + ": hay " + total + ", esperaba " + expected);
	}

	private static void check(boolean ok, String message) {
		if (!ok) throw new AssertionError("[rememberitemshadowing-test] " + message);
	}
}
