package rememberitemshadowing.test;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import rememberitemshadowing.RisConfig;
import rememberitemshadowing.LinkData;
import rememberitemshadowing.LinkManager;
import rememberitemshadowing.LinkSlot;
import rememberitemshadowing.client.RisClient;

/**
 * Servidor dedicado (como un server multijugador): el link anda con la sincronización por red real,
 * y la lista de ítems permitidos solo la cambian los operadores.
 */
public class RisServerTest implements FabricClientGameTest {
	private static final Logger LOG = LoggerFactory.getLogger("rememberitemshadowing-test");

	private static final BlockPos STAND = new BlockPos(40, 150, 40);
	private static final BlockPos MIRROR = STAND.offset(3, 0, 0);
	private static final BlockPos HOPPER = MIRROR.above();
	private static final BlockPos PROVISION = MIRROR.above(2);
	private static final Identifier ARROW = Identifier.withDefaultNamespace("arrow");
	private static final int OFF = LinkSlot.OFFHAND;

	@Override
	public void runTest(ClientGameTestContext ctx) {
		try (TestDedicatedServerContext server = ctx.worldBuilder().createServer();
			 TestDedicatedServerConnection conn = server.connect()) {
			String name = server.computeOnServer(s -> player(s).getName().getString());
			server.runCommand("deop " + name); // jugador común
			server.runCommand("gamemode survival " + name);
			server.runCommand("effect give @a minecraft:resistance infinite 255 true");
			server.runCommand(cmd("tp @a %s", STAND));
			ctx.waitTicks(20);
			conn.waitForChunksRender();
			server.runCommand(String.format("fill %d %d %d %d %d %d minecraft:stone",
					STAND.getX() - 2, STAND.getY() - 1, STAND.getZ() - 2, STAND.getX() + 4, STAND.getY() - 1, STAND.getZ() + 2));
			server.runCommand(cmd("tp @a %s", STAND));
			server.runCommand(cmd("setblock %s minecraft:chest", PROVISION));
			server.runCommand(cmd("setblock %s minecraft:hopper[facing=down]", HOPPER));
			server.runCommand(cmd("setblock %s minecraft:chest", MIRROR));
			server.runCommand("item replace entity @a weapon.offhand with minecraft:firework_rocket 10");
			ctx.waitTicks(5);

			step("S1. servidor dedicado: linkear y que la tolva llene la mano (sincronizado al cliente)");
			server.runOnServer(s -> {
				ServerPlayer p = player(s);
				check(LinkManager.link(p, p.level(), MIRROR, OFF), "link() devolvió false en el servidor dedicado");
			});
			server.runCommand(cmd("item replace block %s container.0 with minecraft:firework_rocket 30", PROVISION));
			ctx.waitFor(mc -> mc.player != null && mc.player.getOffhandItem().getCount() == 40, 600);
			server.runOnServer(s -> check(isActive(s) && player(s).getOffhandItem() == LinkManager.eligible(
					s.overworld().getBlockEntity(MIRROR)).getItem(0), "jugador y cofre no comparten el stack"));

			step("S2. jugador sin op: no puede cambiar la lista de ítems");
			ctx.runOnClient(mc -> RisClient.lastState = null);
			ctx.runOnClient(mc -> mc.player.connection.sendCommand("rememberitemshadowing items add minecraft:arrow"));
			conn.waitForServerboundPackets();
			ctx.waitTicks(5);
			check(!RisConfig.list().contains(ARROW), "un jugador sin op agregó un ítem a la lista");
			ctx.runOnClient(mc -> RisClient.requestState());
			ctx.waitFor(mc -> RisClient.lastState != null, 200);
			check(!ctx.computeOnClient(mc -> RisClient.lastState.canEdit()), "el menú cree que un jugador sin op puede editar");

			step("S3. jugador sin op: sí puede usar sus links (off / on)");
			ctx.runOnClient(mc -> mc.player.connection.sendCommand("rememberitemshadowing off offhand"));
			server.waitFor(s -> link(s) != null && !link(s).enabled, 200);
			ctx.runOnClient(mc -> mc.player.connection.sendCommand("rememberitemshadowing on offhand"));
			server.waitFor(RisServerTest::isActive, 200);
			ctx.waitFor(mc -> mc.player.getOffhandItem().getCount() == 40, 200);

			step("S4. con op: puede cambiar la lista");
			server.runCommand("op " + name);
			ctx.waitTicks(5);
			ctx.runOnClient(mc -> mc.player.connection.sendCommand("rememberitemshadowing items add minecraft:arrow"));
			conn.waitForServerboundPackets();
			server.waitFor(s -> RisConfig.list().contains(ARROW), 200);
			ctx.runOnClient(mc -> RisClient.lastState = null);
			ctx.runOnClient(mc -> RisClient.requestState());
			ctx.waitFor(mc -> RisClient.lastState != null && RisClient.lastState.canEdit(), 200);
			server.runCommand("rememberitemshadowing items remove minecraft:arrow");
		}
		LOG.info("[rememberitemshadowing-test] SERVIDOR DEDICADO OK");
	}

	private static void step(String name) {
		LOG.info("[rememberitemshadowing-test] {}", name);
	}

	private static String cmd(String format, BlockPos pos) {
		return String.format(format, pos.getX() + " " + pos.getY() + " " + pos.getZ());
	}

	private static ServerPlayer player(MinecraftServer s) {
		return s.getPlayerList().getPlayers().getFirst();
	}

	private static LinkData.Link link(MinecraftServer s) {
		return LinkData.get(s).get(player(s).getUUID(), OFF);
	}

	private static boolean isActive(MinecraftServer s) {
		LinkData.Link l = link(s);
		return l != null && l.enabled && l.active;
	}

	private static void check(boolean ok, String message) {
		if (!ok) throw new AssertionError("[rememberitemshadowing-test] " + message);
	}
}
