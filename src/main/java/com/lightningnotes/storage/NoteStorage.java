package com.lightningnotes.storage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Objects;

/**
 * Manages reading, atomic writing, and external modification detection for the single Markdown note file.
 */
public class NoteStorage {
	public record NoteSnapshot(Path path, String content, long revision) {
	}

	public enum SaveStatus {
		SAVED,
		CONFLICT
	}

	public record SaveResult(SaveStatus status, NoteSnapshot snapshot) {
		public boolean isSaved() {
			return status == SaveStatus.SAVED;
		}

		public boolean isConflict() {
			return status == SaveStatus.CONFLICT;
		}
	}

	private final Object lock = new Object();
	private Path trackedPath;
	private FileTime lastModifiedTime;
	private long lastFileSize = -1L;
	private String cachedContent = "";
	private boolean loaded = false;
	private long revision = 0L;
	private volatile NoteSnapshot snapshot = new NoteSnapshot(null, "", 0L);

	public NoteSnapshot getSnapshot() {
		return snapshot;
	}

	public void clear() {
		synchronized (lock) {
			this.trackedPath = null;
			this.lastModifiedTime = null;
			this.lastFileSize = -1L;
			this.cachedContent = "";
			this.loaded = false;
			this.revision++;
			this.snapshot = new NoteSnapshot(null, "", this.revision);
		}
	}

	public String load(Path path) throws IOException {
		synchronized (lock) {
			if (path == null) {
				throw new IOException("Failed to load note: path is null");
			}
			if (Files.isDirectory(path)) {
				throw new IOException("Failed to load note '" + path + "': path is a directory");
			}
			this.trackedPath = path;
			if (!Files.exists(path)) {
				this.cachedContent = "";
				this.lastModifiedTime = null;
				this.lastFileSize = -1L;
				this.loaded = true;
				this.revision++;
				this.snapshot = new NoteSnapshot(path, "", this.revision);
				return "";
			}
			String raw = Files.readString(path, StandardCharsets.UTF_8);
			String normalized = normalizeLineEndings(raw);
			this.cachedContent = normalized;
			this.lastModifiedTime = Files.getLastModifiedTime(path);
			this.lastFileSize = Files.size(path);
			this.loaded = true;
			this.revision++;
			this.snapshot = new NoteSnapshot(path, normalized, this.revision);
			return normalized;
		}
	}

	public boolean hasExternalChanges(Path path) {
		synchronized (lock) {
			return hasExternalChangesLocked(path);
		}
	}

	private boolean hasExternalChangesLocked(Path path) {
		if (!loaded || !Objects.equals(trackedPath, path)) {
			return true;
		}
		if (!Files.exists(path)) {
			return lastModifiedTime != null;
		}
		try {
			FileTime currentMtime = Files.getLastModifiedTime(path);
			long currentSize = Files.size(path);
			return !Objects.equals(currentMtime, lastModifiedTime) || currentSize != lastFileSize;
		} catch (IOException e) {
			return false;
		}
	}

	public String reloadIfChanged(Path path) throws IOException {
		synchronized (lock) {
			if (hasExternalChangesLocked(path)) {
				return load(path);
			}
			return cachedContent;
		}
	}

	public NoteSnapshot reloadSnapshotIfChanged(Path path) throws IOException {
		synchronized (lock) {
			if (hasExternalChangesLocked(path)) {
				load(path);
			}
			return snapshot;
		}
	}

	public NoteSnapshot save(Path path, String content) throws IOException {
		synchronized (lock) {
			return saveLocked(path, content);
		}
	}

	/**
	 * Saves content only if the tracked revision and on-disk metadata still match expectedRevision.
	 * On mismatch, refreshes the snapshot from disk and returns a conflict result without writing.
	 */
	public SaveResult saveIfUnchanged(Path path, String content, long expectedRevision) throws IOException {
		synchronized (lock) {
			if (path == null) {
				throw new IOException("Failed to save note: path is null");
			}
			if (Files.isDirectory(path)) {
				throw new IOException("Failed to save note '" + path + "': path is a directory");
			}
			boolean diskChanged = hasExternalChangesLocked(path);
			if (!loaded || this.revision != expectedRevision || !Objects.equals(this.trackedPath, path) || diskChanged) {
				if (diskChanged) {
					load(path);
				}
				return new SaveResult(SaveStatus.CONFLICT, this.snapshot);
			}
			return new SaveResult(SaveStatus.SAVED, saveLocked(path, content));
		}
	}

	private NoteSnapshot saveLocked(Path path, String content) throws IOException {
		if (path == null) {
			throw new IOException("Failed to save note: path is null");
		}
		if (Files.isDirectory(path)) {
			throw new IOException("Failed to save note '" + path + "': path is a directory");
		}
		String normalized = normalizeLineEndings(content == null ? "" : content);
		Path parent = path.toAbsolutePath().getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}

		Path tempFile = parent != null
			? parent.resolve("." + path.getFileName().toString() + ".tmp")
			: Path.of("." + path.getFileName().toString() + ".tmp");

		try {
			Files.writeString(tempFile, normalized, StandardCharsets.UTF_8);
			try {
				Files.move(tempFile, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tempFile, path, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			try {
				Files.deleteIfExists(tempFile);
			} catch (IOException ignored) {
			}
			Files.writeString(path, normalized, StandardCharsets.UTF_8);
		}

		this.trackedPath = path;
		this.cachedContent = normalized;
		this.lastModifiedTime = Files.getLastModifiedTime(path);
		this.lastFileSize = Files.size(path);
		this.loaded = true;
		this.revision++;
		this.snapshot = new NoteSnapshot(path, normalized, this.revision);
		return this.snapshot;
	}

	public String getCachedContent() {
		return snapshot.content();
	}

	public boolean isLoaded() {
		synchronized (lock) {
			return loaded;
		}
	}

	public Path getTrackedPath() {
		synchronized (lock) {
			return trackedPath;
		}
	}

	public static String normalizeLineEndings(String text) {
		if (text == null || text.isEmpty()) {
			return "";
		}
		return text.replace("\r\n", "\n").replace('\r', '\n');
	}
}
