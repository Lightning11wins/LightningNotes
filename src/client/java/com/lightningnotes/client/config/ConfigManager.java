package com.lightningnotes.client.config;

import com.lightningnotes.client.LightningNotesClient;
import com.lightningnotes.config.LightningNotesConfig;
import com.lightningnotes.config.LightningNotesConfig.NotePathError;
import com.lightningnotes.config.LightningNotesConfig.NotePathResolution;
import com.lightningnotes.storage.NoteStorage;
import com.lightningnotes.storage.NoteStorage.NoteSnapshot;
import com.lightningnotes.storage.NoteStorage.SaveResult;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class ConfigManager {
	public enum NoteSaveStatus {
		SAVED,
		CONFLICT,
		ERROR
	}

	public record NoteSaveResult(NoteSaveStatus status, NoteSnapshot snapshot) {
	}

	private static final long EXTERNAL_POLL_INTERVAL_MS = 1000L;

	private static volatile LightningNotesConfig config;
	private static final NoteStorage NOTE_STORAGE = new NoteStorage();
	private static final Object POLL_LOCK = new Object();
	private static ScheduledExecutorService pollExecutor;
	private static ScheduledFuture<?> pollTask;
	private static volatile boolean pollingActive = false;

	private ConfigManager() {
	}

	public static void init() {
		config = LightningNotesConfig.load(getConfigDir());
		NotePathResolution resolution = validateNotePath();
		if (!resolution.isValid()) {
			NOTE_STORAGE.clear();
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

	public static NoteSnapshot getNoteSnapshot() {
		return NOTE_STORAGE.getSnapshot();
	}

	public static void setPollingActive(boolean active) {
		if (active == pollingActive) {
			return;
		}
		synchronized (POLL_LOCK) {
			if (active == pollingActive) {
				return;
			}
			pollingActive = active;
			if (active) {
				if (pollExecutor == null || pollExecutor.isShutdown()) {
					pollExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
						Thread t = new Thread(r, "lightningnotes-note-sync");
						t.setDaemon(true);
						return t;
					});
				}
				pollTask = pollExecutor.scheduleWithFixedDelay(
					ConfigManager::pollNoteFromBackground,
					0L,
					EXTERNAL_POLL_INTERVAL_MS,
					TimeUnit.MILLISECONDS
				);
			} else if (pollTask != null) {
				pollTask.cancel(false);
				pollTask = null;
			}
		}
	}

	public static void shutdownSync() {
		synchronized (POLL_LOCK) {
			pollingActive = false;
			if (pollTask != null) {
				pollTask.cancel(false);
				pollTask = null;
			}
			if (pollExecutor != null) {
				pollExecutor.shutdownNow();
				pollExecutor = null;
			}
		}
	}

	private static void pollNoteFromBackground() {
		try {
			NotePathResolution resolution = validateNotePath();
			if (!resolution.isValid()) {
				return;
			}
			NOTE_STORAGE.reloadSnapshotIfChanged(resolution.path());
		} catch (Throwable t) {
			LightningNotesClient.LOGGER.warn("Failed to poll note file for external changes", t);
		}
	}

	public static NoteSnapshot loadOrReloadNoteSnapshot() {
		NotePathResolution resolution = validateNotePath();
		if (!resolution.isValid()) {
			NOTE_STORAGE.clear();
			LightningNotesClient.LOGGER.warn("Failed to resolve note path '{}': {}", resolution.rawInput(), resolution.error());
			return NOTE_STORAGE.getSnapshot();
		}
		try {
			return NOTE_STORAGE.reloadSnapshotIfChanged(resolution.path());
		} catch (IOException e) {
			LightningNotesClient.LOGGER.warn("Failed to read note file {}", resolution.path(), e);
			return NOTE_STORAGE.getSnapshot();
		}
	}

	public static String loadOrReloadNote() {
		return loadOrReloadNoteSnapshot().content();
	}

	public static NoteSaveResult saveNoteIfUnchanged(String content, long expectedRevision) {
		NotePathResolution resolution = validateNotePath();
		if (!resolution.isValid()) {
			LightningNotesClient.LOGGER.error("Failed to save note for invalid path '{}': {}", resolution.rawInput(), resolution.error());
			return new NoteSaveResult(NoteSaveStatus.ERROR, NOTE_STORAGE.getSnapshot());
		}
		try {
			SaveResult result = NOTE_STORAGE.saveIfUnchanged(resolution.path(), content, expectedRevision);
			NoteSaveStatus status = result.isSaved() ? NoteSaveStatus.SAVED : NoteSaveStatus.CONFLICT;
			return new NoteSaveResult(status, result.snapshot());
		} catch (IOException e) {
			LightningNotesClient.LOGGER.error("Failed to save note file {}", resolution.path(), e);
			return new NoteSaveResult(NoteSaveStatus.ERROR, NOTE_STORAGE.getSnapshot());
		}
	}

	public static NoteSaveResult forceSaveNote(String content) {
		NotePathResolution resolution = validateNotePath();
		if (!resolution.isValid()) {
			LightningNotesClient.LOGGER.error("Failed to save note for invalid path '{}': {}", resolution.rawInput(), resolution.error());
			return new NoteSaveResult(NoteSaveStatus.ERROR, NOTE_STORAGE.getSnapshot());
		}
		try {
			NoteSnapshot saved = NOTE_STORAGE.save(resolution.path(), content);
			return new NoteSaveResult(NoteSaveStatus.SAVED, saved);
		} catch (IOException e) {
			LightningNotesClient.LOGGER.error("Failed to save note file {}", resolution.path(), e);
			return new NoteSaveResult(NoteSaveStatus.ERROR, NOTE_STORAGE.getSnapshot());
		}
	}
}
