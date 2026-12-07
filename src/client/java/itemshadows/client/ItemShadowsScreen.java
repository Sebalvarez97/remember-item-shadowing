package itemshadows.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import itemshadows.LinkManager;
import itemshadows.LinkSlot;
import itemshadows.ItemShadowsNet;
import itemshadows.ItemShadowsNet.LinkView;

import java.util.List;

/**
 * Menú de ItemShadows (tecla K o Mod Menu). Dos pestañas:
 * <ul>
 *   <li><b>Links</b>: una fila por slot (mano secundaria, barra 1–9) para linkear, activar,
 *   desactivar o borrar.</li>
 *   <li><b>Ítems permitidos</b>: la lista, con "agregar el de la mano".</li>
 * </ul>
 * Las acciones se mandan como comandos {@code /itemshadows ...}; el estado lo manda el servidor.
 * El tamaño de las filas se adapta a la altura de la ventana para que siempre entren las 10.
 */
public class ItemShadowsScreen extends Screen {
	private enum Tab { LINKS, ITEMS }

	private static final int PANEL_W = 360;
	private static final int HEADER_Y = 4;
	private static final int TOP = 30;

	private static final int WHITE = 0xFFFFFFFF;
	private static final int GRAY = 0xFFAAAAAA;
	private static final int GREEN = 0xFF55FF55;
	private static final int YELLOW = 0xFFFFFF55;

	private static Tab tab = Tab.LINKS;
	private static int itemsPage = 0;

	private final Screen parent;
	private ItemShadowsNet.State state;
	private String structure = "";
	private int ticks;

	// Calculados en init() según la altura de la ventana.
	private int row = 21;
	private int btnH = 20;
	private int itemsTop;
	private int itemsPerPage = 8;

	public ItemShadowsScreen(Screen parent) {
		super(Component.literal("ItemShadows"));
		this.parent = parent;
		this.state = ItemShadowsClient.lastState;
	}

	// ------------------------------------------------------------------ armado

	@Override
	protected void init() {
		int left = left();
		addRenderableWidget(Button.builder(Component.literal("Listo"), b -> onClose())
				.bounds(left + PANEL_W - 50, HEADER_Y, 50, 20).build());
		if (minecraft.player == null) return;

		row = Math.max(18, Math.min(22, (height - TOP - 2) / LinkSlot.all().size()));
		btnH = Math.min(20, row - 1);
		itemsTop = TOP + btnH + 6;
		itemsPerPage = Math.max(1, (height - itemsTop - 2) / row);

		if (state == null) ItemShadowsClient.requestState();
		structure = structureOf(state);

		addRenderableWidget(tabButton("Links", Tab.LINKS, left + 76, 60));
		addRenderableWidget(tabButton("Ítems permitidos", Tab.ITEMS, left + 140, 104));

		if (state == null) return;
		if (tab == Tab.LINKS) initLinks(left);
		else initItems(left);
	}

	private Button tabButton(String label, Tab which, int x, int w) {
		Button b = Button.builder(Component.literal(label), btn -> {
			tab = which;
			rebuildWidgets();
		}).bounds(x, HEADER_Y, w, 20).build();
		b.active = tab != which;
		return b;
	}

	private void initLinks(int left) {
		boolean looking = lookingAtChest();
		List<Integer> slots = LinkSlot.all();
		for (int i = 0; i < slots.size(); i++) {
			int idx = slots.get(i);
			int y = TOP + i * row;
			String arg = LinkSlot.argName(idx);
			LinkView v = view(idx);
			if (v == null) {
				Button b = Button.builder(Component.literal("Linkear al cofre que miro"), btn -> command("itemshadows link " + arg))
						.bounds(left + 214, y, 146, btnH).build();
				b.active = looking;
				if (!looking) b.setTooltip(Tooltip.create(Component.literal(
						"Cerrá el menú, mirá el cofre espejo (de cerca) y volvé a abrirlo con K.")));
				addRenderableWidget(b);
			} else {
				boolean enabled = !v.state().equals("DESACTIVADO");
				Button toggle = Button.builder(Component.literal(enabled ? "Desactivar" : "Activar"),
						btn -> command("itemshadows " + (enabled ? "off " : "on ") + arg)).bounds(left + 214, y, 80, btnH).build();
				toggle.setTooltip(Tooltip.create(Component.literal(enabled
						? "Corta el link. Los ítems quedan con vos y el cofre queda recordado."
						: "Vuelve a linkear con el mismo cofre (aunque estés lejos).")));
				addRenderableWidget(toggle);
				Button forget = Button.builder(Component.literal("Borrar"), btn -> command("itemshadows borrar " + arg))
						.bounds(left + 298, y, 62, btnH).build();
				forget.setTooltip(Tooltip.create(Component.literal("Corta el link y olvida el cofre. Los ítems quedan con vos.")));
				addRenderableWidget(forget);
			}
		}
	}

