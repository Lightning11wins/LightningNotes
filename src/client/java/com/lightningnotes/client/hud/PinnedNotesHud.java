package com.lightningnotes.client.hud;

import com.lightningnotes.client.compat.ClientCompat;
import com.lightningnotes.client.config.ConfigManager;
import com.lightningnotes.client.render.MarkdownLayoutRenderer;
import com.lightningnotes.client.render.MarkdownLayoutRenderer.LayoutResult;
import com.lightningnotes.client.ui.NotesScreen;
import com.lightningnotes.config.LightningNotesConfig;
import com.lightningnotes.markdown.MarkdownModel.ParsedDocument;
import com.lightningnotes.markdown.MarkdownParser;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Passive pinned-notes HUD overlay rendered on Minecraft's HUD layer so it always sits
 * behind any open Screen (inventory, pause menu, chests, etc.) and never intercepts input.
 */
public final class PinnedNotesHud {
	private static final int OUTER_MARGIN = 6;
	private static final int PAD_X = 9;
	private static final int PAD_Y = 7;
	private static final long EXTERNAL_POLL_MS = 1000L;

	private static String cachedText = null;
	private static int cachedWidth = -1;
	private static ParsedDocument cachedDoc = null;
	private static LayoutResult cachedLayout = null;
	private static long lastPollMs = 0L;

	private PinnedNotesHud() {
	}

	public static void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft mc = Minecraft.getInstance();
		LightningNotesConfig cfg = ConfigManager.get();

		if (!cfg.isPinned() || ClientCompat.isHudHidden(mc) || mc.player == null || mc.level == null) {
			return;
		}
		// Suppress pinned overlay while the interactive editor screen itself is open
		if (ClientCompat.getScreen(mc) instanceof NotesScreen) {
			return;
		}

		long now = System.currentTimeMillis();
		if (now - lastPollMs >= EXTERNAL_POLL_MS) {
			lastPollMs = now;
			ConfigManager.loadOrReloadNote();
		}

		String text = ConfigManager.getNoteStorage().getCachedContent();
		if (text == null || text.isBlank()) {
			return;
		}

		Font font = mc.font;
		int screenW = graphics.guiWidth();
		int screenH = graphics.guiHeight();
		int maxAllowedW = Math.max(LightningNotesConfig.MIN_PANEL_WIDTH, screenW - 36);
		int panelW = Math.clamp(cfg.getPanelWidth(), LightningNotesConfig.MIN_PANEL_WIDTH, maxAllowedW);
		int contentW = Math.max(40, panelW - PAD_X * 2);

		if (cachedLayout == null || cachedWidth != contentW || !text.equals(cachedText)) {
			cachedText = text;
			cachedWidth = contentW;
			cachedDoc = MarkdownParser.parse(text, -1, -1);
			cachedLayout = MarkdownLayoutRenderer.layout(font, cachedDoc, contentW);
		}

		int maxPanelH = Math.max(40, screenH - OUTER_MARGIN * 2);
		int panelH = Math.min(maxPanelH, cachedLayout.totalHeight() + PAD_Y * 2);
		int panelX = (cfg.getPanelSide() == LightningNotesConfig.PanelSide.LEFT)
			? OUTER_MARGIN
			: screenW - OUTER_MARGIN - panelW;
		int panelY = OUTER_MARGIN;

		float opacity = cfg.getHudOpacity();
		int bgAlpha = Math.clamp(Math.round(opacity * 255.0f), 25, 255);
		int borderAlpha = Math.clamp(Math.round(opacity * 170.0f), 25, 200);
		float textAlpha = Math.clamp(0.45f + opacity * 0.55f, 0.55f, 1.0f);

		int panelBg = (bgAlpha << 24) | 0x0013161E;
		int borderColor = (borderAlpha << 24) | 0x00353D52;

		graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, panelBg);
		graphics.outline(panelX, panelY, panelW, panelH, borderColor);

		graphics.enableScissor(panelX + 2, panelY + 2, panelX + panelW - 2, panelY + panelH - 2);
		MarkdownLayoutRenderer.render(
			graphics,
			font,
			cachedLayout,
			panelX + PAD_X,
			panelY + PAD_Y,
			contentW,
			panelH - PAD_Y * 2,
			0,
			-1,
			-1,
			-1,
			false,
			textAlpha
		);
		graphics.disableScissor();
	}
}
