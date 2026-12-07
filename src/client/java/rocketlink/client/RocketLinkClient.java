package rocketlink.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import rocketlink.RocketLink;
import rocketlink.RocketLinkNet;

public class RocketLinkClient implements ClientModInitializer {
	/** Último estado recibido del servidor (null hasta que llegue el primero). */
	public static RocketLinkNet.State lastState;

	private static KeyMapping openMenu;

	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(RocketLink.MOD_ID, "main"));
		openMenu = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.rocketlink.menu", InputConstants.Type.KEYBOARD, InputConstants.KEY_K, category));

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (openMenu.consumeClick()) {
				if (mc.player != null && mc.gui.screen() == null) mc.gui.setScreen(new RocketLinkScreen(null));
			}
		});

		ClientPlayNetworking.registerGlobalReceiver(RocketLinkNet.State.TYPE, (payload, ctx) -> {
			lastState = payload;
			if (ctx.client().gui.screen() instanceof RocketLinkScreen screen) screen.onState(payload);
		});
	}

	static void requestState() {
		if (Minecraft.getInstance().player != null && ClientPlayNetworking.canSend(RocketLinkNet.RequestState.TYPE)) {
			ClientPlayNetworking.send(RocketLinkNet.RequestState.INSTANCE);
		}
	}
}
