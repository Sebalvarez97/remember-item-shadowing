package rocketlink.test;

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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import rocketlink.LinkData;
import rocketlink.LinkManager;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Prueba de punta a punta en el cliente real: ./gradlew runClientGameTest
 *
 * <p>Arma la estación (cofre de provisión → tolva → cofre espejo), linkea, y verifica
 * después de cada paso que (a) mano y cofre son la MISMA instancia y (b) el total de cohetes
 * del mundo es exactamente el esperado, o sea que nunca hay dupe.
 */
public class RocketLinkClientTest implements FabricClientGameTest {
	private static final Logger LOG = LoggerFactory.getLogger("rocketlink-test");

	// Lejos del spawn para que el chunk se pueda descargar.
	private static final BlockPos STAND = new BlockPos(3000, 150, 3000);
	private static final BlockPos MIRROR = STAND.offset(3, 0, 0);
	private static final BlockPos HOPPER = MIRROR.above();
	private static final BlockPos PROVISION = MIRROR.above(2);
	private static final BlockPos FAR = new BlockPos(9000, 150, 9000);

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

			srv.runCommand(cmd("setblock %s minecraft:chest", PROVISION));
			srv.runCommand(cmd("setblock %s minecraft:hopper[facing=down]", HOPPER));
			srv.runCommand(cmd("setblock %s minecraft:chest", MIRROR));
			for (int i = 1; i < 27; i++) {
				srv.runCommand(cmd("item replace block %s container." + i + " with minecraft:stick 64", MIRROR));
			}
			srv.runCommand("item replace entity @a weapon.offhand with minecraft:firework_rocket 10");
			ctx.waitTicks(2);

