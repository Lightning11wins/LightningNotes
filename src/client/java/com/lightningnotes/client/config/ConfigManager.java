package com.lightningnotes.client.config;

import com.lightningnotes.client.LightningNotesClient;
import com.lightningnotes.config.LightningNotesConfig;
import com.lightningnotes.config.LightningNotesConfig.NotePathError;
import com.lightningnotes.config.LightningNotesConfig.NotePathResolution;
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
		NotePathResolution resolution = validateNotePath();
		if (!resolution.isValid()) {
			LightningNotesClient.LOGGER.warn("Failed to resolve note path '{}': {}", resolution.rawInput(), resolution.error());
			return;
		}
		try {
			NOTE_STORAGE.load(resolution.path());
		} catch (IOException e) {
			LightningNotesClient.LOGGER.warn("Failed to load initial note file {}", resolution.path(), e);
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

	public static NotePathResolution validateNotePath() {
		return get().validateNotePath(getConfigDir());
	}

	public static String getNotePathErrorKey(NotePathError error) {
		return switch (error) {
			case IS_DIRECTORY -> "screen.lightningnotes.config.path_error.directory";
			case PARENT_NOT_DIRECTORY -> "screen.lightningnotes.config.path_error.parent";
			case INVALID_SYNTAX -> "screen.lightningnotes.config.path_error.syntax";
		};
	}

	public static NoteStorage getNoteStorage() {
		return NOTE_STORAGE;
	}

	public static String loadOrReloadNote() {
		NotePathResolution resolution = validateNotePath();
		if (!resolution.isValid()) {
			LightningNotesClient.LOGGER.warn("Failed to resolve note path '{}': {}", resolution.rawInput(), resolution.error());
			return "";
		}
		try {
			return NOTE_STORAGE.reloadIfChanged(resolution.path());
		} catch (IOException e) {
			LightningNotesClient.LOGGER.warn("Failed to read note file {}", resolution.path(), e);
			return NOTE_STORAGE.getCachedContent();
		}
	}

	public static void saveNote(String content) {
		NotePathResolution resolution = validateNotePath();
		if (!resolution.isValid()) {
			LightningNotesClient.LOGGER.error("Failed to save note for invalid path '{}': {}", resolution.rawInput(), resolution.error());
			return;
		}
		try {
			NOTE_STORAGE.save(resolution.path(), content);
		} catch (IOException e) {
			LightningNotesClient.LOGGER.error("Failed to save note file {}", resolution.path(), e);
		}
	}
}