	private void initItems(int left) {
		List<ItemStack> items = state.whitelist();
		int pages = Math.max(1, (items.size() + itemsPerPage - 1) / itemsPerPage);
		itemsPage = Math.max(0, Math.min(itemsPage, pages - 1));

		// Fila de arriba: agregar + paginado.
		ItemStack hand = minecraft.player.getMainHandItem();
		boolean listed = items.stream().anyMatch(s -> s.getItem() == hand.getItem());
		String label = hand.isEmpty() ? "Agregar el ítem de la mano principal" : "Agregar " + hand.getHoverName().getString();
		Button add = Button.builder(Component.literal(label), b -> command("itemshadows items addhand"))
				.bounds(left, TOP, PANEL_W - 48, btnH).build();
		add.active = !hand.isEmpty() && hand.getMaxStackSize() > 1 && !listed;
		if (hand.isEmpty()) add.setTooltip(Tooltip.create(Component.literal("Cerrá el menú, agarrá el ítem en la mano principal y volvé a abrirlo.")));
		else if (hand.getMaxStackSize() <= 1) add.setTooltip(Tooltip.create(Component.literal("Ese ítem no se apila: la tolva no tendría a qué sumarle.")));
		else if (listed) add.setTooltip(Tooltip.create(Component.literal("Ya está en la lista.")));
		else add.setTooltip(Tooltip.create(Component.literal("Tiene que apilarse (más de 1 por slot) para que la tolva le pueda sumar.")));
		addRenderableWidget(add);

		Button prev = Button.builder(Component.literal("<"), b -> { itemsPage--; rebuildWidgets(); })
				.bounds(left + PANEL_W - 44, TOP, 20, btnH).build();
		prev.active = itemsPage > 0;
		Button next = Button.builder(Component.literal(">"), b -> { itemsPage++; rebuildWidgets(); })
				.bounds(left + PANEL_W - 20, TOP, 20, btnH).build();
		next.active = itemsPage < pages - 1;
		addRenderableWidget(prev);
		addRenderableWidget(next);

		int from = itemsPage * itemsPerPage;
		for (int i = from; i < Math.min(items.size(), from + itemsPerPage); i++) {
			String id = BuiltInRegistries.ITEM.getKey(items.get(i).getItem()).toString();
			int y = itemsTop + (i - from) * row;
			addRenderableWidget(Button.builder(Component.literal("Quitar"), b -> command("itemshadows items remove " + id))
					.bounds(left + PANEL_W - 62, y, 62, btnH).build());
		}
	}

	// ------------------------------------------------------------------ dibujo

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		super.extractRenderState(g, mouseX, mouseY, delta);
		int left = left();
		g.text(font, title, left, HEADER_Y + 6, WHITE);

		if (minecraft.player == null) {
			g.centeredText(font, "Abrí este menú dentro de un mundo (tecla K).", width / 2, height / 2 - 10, GRAY);
			return;
		}
		if (state == null) {
			g.centeredText(font, "Cargando…", width / 2, TOP + 20, GRAY);
			return;
		}
		if (tab == Tab.LINKS) drawLinks(g, left);
		else drawItems(g, left);
	}

	private void drawLinks(GuiGraphicsExtractor g, int left) {
		List<Integer> slots = LinkSlot.all();
		int iconDy = (btnH - 16) / 2;
		for (int i = 0; i < slots.size(); i++) {
			int idx = slots.get(i);
			int y = TOP + i * row;
			LinkView v = view(idx);
			ItemStack icon = v != null ? v.item() : minecraft.player.getInventory().getItem(idx);
			g.item(icon, left, y + iconDy);
			g.itemDecorations(font, icon, left, y + iconDy);
			g.text(font, LinkSlot.displayName(idx), left + 20, y, WHITE);
			if (v == null) {
				g.text(font, "sin link", left + 20, y + 9, GRAY);
			} else {
				String st = v.state();
				int color = st.equals("ACTIVO") ? GREEN : st.equals("SUSPENDIDO") ? YELLOW : GRAY;
				g.text(font, st, left + 110, y, color);
				g.text(font, "cofre " + v.where(), left + 20, y + 9, GRAY);
			}
		}
	}

	private void drawItems(GuiGraphicsExtractor g, int left) {
		List<ItemStack> items = state.whitelist();
		if (items.isEmpty()) g.text(font, "La lista está vacía: no se puede linkear nada.", left, itemsTop + 4, GRAY);
		int from = itemsPage * itemsPerPage;
		int iconDy = (btnH - 16) / 2;
		for (int i = from; i < Math.min(items.size(), from + itemsPerPage); i++) {
			ItemStack s = items.get(i);
			int y = itemsTop + (i - from) * row;
			g.item(s, left, y + iconDy);
			g.text(font, s.getHoverName().getString(), left + 20, y, WHITE);
			g.text(font, BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), left + 20, y + 9, GRAY);
		}
	}

	// ------------------------------------------------------------------ estado

	@Override
	public void tick() {
		if (++ticks % 10 == 0) ItemShadowsClient.requestState();
	}

	void onState(ItemShadowsNet.State s) {
		state = s;
		// Solo se rearman los botones si cambió algo que los afecta; las cantidades se dibujan solas.
		if (!structureOf(s).equals(structure)) rebuildWidgets();
	}

	private static String structureOf(ItemShadowsNet.State s) {
		if (s == null) return "";
		StringBuilder sb = new StringBuilder();
		for (LinkView v : s.links()) sb.append(v.invIndex()).append(v.state()).append(';');
		sb.append('|');
		for (ItemStack i : s.whitelist()) sb.append(BuiltInRegistries.ITEM.getKey(i.getItem())).append(';');
		return sb.toString();
	}

	private LinkView view(int invIndex) {
		if (state == null) return null;
		for (LinkView v : state.links()) if (v.invIndex() == invIndex) return v;
		return null;
	}

	private int left() {
		return width / 2 - PANEL_W / 2;
	}

	private boolean lookingAtChest() {
		HitResult hit = minecraft.hitResult;
		return hit instanceof BlockHitResult bhr && hit.getType() == HitResult.Type.BLOCK && minecraft.level != null
				&& LinkManager.eligible(minecraft.level.getBlockEntity(bhr.getBlockPos())) != null;
	}

	private void command(String cmd) {
		if (minecraft.player != null) minecraft.player.connection.sendCommand(cmd);
	}

	@Override
	public boolean isPauseScreen() {
		return false; // así la tolva sigue andando y ves las cantidades subir
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}
}
