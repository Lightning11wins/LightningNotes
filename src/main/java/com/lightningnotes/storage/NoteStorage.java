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
	private Path trackedPath;
	private FileTime lastModifiedTime;
	private long lastFileSize = -1L;
	private String cachedContent = "";
	private boolean loaded = false;

	public String load(Path path) throws IOException {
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
			return "";
		}
		String raw = Files.readString(path, StandardCharsets.UTF_8);
		String normalized = normalizeLineEndings(raw);
		this.cachedContent = normalized;
		this.lastModifiedTime = Files.getLastModifiedTime(path);
		this.lastFileSize = Files.size(path);
		this.loaded = true;
		return normalized;
	}

	public boolean hasExternalChanges(Path path) {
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
		if (hasExternalChanges(path)) {
			return load(path);
		}
		return cachedContent;
	}

	public void save(Path path, String content) throws IOException {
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
	}

	public String getCachedContent() {
		return cachedContent;
	}

	public boolean isLoaded() {
		return loaded;
	}

	public Path getTrackedPath() {
		return trackedPath;
	}

	public static String normalizeLineEndings(String text) {
		if (text == null || text.isEmpty()) {
			return "";
		}
		return text.replace("\r\n", "\n").replace('\r', '\n');
	}
}
