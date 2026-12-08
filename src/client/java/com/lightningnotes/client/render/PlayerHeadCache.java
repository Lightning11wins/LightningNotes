package com.lightningnotes.client.render;

import com.lightningnotes.cache.LookupCooldownTracker;
import com.lightningnotes.cache.SoftEvictingCache;
import com.lightningnotes.client.LightningNotesClient;
import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.entity.player.PlayerSkin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Resolves online/offline status and renders full-color (online) or true luminance-grayscale (offline)
 * player face icons for @username Markdown mentions.
 */
public final class PlayerHeadCache {
	private static final int CACHE_SOFT_CAP = 256;
	private static final long CACHE_STALE_AFTER_MS = 5L * 60_000L;
	private static final long FAILED_LOOKUP_COOLDOWN_MS = 60_000L;
	private static final long NOT_FOUND_TTL_MS = 15L * 60_000L;
	private static final long EVICTION_INTERVAL_MS = 30_000L;

	private static final SoftEvictingCache<String, PlayerSkin> KNOWN_SKINS =
		new SoftEvictingCache<>(CACHE_SOFT_CAP, CACHE_STALE_AFTER_MS);
	private static final SoftEvictingCache<Identifier, Identifier> GRAYSCALE_FACES =
		new SoftEvictingCache<>(CACHE_SOFT_CAP, CACHE_STALE_AFTER_MS);
	private static final LookupCooldownTracker LOOKUP_TRACKER =
		new LookupCooldownTracker(FAILED_LOOKUP_COOLDOWN_MS, NOT_FOUND_TTL_MS);
	private static final AtomicInteger GRAY_TEX_COUNTER = new AtomicInteger();

