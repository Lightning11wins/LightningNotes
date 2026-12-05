package com.lightningnotes.client;

import com.lightningnotes.client.config.ConfigManager;
import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LightningNotesClient implements ClientModInitializer {
	public static final String MOD_ID = "lightningnotes";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitializeClient() {
		ConfigManager.init();
		LOGGER.info("LightningNotes client initialized!");
	}
}
