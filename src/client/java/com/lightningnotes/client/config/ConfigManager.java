package com.lightningnotes.client.config;

import com.lightningnotes.client.LightningNotesClient;
import com.lightningnotes.config.LightningNotesConfig;
import com.lightningnotes.storage.NoteStorage;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Path;

public final class ConfigManager {
	private static LightningNotesConfig config;
	private static final NoteStorage NOTE_STORAGE = new NoteStorage();

	private ConfigManager() {
	}

	public static void init() {
		config = LightningNotesConfig.load(getConfigDir());
		try {
			NOTE_STORAGE.load(getResolvedNotePath());
		} catch (IOException e) {
			LightningNotesClient.LOGGER.warn("Failed to load initial note file", e);
		}
	}

	public static LightningNotesConfig get() {
		if (config == null) {
			init();
		}
		return config;
	}

	public static void saveConfig() {
		try {
			get().save(getConfigDir());
		} catch (IOException e) {
			LightningNotesClient.LOGGER.error("Failed to save LightningNotes config", e);
		}
	}

	public static Path getConfigDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	public static Path getDefaultNotePath() {
		return LightningNotesConfig.getDefaultNotePath(getConfigDir());
	}

	public static Path getResolvedNotePath() {
		return get().resolveNotePath(getConfigDir());
	}

	public static NoteStorage getNoteStorage() {
		return NOTE_STORAGE;
	}

	public static String loadOrReloadNote() {
		try {
			return NOTE_STORAGE.reloadIfChanged(getResolvedNotePath());
		} catch (IOException e) {
			LightningNotesClient.LOGGER.warn("Failed to read note file {}", getResolvedNotePath(), e);
			return NOTE_STORAGE.getCachedContent();
		}
	}

	public static void saveNote(String content) {
		try {
			NOTE_STORAGE.save(getResolvedNotePath(), content);
		} catch (IOException e) {
			LightningNotesClient.LOGGER.error("Failed to save note file {}", getResolvedNotePath(), e);
		}
	}
}