	private static final ExecutorService LOOKUP_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "lightningnotes-skin-lookup");
		t.setDaemon(true);
		return t;
	});

	private static long currentTick = 0L;
	private static long onlineSnapshotTick = -1L;
	private static Map<String, PlayerSkin> onlineSnapshot = Map.of();
	private static long lastEvictMs = 0L;

	public record PlayerStatus(boolean online, PlayerSkin skin) {
	}

	private PlayerHeadCache() {
	}

	public static void onClientTick(Minecraft mc) {
		currentTick++;
		if (mc.getConnection() == null && !onlineSnapshot.isEmpty()) {
			onlineSnapshot = Map.of();
			onlineSnapshotTick = -1L;
		}
		long now = System.currentTimeMillis();
		if (now - lastEvictMs >= EVICTION_INTERVAL_MS) {
			lastEvictMs = now;
			KNOWN_SKINS.evictStale(now, null);
			GRAYSCALE_FACES.evictStale(now, (src, grayId) -> mc.getTextureManager().release(grayId));
			LOOKUP_TRACKER.pruneExpired(now);
		}
	}

	public static void clearGrayscaleFaces() {
		Minecraft mc = Minecraft.getInstance();
		Runnable clearTask = () -> GRAYSCALE_FACES.clear((src, grayId) -> mc.getTextureManager().release(grayId));
		if (mc.isSameThread()) {
			clearTask.run();
		} else {
			mc.execute(clearTask);
		}
	}

	public static void shutdown() {
		LOOKUP_EXECUTOR.shutdownNow();
	}

	private static Map<String, PlayerSkin> getOnlineSnapshot(Minecraft mc) {
		if (onlineSnapshotTick == currentTick) {
			return onlineSnapshot;
		}
		Map<String, PlayerSkin> snapshot = new HashMap<>();
		ClientPacketListener connection = mc.getConnection();
		if (connection != null) {
			for (PlayerInfo info : connection.getOnlinePlayers()) {
				GameProfile profile = info.getProfile();
				PlayerSkin skin = info.getSkin();
				if (profile != null && skin != null) {
					snapshot.put(profile.name().toLowerCase(Locale.ROOT), skin);
				}
			}
		}
		// Fallback for local player before tab list populates
		if (mc.player != null) {
			String localLower = mc.player.getGameProfile().name().toLowerCase(Locale.ROOT);
			PlayerSkin localSkin = mc.player.getSkin();
			if (localSkin != null) {
				snapshot.putIfAbsent(localLower, localSkin);
			}
		}
		onlineSnapshot = snapshot.isEmpty() ? Map.of() : snapshot;
		onlineSnapshotTick = currentTick;
		return onlineSnapshot;
	}

	public static PlayerStatus resolve(String username) {
		Minecraft mc = Minecraft.getInstance();
		long now = System.currentTimeMillis();
		String lower = username.toLowerCase(Locale.ROOT);

		PlayerSkin onlineSkin = getOnlineSnapshot(mc).get(lower);
		if (onlineSkin != null) {
			KNOWN_SKINS.put(lower, onlineSkin, now);
			LOOKUP_TRACKER.markSuccess(lower);
			return new PlayerStatus(true, onlineSkin);
		}

		PlayerSkin cached = KNOWN_SKINS.get(lower, now);
		if (cached != null) {
			return new PlayerStatus(false, cached);
		}

		requestOfflineSkinLookup(username, lower, now);
		return new PlayerStatus(false, defaultSkinForName(lower));
	}

	public static boolean isOnline(String username) {
		return resolve(username).online();
	}

	/**
	 * Renders a player's 8x8 face (+ hat overlay) at (x, y) with the given pixel size.
	 * Online players render in full color; offline players render in black & white (luminance grayscale).
	 */
	public static void renderFace(GuiGraphicsExtractor graphics, String username, int x, int y, int size, float alpha) {
		renderFace(graphics, resolve(username), x, y, size, alpha);
	}

	/**
	 * Renders a pre-resolved player face at (x, y) with the given pixel size.
	 */
	public static void renderFace(GuiGraphicsExtractor graphics, PlayerStatus status, int x, int y, int size, float alpha) {
		int alphaByte = Math.clamp(Math.round(alpha * 255.0f), 0, 255);

		if (status.online()) {
			int tint = (alphaByte << 24) | 0x00FFFFFF;
			PlayerFaceExtractor.extractRenderState(graphics, status.skin(), x, y, size, tint);
			return;
		}

		Identifier sourcePath = status.skin().body().texturePath();
		Identifier grayTex = getOrCreateGrayscaleFace(sourcePath, System.currentTimeMillis());
		if (grayTex != null) {
			int tint = (alphaByte << 24) | 0x00E0E0E0;
			graphics.blit(RenderPipelines.GUI_TEXTURED, grayTex, x, y, 0.0f, 0.0f, size, size, 8, 8, 8, 8, tint);
		} else {
			// Fallback while texture is mid-load
			int tint = (alphaByte << 24) | 0x00AAAAAA;
			PlayerFaceExtractor.extractRenderState(graphics, status.skin(), x, y, size, tint);
		}
	}

	private static void requestOfflineSkinLookup(String username, String lower, long now) {
		if (!LOOKUP_TRACKER.tryStart(lower, now)) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		LOOKUP_EXECUTOR.submit(() -> {
			try {
				Optional<GameProfile> profileOpt = mc.services().profileResolver().fetchByName(username);
				if (profileOpt.isEmpty()) {
					LOOKUP_TRACKER.markNotFound(lower, System.currentTimeMillis());
					return;
				}
				GameProfile profile = profileOpt.get();
				mc.getSkinManager().get(profile).whenComplete((skinOpt, error) -> {
					long completedAt = System.currentTimeMillis();
					if (error != null || skinOpt == null || skinOpt.isEmpty()) {
						LOOKUP_TRACKER.markFailed(lower, completedAt);
						return;
					}
					KNOWN_SKINS.put(lower, skinOpt.get(), completedAt);
					LOOKUP_TRACKER.markSuccess(lower);
				});
			} catch (Exception e) {
				LOOKUP_TRACKER.markFailed(lower, System.currentTimeMillis());
				LightningNotesClient.LOGGER.debug("Failed to look up offline skin for {}: {}", username, e.getMessage());
			}
		});
	}

	private static Identifier getOrCreateGrayscaleFace(Identifier sourcePath, long now) {
		Identifier existing = GRAYSCALE_FACES.get(sourcePath, now);
		if (existing != null) {
			return existing;
		}

		Minecraft mc = Minecraft.getInstance();
		AbstractTexture tex = mc.getTextureManager().getTexture(sourcePath);
		if (tex instanceof DynamicTexture dynamicTexture) {
			NativeImage pixels = dynamicTexture.getPixels();
			if (pixels != null) {
				return registerGrayscaleFromImage(sourcePath, pixels, now);
			}
		}

		// Built-in resource texture (e.g. default Steve/Alex/etc. skins)
		Optional<Resource> resourceOpt = mc.getResourceManager().getResource(sourcePath);
		if (resourceOpt.isPresent()) {
			try (InputStream in = resourceOpt.get().open(); NativeImage loaded = NativeImage.read(in)) {
				return registerGrayscaleFromImage(sourcePath, loaded, now);
			} catch (IOException e) {
				LightningNotesClient.LOGGER.debug("Failed to read resource skin {} for grayscale face", sourcePath, e);
			}
		}

		return null;
	}

	private static Identifier registerGrayscaleFromImage(Identifier sourcePath, NativeImage source, long now) {
		int srcW = source.getWidth();
		int srcH = source.getHeight();
		if (srcW < 16 || srcH < 16) {
			return null;
		}

		boolean hasHat = srcW >= 48 && srcH >= 16;
		NativeImage grayFace = new NativeImage(8, 8, false);

		for (int py = 0; py < 8; py++) {
			for (int px = 0; px < 8; px++) {
				int baseArgb = source.getPixel(8 + px, 8 + py);
				int r = (baseArgb >>> 16) & 0xFF;
				int g = (baseArgb >>> 8) & 0xFF;
				int b = baseArgb & 0xFF;

				if (hasHat) {
					int hatArgb = source.getPixel(40 + px, 8 + py);
					int hatA = (hatArgb >>> 24) & 0xFF;
					if (hatA > 0) {
						int hr = (hatArgb >>> 16) & 0xFF;
						int hg = (hatArgb >>> 8) & 0xFF;
						int hb = hatArgb & 0xFF;
						if (hatA == 255) {
							r = hr;
							g = hg;
							b = hb;
						} else {
							int inv = 255 - hatA;
							r = (hr * hatA + r * inv) / 255;
							g = (hg * hatA + g * inv) / 255;
							b = (hb * hatA + b * inv) / 255;
						}
					}
				}

				int lum = Math.clamp((int) Math.round(0.299 * r + 0.587 * g + 0.114 * b), 0, 255);
				int grayArgb = (0xFF << 24) | (lum << 16) | (lum << 8) | lum;
				grayFace.setPixel(px, py, grayArgb);
			}
		}

		Identifier grayId = Identifier.fromNamespaceAndPath(
			LightningNotesClient.MOD_ID,
			"grayscale_head/" + GRAY_TEX_COUNTER.incrementAndGet()
		);
		DynamicTexture dynamic = new DynamicTexture(grayId::toString, grayFace);
		Minecraft mc = Minecraft.getInstance();
		mc.getTextureManager().register(grayId, dynamic);
		Identifier previous = GRAYSCALE_FACES.put(sourcePath, grayId, now);
		if (previous != null && !previous.equals(grayId)) {
			mc.getTextureManager().release(previous);
		}
		return grayId;
	}

	private static PlayerSkin defaultSkinForName(String lowerName) {
		UUID offlineUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + lowerName).getBytes(StandardCharsets.UTF_8));
		return DefaultPlayerSkin.get(offlineUuid);
	}
}
