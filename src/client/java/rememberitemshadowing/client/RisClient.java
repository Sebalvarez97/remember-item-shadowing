package rememberitemshadowing.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import rememberitemshadowing.RememberItemShadowing;
import rememberitemshadowing.RisNet;

public class RisClient implements ClientModInitializer {
	/** Último estado recibido del servidor (null hasta que llegue el primero). */
	public static RisNet.State lastState;

	private static KeyMapping openMenu;

	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(RememberItemShadowing.MOD_ID, "main"));
		openMenu = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.rememberitemshadowing.menu", InputConstants.Type.KEYBOARD, InputConstants.KEY_K, category));

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (openMenu.consumeClick()) {
				if (mc.player != null && mc.gui.screen() == null) mc.gui.setScreen(new RisScreen(null));
			}
		});

		ClientPlayNetworking.registerGlobalReceiver(RisNet.State.TYPE, (payload, ctx) -> {
			lastState = payload;
			if (ctx.client().gui.screen() instanceof RisScreen screen) screen.onState(payload);
		});
	}

	public static void requestState() {
		if (Minecraft.getInstance().player != null && ClientPlayNetworking.canSend(RisNet.RequestState.TYPE)) {
			ClientPlayNetworking.send(RisNet.RequestState.INSTANCE);
		}
	}
}
