package com.lightningnotes.client.render;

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
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Resolves online/offline status and renders full-color (online) or true luminance-grayscale (offline)
 * player face icons for @username Markdown mentions.
 */
public final class PlayerHeadCache {
	private static final Map<String, PlayerSkin> KNOWN_SKINS = new ConcurrentHashMap<>();
	private static final Set<String> LOOKUP_STARTED = ConcurrentHashMap.newKeySet();
	private static final Map<Identifier, Identifier> GRAYSCALE_FACES = new ConcurrentHashMap<>();
	private static final AtomicInteger GRAY_TEX_COUNTER = new AtomicInteger();

	private static final ExecutorService LOOKUP_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "lightningnotes-skin-lookup");
		t.setDaemon(true);
		return t;
	});

	public record PlayerStatus(boolean online, PlayerSkin skin) {
	}

	private PlayerHeadCache() {
	}

	public static PlayerStatus resolve(String username) {
		Minecraft mc = Minecraft.getInstance();
		String lower = username.toLowerCase(Locale.ROOT);

		// 1. Check online players on current server / integrated server
		ClientPacketListener connection = mc.getConnection();
		if (connection != null) {
			for (PlayerInfo info : connection.getOnlinePlayers()) {
				GameProfile profile = info.getProfile();
				if (profile != null && profile.name().equalsIgnoreCase(username)) {
					PlayerSkin skin = info.getSkin();
					if (skin != null) {
						KNOWN_SKINS.put(lower, skin);
						return new PlayerStatus(true, skin);
					}
				}
			}
		}

		// 2. Fallback check for local player (e.g. singleplayer before tab list populates)
		if (mc.player != null && mc.player.getGameProfile().name().equalsIgnoreCase(username)) {
			PlayerSkin skin = mc.player.getSkin();
			KNOWN_SKINS.put(lower, skin);
			return new PlayerStatus(true, skin);
		}

		// 3. Offline player: use cached skin or trigger background Mojang profile/skin lookup once
		PlayerSkin cached = KNOWN_SKINS.get(lower);
		if (cached != null) {
			return new PlayerStatus(false, cached);
		}

		requestOfflineSkinLookup(username, lower);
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
		PlayerStatus status = resolve(username);
		int alphaByte = Math.clamp(Math.round(alpha * 255.0f), 0, 255);

		if (status.online()) {
			int tint = (alphaByte << 24) | 0x00FFFFFF;
			PlayerFaceExtractor.extractRenderState(graphics, status.skin(), x, y, size, tint);
			return;
		}

		Identifier sourcePath = status.skin().body().texturePath();
		Identifier grayTex = getOrCreateGrayscaleFace(sourcePath);
		if (grayTex != null) {
			int tint = (alphaByte << 24) | 0x00E0E0E0;
			graphics.blit(RenderPipelines.GUI_TEXTURED, grayTex, x, y, 0.0f, 0.0f, size, size, 8, 8, 8, 8, tint);
		} else {
			// Fallback while texture is mid-load
			int tint = (alphaByte << 24) | 0x00AAAAAA;
			PlayerFaceExtractor.extractRenderState(graphics, status.skin(), x, y, size, tint);
		}
	}

	private static void requestOfflineSkinLookup(String username, String lower) {
		if (!LOOKUP_STARTED.add(lower)) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		LOOKUP_EXECUTOR.submit(() -> {
			try {
				Optional<GameProfile> profileOpt = mc.services().profileResolver().fetchByName(username);
				if (profileOpt.isEmpty()) {
					return;
				}
				GameProfile profile = profileOpt.get();
				mc.getSkinManager().get(profile).thenAccept(skinOpt ->
					skinOpt.ifPresent(skin -> KNOWN_SKINS.put(lower, skin))
				);
			} catch (Exception e) {
				LightningNotesClient.LOGGER.debug("Offline skin lookup skipped/failed for {}: {}", username, e.getMessage());
			}
		});
	}

	private static Identifier getOrCreateGrayscaleFace(Identifier sourcePath) {
		Identifier existing = GRAYSCALE_FACES.get(sourcePath);
		if (existing != null) {
			return existing;
		}

		Minecraft mc = Minecraft.getInstance();
		AbstractTexture tex = mc.getTextureManager().getTexture(sourcePath);
		if (tex instanceof DynamicTexture dynamicTexture) {
			NativeImage pixels = dynamicTexture.getPixels();
			if (pixels != null) {
				return registerGrayscaleFromImage(sourcePath, pixels);
			}
		}

		// Built-in resource texture (e.g. default Steve/Alex/etc. skins)
		Optional<Resource> resourceOpt = mc.getResourceManager().getResource(sourcePath);
		if (resourceOpt.isPresent()) {
			try (InputStream in = resourceOpt.get().open(); NativeImage loaded = NativeImage.read(in)) {
				return registerGrayscaleFromImage(sourcePath, loaded);
			} catch (IOException e) {
				LightningNotesClient.LOGGER.debug("Could not read resource skin {} for grayscale face", sourcePath, e);
			}
		}

		return null;
	}

	private static Identifier registerGrayscaleFromImage(Identifier sourcePath, NativeImage source) {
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
		Minecraft.getInstance().getTextureManager().register(grayId, dynamic);
		GRAYSCALE_FACES.put(sourcePath, grayId);
		return grayId;
	}

	private static PlayerSkin defaultSkinForName(String lowerName) {
		UUID offlineUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + lowerName).getBytes(StandardCharsets.UTF_8));
		return DefaultPlayerSkin.get(offlineUuid);
	}
}
