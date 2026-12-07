package itemshadows;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Paquetes entre el menú (cliente) y el servidor. El menú pide el estado con
 * {@link RequestState}; las acciones las manda como comandos {@code /itemshadows ...}.
 */
public final class ItemShadowsNet {
	private ItemShadowsNet() {}

	/** Lo que el menú muestra de un link. */
	public record LinkView(int invIndex, String state, String where, ItemStack item) {
		static final StreamCodec<RegistryFriendlyByteBuf, LinkView> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, LinkView::invIndex,
				ByteBufCodecs.STRING_UTF8, LinkView::state,
				ByteBufCodecs.STRING_UTF8, LinkView::where,
				ItemStack.OPTIONAL_STREAM_CODEC, LinkView::item,
				LinkView::new);
	}

	/** Servidor → cliente: links del jugador y lista de ítems permitidos. */
	public record State(List<LinkView> links, List<ItemStack> whitelist) implements CustomPacketPayload {
		public static final Type<State> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ItemShadows.MOD_ID, "state"));
		static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = StreamCodec.composite(
				LinkView.CODEC.apply(ByteBufCodecs.list()), State::links,
				ItemStack.OPTIONAL_LIST_STREAM_CODEC, State::whitelist,
				State::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** Cliente → servidor: "mandame el estado". */
	public record RequestState() implements CustomPacketPayload {
		public static final RequestState INSTANCE = new RequestState();
		public static final Type<RequestState> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ItemShadows.MOD_ID, "request_state"));
		static final StreamCodec<RegistryFriendlyByteBuf, RequestState> CODEC = StreamCodec.unit(INSTANCE);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	public static void register() {
		PayloadTypeRegistry.clientboundPlay().register(State.TYPE, State.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(RequestState.TYPE, RequestState.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(RequestState.TYPE, (payload, ctx) -> sendState(ctx.player()));
	}

	public static void sendState(ServerPlayer p) {
		if (!ServerPlayNetworking.canSend(p, State.TYPE)) return;
		List<LinkView> views = new ArrayList<>();
		for (LinkData.Link link : LinkData.get(p.level().getServer()).of(p.getUUID())) {
			views.add(new LinkView(link.invIndex, LinkManager.state(link), LinkManager.where(link),
					LinkManager.current(p, link).copy()));
		}
		List<ItemStack> items = new ArrayList<>();
		for (Identifier id : ItemShadowsConfig.list()) {
			BuiltInRegistries.ITEM.getOptional(id).ifPresent(item -> items.add(item.getDefaultInstance()));
		}
		ServerPlayNetworking.send(p, new State(views, items));
	}
}
