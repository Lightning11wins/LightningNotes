package com.lightningnotes.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public class LightningNotesConfig {
	public static final int MIN_PANEL_WIDTH = 140;
	public static final int MAX_PANEL_WIDTH = 560;
	public static final int DEFAULT_PANEL_WIDTH = 240;
	public static final float MIN_PANEL_OPACITY = 0.20f;
	public static final float DEFAULT_PANEL_OPACITY = 0.82f;
	public static final float MIN_HUD_OPACITY = 0.15f;
	public static final float DEFAULT_HUD_OPACITY = 0.55f;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public enum PanelSide {
		RIGHT,
		LEFT
	}

	private String noteFilePath = "";
	private PanelSide panelSide = PanelSide.RIGHT;
	private int panelWidth = DEFAULT_PANEL_WIDTH;
	private float panelOpacity = DEFAULT_PANEL_OPACITY;
	private float hudOpacity = DEFAULT_HUD_OPACITY;
	private boolean pauseSingleplayer = false;
	private boolean autoCloseOnDamage = true;
	private boolean reducedMotion = false;
	private boolean pinned = false;

	public LightningNotesConfig() {
	}

	public LightningNotesConfig copy() {
		LightningNotesConfig copy = new LightningNotesConfig();
		copy.noteFilePath = this.noteFilePath;
		copy.panelSide = this.panelSide;
		copy.panelWidth = this.panelWidth;
		copy.panelOpacity = this.panelOpacity;
		copy.hudOpacity = this.hudOpacity;
		copy.pauseSingleplayer = this.pauseSingleplayer;
		copy.autoCloseOnDamage = this.autoCloseOnDamage;
		copy.reducedMotion = this.reducedMotion;
		copy.pinned = this.pinned;
		return copy;
	}

	public void copyFrom(LightningNotesConfig other) {
		this.noteFilePath = other.noteFilePath;
		this.panelSide = other.panelSide;
		this.panelWidth = other.panelWidth;
		this.panelOpacity = other.panelOpacity;
		this.hudOpacity = other.hudOpacity;
		this.pauseSingleplayer = other.pauseSingleplayer;
		this.autoCloseOnDamage = other.autoCloseOnDamage;
		this.reducedMotion = other.reducedMotion;
		this.pinned = other.pinned;
		sanitize();
	}

	public void sanitize() {
		if (noteFilePath == null) {
			noteFilePath = "";
		} else {
			noteFilePath = noteFilePath.trim();
		}
		if (panelSide == null) {
			panelSide = PanelSide.RIGHT;
		}
		panelWidth = Math.clamp(panelWidth, MIN_PANEL_WIDTH, MAX_PANEL_WIDTH);
		panelOpacity = Math.clamp(panelOpacity, MIN_PANEL_OPACITY, 1.0f);
		hudOpacity = Math.clamp(hudOpacity, MIN_HUD_OPACITY, 1.0f);
	}

	public static Path getConfigFilePath(Path configDir) {
		return configDir.resolve("lightningnotes").resolve("config.json");
	}

	public static Path getDefaultNotePath(Path configDir) {
		return configDir.resolve("lightningnotes").resolve("note.md");
	}

	public Path resolveNotePath(Path configDir) {
		if (noteFilePath == null || noteFilePath.isBlank()) {
			return getDefaultNotePath(configDir);
		}
		String trimmed = noteFilePath.trim();
		if (trimmed.equals("~")) {
			return Path.of(System.getProperty("user.home", "."));
		}
		if (trimmed.startsWith("~/") || trimmed.startsWith("~\\")) {
			return Path.of(System.getProperty("user.home", "."), trimmed.substring(2));
		}
		try {
			return Path.of(trimmed);
		} catch (Exception e) {
			return getDefaultNotePath(configDir);
		}
	}

	public static LightningNotesConfig load(Path configDir) {
		Path path = getConfigFilePath(configDir);
		if (!Files.exists(path)) {
			LightningNotesConfig fresh = new LightningNotesConfig();
			fresh.sanitize();
			return fresh;
		}
		try {
			String json = Files.readString(path, StandardCharsets.UTF_8);
			LightningNotesConfig loaded = GSON.fromJson(json, LightningNotesConfig.class);
			if (loaded == null) {
				loaded = new LightningNotesConfig();
			}
			loaded.sanitize();
			return loaded;
		} catch (IOException | JsonParseException e) {
			LightningNotesConfig fallback = new LightningNotesConfig();
			fallback.sanitize();
			return fallback;
		}
	}

	public void save(Path configDir) throws IOException {
		sanitize();
		Path path = getConfigFilePath(configDir);
		Files.createDirectories(path.getParent());
		Files.writeString(path, GSON.toJson(this), StandardCharsets.UTF_8);
	}

	public String getNoteFilePath() {
		return noteFilePath;
	}

	public void setNoteFilePath(String noteFilePath) {
		this.noteFilePath = noteFilePath == null ? "" : noteFilePath.trim();
	}

	public PanelSide getPanelSide() {
		return panelSide;
	}

	public void setPanelSide(PanelSide panelSide) {
		this.panelSide = panelSide == null ? PanelSide.RIGHT : panelSide;
	}

	public int getPanelWidth() {
		return panelWidth;
	}

	public void setPanelWidth(int panelWidth) {
		this.panelWidth = Math.clamp(panelWidth, MIN_PANEL_WIDTH, MAX_PANEL_WIDTH);
	}

	public float getPanelOpacity() {
		return panelOpacity;
	}

	public void setPanelOpacity(float panelOpacity) {
		this.panelOpacity = Math.clamp(panelOpacity, MIN_PANEL_OPACITY, 1.0f);
	}

	public float getHudOpacity() {
		return hudOpacity;
	}

	public void setHudOpacity(float hudOpacity) {
		this.hudOpacity = Math.clamp(hudOpacity, MIN_HUD_OPACITY, 1.0f);
	}

	public boolean isPauseSingleplayer() {
		return pauseSingleplayer;
	}

	public void setPauseSingleplayer(boolean pauseSingleplayer) {
		this.pauseSingleplayer = pauseSingleplayer;
	}

	public boolean isAutoCloseOnDamage() {
		return autoCloseOnDamage;
	}

	public void setAutoCloseOnDamage(boolean autoCloseOnDamage) {
		this.autoCloseOnDamage = autoCloseOnDamage;
	}

	public boolean isReducedMotion() {
		return reducedMotion;
	}

	public void setReducedMotion(boolean reducedMotion) {
		this.reducedMotion = reducedMotion;
	}

	public boolean isPinned() {
		return pinned;
	}

	public void setPinned(boolean pinned) {
		this.pinned = pinned;
	}
}
