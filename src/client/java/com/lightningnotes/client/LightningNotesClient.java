package com.lightningnotes.client;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LightningNotesClient implements ClientModInitializer {
	public static final String MOD_ID = "lightningnotes";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitializeClient() {
		LOGGER.info("LightningNotes client initialized!");
	}
}