			step("1. linkear");
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				check(LinkManager.link(p, p.level(), MIRROR), "link() devolvió false");
				assertShared(s, 10);
				assertTotal(s, 10);
			});

			step("2. la tolva llena el cofre y aparece en la mano");
			srv.runCommand(cmd("item replace block %s container.0 with minecraft:firework_rocket 30", PROVISION));
			srv.waitFor(s -> player(s).getOffhandItem().getCount() == 40, 600);
			srv.runOnServer(s -> {
				assertShared(s, 40);
				assertTotal(s, 40);
			});
			ctx.waitTicks(5);
			int clientCount = ctx.computeOnClient(mc -> mc.player.getOffhandItem().getCount());
			check(clientCount == 40, "el cliente ve " + clientCount + " en la mano, esperaba 40");

			step("3. usar cohetes descuenta del cofre");
			srv.runOnServer(s -> player(s).getOffhandItem().shrink(5));
			srv.runOnServer(s -> {
				assertShared(s, 35);
				assertTotal(s, 35);
			});
		}

		// ---------------------------------------------------------------- sesión 2: recargar
		try (TestSingleplayerContext sp = save.open()) {
			TestServerContext srv = sp.getServer();
			sp.getConnection().waitForChunksRender();

			step("4. guardar y recargar: se re-vincula sin duplicar");
			srv.waitFor(s -> isActive(s), 400);
			srv.runOnServer(s -> {
				assertShared(s, 35);
				assertTotal(s, 35);
			});

			step("5. alejarse: el chunk se descarga y el link queda suspendido");
			goTo(ctx, sp, FAR);
			for (int i = 0; i < 120 && srv.computeOnServer(s -> isActive(s)); i++) {
				ctx.waitTicks(20);
				if (i % 5 == 0) srv.runOnServer(s -> LOG.info("[rocketlink-test] chunk base: cargado={} debug={}",
						s.overworld().getChunkSource().getChunkNow(MIRROR.getX() >> 4, MIRROR.getZ() >> 4) != null,
						s.overworld().getChunkSource().getChunkDebugData(new net.minecraft.world.level.ChunkPos(MIRROR.getX() >> 4, MIRROR.getZ() >> 4))));
			}
			srv.runOnServer(s -> check(!isActive(s), "el chunk de la base nunca se descargó"));
			srv.runOnServer(s -> {
				check(link(s) != null, "el link desapareció al descargar el chunk");
				player(s).getOffhandItem().shrink(5); // vuelo lejos: 30
				check(player(s).getOffhandItem().getCount() == 30, "mano != 30");
			});
		}

		// ---------------------------------------------------------------- sesión 3: recargar lejos
		try (TestSingleplayerContext sp = save.open()) {
			TestServerContext srv = sp.getServer();
			sp.getConnection().waitForChunksRender();

			step("6. recargar estando lejos y volver: el cofre descarta su sombra vieja (35) y queda en 30");
			srv.runOnServer(s -> check(player(s).getOffhandItem().getCount() == 30, "mano != 30 tras recargar"));
			goTo(ctx, sp, STAND);
			srv.waitFor(s -> isActive(s), 1200);
			srv.runOnServer(s -> {
				assertShared(s, 30);
				assertTotal(s, 30);
			});

			step("7. vaciar la mano y que la tolva vuelva a llenar (stack nuevo adoptado)");
			srv.runOnServer(s -> player(s).getOffhandItem().shrink(30));
			ctx.waitTicks(5);
			srv.runOnServer(s -> check(isActive(s), "el link se cortó al llegar a 0"));
			srv.runCommand(cmd("item replace block %s container.0 with minecraft:firework_rocket 20", PROVISION));
			srv.waitFor(s -> player(s).getOffhandItem().getCount() == 20, 600);
			srv.runOnServer(s -> {
				assertShared(s, 20);
				assertTotal(s, 20);
			});

			step("8. clic en la mano secundaria: se corta, los ítems quedan con el jugador");
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				p.inventoryMenu.clicked(45, 0, ContainerInput.PICKUP, p);
				check(link(s) == null, "el link sigue después del clic");
				check(chest(s).getItem(0).isEmpty(), "el slot del cofre no quedó vacío");
				check(p.inventoryMenu.getCarried().getCount() == 20, "el cursor no tiene los 20");
				assertTotal(s, 20);
				ItemStack carried = p.inventoryMenu.getCarried();
				p.inventoryMenu.setCarried(ItemStack.EMPTY);
				p.setItemInHand(InteractionHand.OFF_HAND, carried);
			});

			step("9. romper el cofre: no se dupea");
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				check(LinkManager.link(p, p.level(), MIRROR), "re-link falló");
				assertShared(s, 20);
			});
			srv.runCommand(cmd("setblock %s minecraft:air destroy", MIRROR));
			ctx.waitTicks(5);
			srv.runOnServer(s -> {
				check(link(s) == null, "el link sigue con el cofre roto");
				check(player(s).getOffhandItem().getCount() == 20, "la mano perdió los cohetes");
				assertTotal(s, 20);
			});

			step("10. morir: los cohetes vuelven al cofre");
			srv.runCommand(cmd("setblock %s minecraft:chest", MIRROR));
			ctx.waitTicks(2);
			srv.runOnServer(s -> {
				ServerPlayer p = player(s);
				check(LinkManager.link(p, p.level(), MIRROR), "link para la muerte falló");
				assertShared(s, 20);
			});
			srv.runCommand("kill @a");
			ctx.waitTicks(5);
			srv.runOnServer(s -> {
				check(link(s) == null, "el link sigue después de morir");
				check(chest(s).getItem(0).getCount() == 20, "el cofre no recibió los 20");
				assertTotal(s, 20);
			});
			ctx.waitForScreen(DeathScreen.class);
			ctx.clickScreenButton("deathScreen.respawn");
			ctx.waitTicks(10);
		}

		LOG.info("[rocketlink-test] TODOS LOS PASOS OK");
	}

	// ---------------------------------------------------------------- helpers

	private static void step(String name) {
		LOG.info("[rocketlink-test] {}", name);
	}

	private static void goTo(ClientGameTestContext ctx, TestSingleplayerContext sp, BlockPos pos) {
		TestServerContext srv = sp.getServer();
		srv.runCommand(cmd("tp @a %s", pos)); // carga/genera los chunks
		ctx.waitTicks(20);
		sp.getConnection().waitForChunksRender();
		srv.runCommand(String.format("fill %d %d %d %d %d %d minecraft:stone",
				pos.getX() - 4, pos.getY() - 1, pos.getZ() - 4, pos.getX() + 6, pos.getY() - 1, pos.getZ() + 4));
		srv.runCommand(cmd("tp @a %s", pos)); // de vuelta arriba de la plataforma
		ctx.waitTicks(10);
	}

	private static String cmd(String format, BlockPos pos) {
		return String.format(format, pos.getX() + " " + pos.getY() + " " + pos.getZ());
	}

	private static ServerPlayer player(MinecraftServer s) {
		return s.getPlayerList().getPlayers().getFirst();
	}

	private static LinkData.Link link(MinecraftServer s) {
		return LinkManager.get(s, player(s).getUUID());
	}

	private static boolean isActive(MinecraftServer s) {
		LinkData.Link l = link(s);
		return l != null && l.active;
	}

	private static Container chest(MinecraftServer s) {
		Container c = LinkManager.eligible(s.overworld().getBlockEntity(MIRROR));
		check(c != null, "no hay cofre espejo");
		return c;
	}

	private static void assertShared(MinecraftServer s, int count) {
		ItemStack hand = player(s).getOffhandItem();
		ItemStack slot = chest(s).getItem(0);
		check(isActive(s), "el link no está activo");
		check(hand == slot, "mano y cofre NO son la misma instancia (mano=" + hand + ", cofre=" + slot + ")");
		check(hand.getCount() == count, "esperaba " + count + " cohetes, hay " + hand.getCount());
	}

	/** Suma cada instancia una sola vez: jugador, cursor, cofres, tolva e ítems sueltos. */
	private static void assertTotal(MinecraftServer s, int expected) {
		Set<ItemStack> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		ServerPlayer p = player(s);
		Inventory inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) seen.add(inv.getItem(i));
		seen.add(p.inventoryMenu.getCarried());
		seen.add(p.containerMenu.getCarried());
		ServerLevel level = s.overworld();
		for (BlockPos pos : new BlockPos[]{MIRROR, HOPPER, PROVISION}) {
			if (level.getBlockEntity(pos) instanceof Container c) {
				for (int i = 0; i < c.getContainerSize(); i++) seen.add(c.getItem(i));
			}
		}
		for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class, new AABB(MIRROR).inflate(16))) {
			seen.add(e.getItem());
		}
		int total = 0;
		for (ItemStack st : seen) if (st.is(Items.FIREWORK_ROCKET)) total += st.getCount();
		check(total == expected, "DUPE/PÉRDIDA: hay " + total + " cohetes en el mundo, esperaba " + expected);
	}

	private static void check(boolean ok, String message) {
		if (!ok) throw new AssertionError("[rocketlink-test] " + message);
	}
}
