package itemshadows;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import itemshadows.LinkData.Link;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class ItemShadows implements ModInitializer {
	public static final String MOD_ID = "itemshadows";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static final SuggestionProvider<CommandSourceStack> SLOTS =
			(ctx, b) -> SharedSuggestionProvider.suggest(LinkSlot.argNames(), b);
	private static final SuggestionProvider<CommandSourceStack> SLOTS_AND_ALL = (ctx, b) -> {
		List<String> names = new ArrayList<>(LinkSlot.argNames());
		names.add("todos");
		return SharedSuggestionProvider.suggest(names, b);
	};
	private static final SuggestionProvider<CommandSourceStack> ALLOWED_ITEMS =
			(ctx, b) -> SharedSuggestionProvider.suggest(ItemShadowsConfig.list().stream().map(Identifier::toString), b);

	@Override
	public void onInitialize() {
		Migration.config();
		ItemShadowsConfig.load();
		ItemShadowsNet.register();

		ServerLifecycleEvents.SERVER_STARTING.register(Migration::world);

		ServerTickEvents.END_SERVER_TICK.register(LinkManager::tick);
		ServerChunkEvents.CHUNK_UNLOAD.register(LinkManager::onChunkUnload);
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> LinkManager.onDisconnect(server, handler.player));
		ServerLifecycleEvents.SERVER_STOPPING.register(LinkManager::onServerStopping);
		CommandRegistrationCallback.EVENT.register((dispatcher, ctx, selection) -> registerCommands(dispatcher, ctx));

		// Shift + clic derecho a un cofre con la mano principal vacía y un ítem permitido en la secundaria → linkear la mano secundaria.
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (hand != InteractionHand.MAIN_HAND || !player.isShiftKeyDown() || !player.getMainHandItem().isEmpty()
					|| !ItemShadowsConfig.isAllowed(player.getOffhandItem())
					|| LinkManager.eligible(level.getBlockEntity(hit.getBlockPos())) == null) {
				return InteractionResult.PASS;
			}
			if (player instanceof ServerPlayer sp && level instanceof ServerLevel sl) {
				LinkManager.link(sp, sl, hit.getBlockPos(), LinkSlot.OFFHAND);
			}
			return InteractionResult.SUCCESS;
		});
	}

	private static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext buildCtx) {
		LiteralCommandNode<CommandSourceStack> main = dispatcher.register(Commands.literal("itemshadows")
				.executes(ctx -> cmdLink(ctx, LinkSlot.OFFHAND))
				.then(Commands.literal("link")
						.then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOTS)
								.executes(ctx -> cmdLink(ctx, slotArg(ctx)))))
				.then(Commands.literal("on")
						.then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOTS)
								.executes(ctx -> cmdOn(ctx, slotArg(ctx)))))
				.then(Commands.literal("off")
						.executes(ctx -> cmdOff(ctx, null))
						.then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOTS_AND_ALL)
								.executes(ctx -> cmdOff(ctx, StringArgumentType.getString(ctx, "slot")))))
				.then(Commands.literal("borrar")
						.then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOTS)
								.executes(ctx -> cmdForget(ctx, slotArg(ctx)))))
				.then(Commands.literal("status").executes(ItemShadows::cmdStatus))
				.then(Commands.literal("items")
						.executes(ItemShadows::cmdItemsList)
						.then(Commands.literal("add")
								.then(Commands.argument("item", ItemArgument.item(buildCtx))
										.executes(ctx -> cmdItemsAdd(ctx, ItemArgument.getItem(ctx, "item").item().value().getDefaultInstance()))))
						.then(Commands.literal("addhand")
								.executes(ctx -> cmdItemsAdd(ctx, ctx.getSource().getPlayerOrException().getMainHandItem())))
						.then(Commands.literal("remove")
								.then(Commands.argument("item", IdentifierArgument.id()).suggests(ALLOWED_ITEMS)
										.executes(ctx -> cmdItemsRemove(ctx, IdentifierArgument.getId(ctx, "item"))))))
				.then(Commands.literal("reload").executes(ctx -> {
					ItemShadowsConfig.load();
					ctx.getSource().sendSuccess(() -> Component.literal("[ItemShadows] Config recargada."), false);
					return 1;
				})));

		// Nombre viejo (Rocket Link), para que sigan andando los comandos que ya te sabés.
		dispatcher.register(Commands.literal("rocketlink")
				.executes(ctx -> cmdLink(ctx, LinkSlot.OFFHAND))
				.redirect(main));
	}

	private static int slotArg(CommandContext<CommandSourceStack> ctx) {
		return LinkSlot.parse(StringArgumentType.getString(ctx, "slot"));
	}

	private static void fail(CommandContext<CommandSourceStack> ctx, String text) {
		ctx.getSource().sendFailure(Component.literal("[ItemShadows] " + text));
	}

	private static void ok(CommandContext<CommandSourceStack> ctx, String text) {
		ctx.getSource().sendSuccess(() -> Component.literal("[ItemShadows] " + text), false);
	}

	private static int done(ServerPlayer p, boolean success) {
		ItemShadowsNet.sendState(p);
		return success ? 1 : 0;
	}

	private static int cmdLink(CommandContext<CommandSourceStack> ctx, int invIndex) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		if (invIndex < 0) {
			fail(ctx, "Slot inválido: usá mano o 1–9.");
			return 0;
		}
		HitResult hit = p.pick(p.blockInteractionRange(), 1.0f, false);
		if (!(hit instanceof BlockHitResult bhr) || hit.getType() != HitResult.Type.BLOCK) {
			fail(ctx, "Mirá a un cofre (a distancia de alcance) y repetí.");
			return 0;
		}
		return done(p, LinkManager.link(p, p.level(), bhr.getBlockPos(), invIndex));
	}

	private static int cmdOn(CommandContext<CommandSourceStack> ctx, int invIndex) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		if (invIndex < 0) {
			fail(ctx, "Slot inválido: usá mano o 1–9.");
			return 0;
		}
		return done(p, LinkManager.enable(p, invIndex));
	}

	private static int cmdOff(CommandContext<CommandSourceStack> ctx, String arg) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		MinecraftServer server = p.level().getServer();
		LinkData data = LinkData.get(server);
		Collection<Link> targets;
		if (arg == null || arg.equalsIgnoreCase("todos")) {
			targets = data.of(p.getUUID());
		} else {
			int idx = LinkSlot.parse(arg);
			if (idx < 0) {
				fail(ctx, "Slot inválido: usá mano, 1–9 o todos.");
				return 0;
			}
			Link l = data.get(p.getUUID(), idx);
			targets = l == null ? List.of() : List.of(l);
		}
		int n = 0;
		for (Link l : targets) {
			if (!l.enabled) continue;
			LinkManager.disable(server, l, null);
			n++;
		}
		if (n == 0) {
			fail(ctx, "No había ningún link activo para desactivar.");
			return done(p, false);
		}
		ok(ctx, (n == 1 ? "Link desactivado" : n + " links desactivados")
				+ ". Los ítems quedan con vos; el cofre queda recordado (/itemshadows on <slot>).");
		return done(p, true);
	}

	private static int cmdForget(CommandContext<CommandSourceStack> ctx, int invIndex) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		MinecraftServer server = p.level().getServer();
		Link l = invIndex < 0 ? null : LinkData.get(server).get(p.getUUID(), invIndex);
		if (l == null) {
			fail(ctx, "Ese slot no tiene link.");
			return 0;
		}
		LinkManager.forget(server, l, null);
		ok(ctx, LinkSlot.displayName(invIndex) + ": link borrado. Los ítems quedan con vos.");
		return done(p, true);
	}

	private static int cmdStatus(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		Collection<Link> links = LinkData.get(p.level().getServer()).of(p.getUUID());
		if (links.isEmpty()) {
			ok(ctx, "Sin links. Mirá un cofre y usá /itemshadows link <mano|1-9>, o abrí el menú con K.");
			return 1;
		}
		for (Link l : links) {
			ItemStack s = LinkManager.current(p, l);
			String items = s.isEmpty() ? "vacío" : s.getCount() + "× " + s.getHoverName().getString();
			ok(ctx, LinkSlot.displayName(l.invIndex) + " → cofre en " + LinkManager.where(l) + " · "
					+ LinkManager.state(l) + " · " + items);
		}
		return 1;
	}

	private static int cmdItemsList(CommandContext<CommandSourceStack> ctx) {
		List<String> names = new ArrayList<>();
		for (Identifier id : ItemShadowsConfig.list()) names.add(id.toString());
		ok(ctx, "Ítems permitidos: " + (names.isEmpty() ? "(ninguno)" : String.join(", ", names)));
		return 1;
	}

	private static int cmdItemsAdd(CommandContext<CommandSourceStack> ctx, ItemStack stack) throws CommandSyntaxException {
		if (stack.isEmpty()) {
			fail(ctx, "No tenés nada en la mano principal.");
			return 0;
		}
		if (stack.getMaxStackSize() <= 1) {
			fail(ctx, stack.getHoverName().getString() + " no se apila: la tolva no tendría a qué sumarle.");
			return 0;
		}
		Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
		if (ItemShadowsConfig.add(id)) ok(ctx, "Agregado a la lista: " + id);
		else fail(ctx, id + " ya estaba en la lista.");
		if (ctx.getSource().getPlayer() != null) ItemShadowsNet.sendState(ctx.getSource().getPlayer());
		return 1;
	}

	private static int cmdItemsRemove(CommandContext<CommandSourceStack> ctx, Identifier id) {
		if (ItemShadowsConfig.remove(id)) ok(ctx, "Quitado de la lista: " + id + ". Los links activos con ese ítem se desactivan al re-vincular.");
		else fail(ctx, id + " no estaba en la lista.");
		if (ctx.getSource().getPlayer() != null) ItemShadowsNet.sendState(ctx.getSource().getPlayer());
		return 1;
	}
}
