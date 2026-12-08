package com.lightningnotes.client;

import com.lightningnotes.client.compat.ClientCompat;
import com.lightningnotes.client.config.ConfigManager;
import com.lightningnotes.client.hud.PinnedNotesHud;
import com.lightningnotes.client.render.PlayerHeadCache;
import com.lightningnotes.client.ui.NotesScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LightningNotesClient implements ClientModInitializer {
	public static final String MOD_ID = "lightningnotes";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static KeyMapping openNotesKey;
	private static int lastHurtTime = 0;
	private static float lastHealth = -1.0f;

	@Override
	public void onInitializeClient() {
		ConfigManager.init();

		KeyMapping.Category category = KeyMapping.Category.register(
			Identifier.fromNamespaceAndPath(MOD_ID, "general")
		);

		openNotesKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.lightningnotes.open_notes",
			InputConstants.KEY_N,
			category
		));

		HudElementRegistry.addLast(
			Identifier.fromNamespaceAndPath(MOD_ID, "pinned_notes"),
			PinnedNotesHud::extractRenderState
		);

		ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
			Identifier.fromNamespaceAndPath(MOD_ID, "player_head_cache"),
			(ResourceManagerReloadListener) resourceManager -> PlayerHeadCache.clearGrayscaleFaces()
		);

		ClientTickEvents.END_CLIENT_TICK.register(LightningNotesClient::onClientTick);
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			ConfigManager.shutdownSync();
			PlayerHeadCache.shutdown();
		});
		LOGGER.info("LightningNotes client initialized!");
	}

	private static void onClientTick(Minecraft mc) {
		PlayerHeadCache.onClientTick(mc);
		boolean shouldPoll = (mc.player != null && mc.level != null && ConfigManager.get().isPinned())
			|| (ClientCompat.getScreen(mc) instanceof NotesScreen);
		ConfigManager.setPollingActive(shouldPoll);

		if (mc.player == null) {
			lastHurtTime = 0;
			lastHealth = -1.0f;
			return;
		}

		// Auto-close the notes panel if the player takes damage
		int currentHurtTime = mc.player.hurtTime;
		float currentHealth = mc.player.getHealth();
		boolean tookDamage = (currentHurtTime > 0 && currentHurtTime > lastHurtTime)
			|| (lastHealth > 0.0f && currentHealth < lastHealth);
		lastHurtTime = currentHurtTime;
		lastHealth = currentHealth;

		if (tookDamage && ConfigManager.get().isAutoCloseOnDamage() && ClientCompat.getScreen(mc) instanceof NotesScreen notesScreen) {
			notesScreen.flushSave();
			ClientCompat.setScreen(mc, null);
			// Drain any queued key clicks so the panel doesn't immediately reopen on the same tick
			while (openNotesKey.consumeClick()) {
				// no-op
			}
			return;
		}

		while (openNotesKey.consumeClick()) {
			if (ClientCompat.getScreen(mc) == null) {
				ClientCompat.setScreen(mc, new NotesScreen(openNotesKey));
			}
		}
	}
}
