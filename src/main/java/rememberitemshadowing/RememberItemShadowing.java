package rememberitemshadowing;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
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
import rememberitemshadowing.LinkData.Link;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class RememberItemShadowing implements ModInitializer {
	public static final String MOD_ID = "rememberitemshadowing";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static final SuggestionProvider<CommandSourceStack> SLOTS =
			(ctx, b) -> SharedSuggestionProvider.suggest(LinkSlot.argNames(), b);
	private static final SuggestionProvider<CommandSourceStack> SLOTS_AND_ALL = (ctx, b) -> {
		List<String> names = new ArrayList<>(LinkSlot.argNames());
		names.add("all");
		return SharedSuggestionProvider.suggest(names, b);
	};
	private static final SuggestionProvider<CommandSourceStack> ALLOWED_ITEMS =
			(ctx, b) -> SharedSuggestionProvider.suggest(RisConfig.list().stream().map(Identifier::toString), b);

	@Override
	public void onInitialize() {
		Migration.config();
		RisConfig.load();
		RisNet.register();

		ServerLifecycleEvents.SERVER_STARTING.register(Migration::world);

		ServerTickEvents.END_SERVER_TICK.register(LinkManager::tick);
		ServerChunkEvents.CHUNK_UNLOAD.register(LinkManager::onChunkUnload);
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> LinkManager.onDisconnect(server, handler.player));
		ServerLifecycleEvents.SERVER_STOPPING.register(LinkManager::onServerStopping);
		CommandRegistrationCallback.EVENT.register((dispatcher, ctx, selection) -> registerCommands(dispatcher, ctx));

		// Shift + clic derecho a un cofre con la mano principal vacía y un ítem permitido en la secundaria → linkear la mano secundaria.
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (hand != InteractionHand.MAIN_HAND || !player.isShiftKeyDown() || !player.getMainHandItem().isEmpty()
					|| !RisConfig.isAllowed(player.getOffhandItem())
					|| LinkManager.eligible(level.getBlockEntity(hit.getBlockPos())) == null) {
				return InteractionResult.PASS;
			}
			if (player instanceof ServerPlayer sp && level instanceof ServerLevel sl) {
				LinkManager.link(sp, sl, hit.getBlockPos(), LinkSlot.OFFHAND);
			}
			return InteractionResult.SUCCESS;
		});
	}

	/**
	 * Quién puede cambiar la lista de ítems permitidos: operadores (nivel 2) o el dueño de un mundo
	 * de un jugador (aunque no tenga trucos activados).
	 */
	public static boolean canEditList(CommandSourceStack src) {
		if (Commands.<CommandSourceStack>hasPermission(Commands.LEVEL_GAMEMASTERS).test(src)) return true;
		ServerPlayer p = src.getPlayer();
		return p != null && src.getServer().isSingleplayerOwner(p.nameAndId());
	}

	private static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext buildCtx) {
		LiteralCommandNode<CommandSourceStack> main = dispatcher.register(Commands.literal("ris")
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
				.then(unlink("unlink"))
				.then(unlink("borrar"))
				.then(Commands.literal("status").executes(RememberItemShadowing::cmdStatus))
				.then(Commands.literal("items")
						.executes(RememberItemShadowing::cmdItemsList)
						.then(Commands.literal("add").requires(RememberItemShadowing::canEditList)
								.then(Commands.argument("item", ItemArgument.item(buildCtx))
										.executes(ctx -> cmdItemsAdd(ctx, ItemArgument.getItem(ctx, "item").item().value().getDefaultInstance()))))
						.then(Commands.literal("addhand").requires(RememberItemShadowing::canEditList)
								.executes(ctx -> cmdItemsAdd(ctx, ctx.getSource().getPlayerOrException().getMainHandItem())))
						.then(Commands.literal("remove").requires(RememberItemShadowing::canEditList)
								.then(Commands.argument("item", IdentifierArgument.id()).suggests(ALLOWED_ITEMS)
										.executes(ctx -> cmdItemsRemove(ctx, IdentifierArgument.getId(ctx, "item"))))))
				.then(Commands.literal("reload").requires(RememberItemShadowing::canEditList).executes(ctx -> {
					RisConfig.load();
					ok(ctx, tr("reloaded"));
					return 1;
				})));

		// Nombre largo, y los nombres viejos del mod (Rocket Link, ItemShadows) para que sigan andando.
		for (String alias : List.of(MOD_ID, "itemshadows", "rocketlink")) {
			dispatcher.register(Commands.literal(alias)
					.executes(ctx -> cmdLink(ctx, LinkSlot.OFFHAND))
					.redirect(main));
		}
	}

	private static LiteralArgumentBuilder<CommandSourceStack> unlink(String literal) {
		return Commands.literal(literal)
				.then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOTS)
						.executes(ctx -> cmdForget(ctx, slotArg(ctx))));
	}

	private static int slotArg(CommandContext<CommandSourceStack> ctx) {
		return LinkSlot.parse(StringArgumentType.getString(ctx, "slot"));
	}

	private static Component tr(String key, Object... args) {
		return Text.tr("cmd." + key, args);
	}

	private static void fail(CommandContext<CommandSourceStack> ctx, Component text) {
		ctx.getSource().sendFailure(Text.chat(text));
	}

	private static void ok(CommandContext<CommandSourceStack> ctx, Component text) {
		ctx.getSource().sendSuccess(() -> Text.chat(text), false);
	}

	private static int done(ServerPlayer p, boolean success) {
		RisNet.sendState(p);
		return success ? 1 : 0;
	}

	private static int cmdLink(CommandContext<CommandSourceStack> ctx, int invIndex) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		if (invIndex < 0) {
			fail(ctx, tr("invalid_slot"));
			return 0;
		}
		HitResult hit = p.pick(p.blockInteractionRange(), 1.0f, false);
		if (!(hit instanceof BlockHitResult bhr) || hit.getType() != HitResult.Type.BLOCK) {
			fail(ctx, tr("look_at_chest"));
			return 0;
		}
		return done(p, LinkManager.link(p, p.level(), bhr.getBlockPos(), invIndex));
	}

	private static int cmdOn(CommandContext<CommandSourceStack> ctx, int invIndex) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		if (invIndex < 0) {
			fail(ctx, tr("invalid_slot"));
			return 0;
		}
		return done(p, LinkManager.enable(p, invIndex));
	}

	private static int cmdOff(CommandContext<CommandSourceStack> ctx, String arg) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		MinecraftServer server = p.level().getServer();
		LinkData data = LinkData.get(server);
		Collection<Link> targets;
		if (arg == null || arg.equalsIgnoreCase("all") || arg.equalsIgnoreCase("todos")) {
			targets = data.of(p.getUUID());
		} else {
			int idx = LinkSlot.parse(arg);
			if (idx < 0) {
				fail(ctx, tr("invalid_slot_all"));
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
			fail(ctx, tr("nothing_to_disable"));
			return done(p, false);
		}
		ok(ctx, n == 1 ? tr("disabled_one") : tr("disabled_many", n));
		return done(p, true);
	}

	private static int cmdForget(CommandContext<CommandSourceStack> ctx, int invIndex) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		MinecraftServer server = p.level().getServer();
		Link l = invIndex < 0 ? null : LinkData.get(server).get(p.getUUID(), invIndex);
		if (l == null) {
			fail(ctx, tr("no_link"));
			return 0;
		}
		LinkManager.forget(server, l, null);
		ok(ctx, tr("unlinked", LinkSlot.displayName(invIndex)));
		return done(p, true);
	}

	private static int cmdStatus(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		Collection<Link> links = LinkData.get(p.level().getServer()).of(p.getUUID());
		if (links.isEmpty()) {
			ok(ctx, tr("no_links"));
			return 1;
		}
		for (Link l : links) {
			ok(ctx, tr("status_line", LinkSlot.displayName(l.invIndex), LinkManager.where(l),
					Text.state(LinkManager.state(l)), Text.items(LinkManager.current(p, l))));
		}
		return 1;
	}

	private static int cmdItemsList(CommandContext<CommandSourceStack> ctx) {
		List<String> names = new ArrayList<>();
		for (Identifier id : RisConfig.list()) names.add(id.toString());
		ok(ctx, tr("items_list", names.isEmpty() ? tr("items_none") : String.join(", ", names)));
		return 1;
	}

	private static int cmdItemsAdd(CommandContext<CommandSourceStack> ctx, ItemStack stack) throws CommandSyntaxException {
		if (stack.isEmpty()) {
			fail(ctx, tr("hand_empty"));
			return 0;
		}
		if (stack.getMaxStackSize() <= 1) {
			fail(ctx, tr("not_stackable", stack.getHoverName()));
			return 0;
		}
		Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
		if (RisConfig.add(id)) ok(ctx, tr("added", id.toString()));
		else fail(ctx, tr("already_listed", id.toString()));
		if (ctx.getSource().getPlayer() != null) RisNet.sendState(ctx.getSource().getPlayer());
		return 1;
	}

	private static int cmdItemsRemove(CommandContext<CommandSourceStack> ctx, Identifier id) {
		if (RisConfig.remove(id)) ok(ctx, tr("removed", id.toString()));
		else fail(ctx, tr("not_listed", id.toString()));
		if (ctx.getSource().getPlayer() != null) RisNet.sendState(ctx.getSource().getPlayer());
		return 1;
	}
}
