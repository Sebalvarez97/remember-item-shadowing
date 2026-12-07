package rocketlink;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class RocketLink implements ModInitializer {
	public static final String MOD_ID = "rocketlink";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		RocketLinkConfig.load();

		ServerTickEvents.END_SERVER_TICK.register(LinkManager::tick);
		ServerChunkEvents.CHUNK_UNLOAD.register(LinkManager::onChunkUnload);
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> LinkManager.onDisconnect(server, handler.player));
		ServerLifecycleEvents.SERVER_STOPPING.register(LinkManager::onServerStopping);
		CommandRegistrationCallback.EVENT.register((dispatcher, ctx, selection) -> registerCommands(dispatcher));

		// Shift + clic derecho a un cofre con la mano principal vacía y cohetes en la secundaria → linkear.
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (hand != InteractionHand.MAIN_HAND || !player.isShiftKeyDown() || !player.getMainHandItem().isEmpty()
					|| !RocketLinkConfig.isAllowed(player.getOffhandItem())
					|| LinkManager.eligible(level.getBlockEntity(hit.getBlockPos())) == null) {
				return InteractionResult.PASS;
			}
			if (player instanceof ServerPlayer sp && level instanceof ServerLevel sl) {
				LinkManager.link(sp, sl, hit.getBlockPos());
			}
			return InteractionResult.SUCCESS;
		});
	}

	private static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("rocketlink")
				.executes(RocketLink::cmdLink)
				.then(Commands.literal("off").executes(RocketLink::cmdOff))
				.then(Commands.literal("status").executes(RocketLink::cmdStatus))
				.then(Commands.literal("reload").executes(ctx -> {
					RocketLinkConfig.load();
					ctx.getSource().sendSuccess(() -> Component.literal("[RocketLink] Config recargada."), false);
					return 1;
				})));
	}

	private static int cmdLink(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		HitResult hit = p.pick(p.blockInteractionRange(), 1.0f, false);
		if (!(hit instanceof BlockHitResult bhr) || hit.getType() != HitResult.Type.BLOCK) {
			ctx.getSource().sendFailure(Component.literal("[RocketLink] Mirá a un cofre (a distancia de alcance) y repetí el comando."));
			return 0;
		}
		return LinkManager.link(p, p.level(), bhr.getBlockPos()) ? 1 : 0;
	}

	private static int cmdOff(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		LinkData.Link link = LinkManager.get(p.level().getServer(), p.getUUID());
		if (link == null) {
			ctx.getSource().sendFailure(Component.literal("[RocketLink] No tenés ningún link."));
			return 0;
		}
		LinkManager.unlinkPlayerKeeps(p.level().getServer(), link, "Link cortado. Los ítems quedan en tu mano; el slot del cofre queda vacío.");
		return 1;
	}

	private static int cmdStatus(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		String s = LinkManager.status(p.level().getServer(), p);
		ctx.getSource().sendSuccess(() -> Component.literal("[RocketLink] " + s), false);
		return 1;
	}
}
