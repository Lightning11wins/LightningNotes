package com.lightningnotes.client.ui;

import com.lightningnotes.client.compat.ClientCompat;
import com.lightningnotes.client.config.ConfigManager;
import com.lightningnotes.client.render.MarkdownLayoutRenderer;
import com.lightningnotes.client.render.MarkdownLayoutRenderer.CaretPos;
import com.lightningnotes.client.render.MarkdownLayoutRenderer.CheckboxRect;
import com.lightningnotes.client.render.MarkdownLayoutRenderer.LayoutResult;
import com.lightningnotes.client.render.MarkdownLayoutRenderer.VisualLine;
import com.lightningnotes.client.render.PlayerHeadCache;
import com.lightningnotes.config.LightningNotesConfig;
import com.lightningnotes.editor.EditorDocument;
import com.lightningnotes.markdown.MarkdownModel.ParsedDocument;
import com.lightningnotes.markdown.MarkdownParser;
import com.lightningnotes.storage.NoteStorage.NoteSnapshot;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Translucent full-height side-panel Markdown Live Preview editor.
 * Opens immediately focused with cursor at the top, does not dim/blur the game view,
 * supports edge drag-resizing, slim top-bar actions (Pin, Settings, Close),
 * Obsidian-style Live Preview rendering, and external file synchronization.
 */
public class NotesScreen extends Screen {
	private static final int OUTER_MARGIN = 6;
	private static final int HEADER_HEIGHT = 22;
	private static final int EDITOR_PAD_X = 10;
	private static final int EDITOR_PAD_Y = 8;
	private static final int SCROLLBAR_WIDTH = 3;
	private static final int RESIZE_HIT_HALF = 4;
	private static final int HEADER_BTN_SIZE = 16;
	private static final int HEADER_BTN_GAP = 3;
	private static final int FOOTER_SINGLE_ROW_H = 24;
	private static final int FOOTER_TWO_ROW_H = 38;
	private static final int FOOTER_BTN_H = 16;
	private static final int FOOTER_BTN_PAD_X = 6;
	private static final int FOOTER_BTN_GAP = 4;

	private record FooterButton(int x, int y, int width, int height) {
		boolean contains(double mx, double my) {
			return mx >= x && mx < x + width && my >= y && my < y + height;
		}
	}

	private record ConflictFooterButtons(FooterButton reload, FooterButton overwrite) {
	}

	private static final long SLIDE_DURATION_MS = 130L;
	private static final long AUTOSAVE_DEBOUNCE_MS = 600L;
	private static final long MULTI_CLICK_WINDOW_MS = 400L;

	private final KeyMapping openKeyMapping;
	private final EditorDocument document = new EditorDocument();

	private ParsedDocument parsedDocument;
	private LayoutResult layoutResult;
	private long cachedVersion = -1L;
	private int cachedSelStart = -2;
	private int cachedSelEnd = -2;
	private int cachedLayoutWidth = -1;

	private int scrollY = 0;
	private float preferredCaretX = -1f;
	private long openedAtMs;
	private long lastCaretActivityMs;

	private boolean dirty = false;
	private long lastEditMs = 0L;
	private long syncedRevision = 0L;
	private Path syncedPath = null;
	private boolean externalConflict = false;
	private LightningNotesConfig.NotePathResolution pathError = null;

	private boolean draggingResize = false;
	private boolean draggingSelection = false;
	private long lastClickMs = 0L;
	private int clickStreak = 0;
	private double lastClickX = 0;
	private double lastClickY = 0;

	public NotesScreen(KeyMapping openKeyMapping) {
		super(Component.translatable("screen.lightningnotes.notes.title"));
		this.openKeyMapping = openKeyMapping;
		this.openedAtMs = System.currentTimeMillis();
		this.lastCaretActivityMs = this.openedAtMs;
		reloadFromDiskAndFocusTop();
	}

	private void reloadFromDiskAndFocusTop() {
		LightningNotesConfig.NotePathResolution resolution = ConfigManager.validateNotePath();
		if (!resolution.isValid()) {
			this.pathError = resolution;
			this.externalConflict = false;
			this.syncedRevision = 0L;
			this.syncedPath = null;
			this.document.setTextAndReset("");
			this.document.placeCaretAtTop();
			this.scrollY = 0;
			this.dirty = false;
			invalidateLayout();
			return;
		}
		this.pathError = null;
		this.externalConflict = false;
		NoteSnapshot snapshot = ConfigManager.loadOrReloadNoteSnapshot();
		this.syncedRevision = snapshot.revision();
		this.syncedPath = snapshot.path();
		this.document.setTextAndReset(snapshot.content());
		this.document.placeCaretAtTop();
		this.scrollY = 0;
		this.dirty = false;
		invalidateLayout();
	}

	private void onConfigUpdated() {
		LightningNotesConfig.NotePathResolution resolution = ConfigManager.validateNotePath();
		if (!resolution.isValid()) {
			this.pathError = resolution;
			this.externalConflict = false;
			invalidateLayout();
			return;
		}
		boolean hadPathError = this.pathError != null;
		this.pathError = null;
		NoteSnapshot snapshot = ConfigManager.getNoteSnapshot();
		boolean pathChanged = !Objects.equals(this.syncedPath, resolution.path());
		if (hadPathError || pathChanged) {
			reloadFromDiskAndFocusTop();
		} else if (snapshot.revision() != this.syncedRevision) {
			if (this.dirty) {
				enterExternalConflict();
			} else {
				applySilentReload(snapshot);
			}
		} else {
			invalidateLayout();
		}
	}

	private void checkExternalSync() {
		NoteSnapshot snapshot = ConfigManager.getNoteSnapshot();
		if (snapshot.revision() == this.syncedRevision || !Objects.equals(snapshot.path(), this.syncedPath)) {
			return;
		}
		if (this.dirty) {
			enterExternalConflict();
		} else {
			applySilentReload(snapshot);
		}
	}

	private void applySilentReload(NoteSnapshot snapshot) {
		this.syncedRevision = snapshot.revision();
		this.externalConflict = false;
		if (snapshot.content().equals(this.document.getText())) {
			return;
		}
		int prevCaret = this.document.getCaret();
		this.document.setTextAndReset(snapshot.content());
		this.document.setCaret(prevCaret, false);
		this.dirty = false;
		invalidateLayout();
		if (this.font != null) {
			ensureLayoutUpToDate();
		}
	}

	private void enterExternalConflict() {
		if (!this.externalConflict) {
			this.externalConflict = true;
			if (this.font != null) {
				ensureCaretVisible();
			}
		}
	}

	private void resolveConflictByReload() {
		NoteSnapshot snapshot = ConfigManager.loadOrReloadNoteSnapshot();
		this.syncedRevision = snapshot.revision();
		this.syncedPath = snapshot.path();
		this.externalConflict = false;
		this.dirty = false;
		int prevCaret = this.document.getCaret();
		this.document.setTextAndReset(snapshot.content());
		this.document.setCaret(prevCaret, false);
		invalidateLayout();
		if (this.font != null) {
			ensureLayoutUpToDate();
		}
	}

	private void resolveConflictByOverwrite() {
		ConfigManager.NoteSaveResult result = ConfigManager.forceSaveNote(this.document.getText());
		if (result.status() == ConfigManager.NoteSaveStatus.SAVED) {
			this.syncedRevision = result.snapshot().revision();
			this.syncedPath = result.snapshot().path();
			this.dirty = false;
			this.externalConflict = false;
			if (this.font != null) {
				clampScroll();
			}
		}
	}

	private void invalidateLayout() {
		this.cachedVersion = -1L;
		this.cachedLayoutWidth = -1;
	}

	@Override
	protected void init() {
		super.init();
		ClientCompat.startTextInput(this.minecraft, this);
		invalidateLayout();
	}

	//? if >=26.3 {
	@Override
	public boolean isInputCaptured() {
		return true;
	}
	//?}

	@Override
	public boolean isPauseScreen() {
		return ConfigManager.get().isPauseSingleplayer();
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		// Intentionally empty: never dim or blur the live game world behind the panel.
	}

	@Override
	public void tick() {
		super.tick();
		if (this.pathError == null) {
			checkExternalSync();
		}
		if (this.dirty && !this.externalConflict && this.pathError == null
			&& System.currentTimeMillis() - this.lastEditMs >= AUTOSAVE_DEBOUNCE_MS) {
			flushSave();
		}
	}

	public void flushSave() {
		if (this.pathError != null || this.externalConflict || !this.dirty) {
			return;
		}
		ConfigManager.NoteSaveResult result = ConfigManager.saveNoteIfUnchanged(
			this.document.getText(),
			this.syncedRevision
		);
		if (result.status() == ConfigManager.NoteSaveStatus.SAVED) {
			this.syncedRevision = result.snapshot().revision();
			this.syncedPath = result.snapshot().path();
			this.dirty = false;
		} else if (result.status() == ConfigManager.NoteSaveStatus.CONFLICT) {
			enterExternalConflict();
		} else {
			// Back off briefly after a save error so autosave does not hammer disk every tick
			this.lastEditMs = System.currentTimeMillis() + 4400L;
		}
	}

	@Override
	public void onClose() {
		flushSave();
		super.onClose();
	}

	@Override
	public void removed() {
		flushSave();
		ClientCompat.stopTextInput(this.minecraft, this);
		super.removed();
	}

	// ---- Panel geometry helpers ----

	private LightningNotesConfig.PanelSide panelSide() {
		return ConfigManager.get().getPanelSide();
	}

	private int effectivePanelWidth() {
		int maxAllowed = Math.max(LightningNotesConfig.MIN_PANEL_WIDTH, this.width - 36);
		return Math.clamp(ConfigManager.get().getPanelWidth(), LightningNotesConfig.MIN_PANEL_WIDTH, maxAllowed);
	}

	private float slideProgress() {
		if (ConfigManager.get().isReducedMotion()) {
			return 1.0f;
		}
		long elapsed = System.currentTimeMillis() - this.openedAtMs;
		if (elapsed >= SLIDE_DURATION_MS) {
			return 1.0f;
		}
		float t = Math.clamp((float) elapsed / SLIDE_DURATION_MS, 0.0f, 1.0f);
		// Cubic ease-out
		float inv = 1.0f - t;
		return 1.0f - inv * inv * inv;
	}

	private int panelX() {
		int pw = effectivePanelWidth();
		float slide = slideProgress();
		int offset = Math.round((1.0f - slide) * (pw + OUTER_MARGIN));
		if (panelSide() == LightningNotesConfig.PanelSide.LEFT) {
			return OUTER_MARGIN - offset;
		}
		return this.width - OUTER_MARGIN - pw + offset;
	}

	private int panelY() {
		return OUTER_MARGIN;
	}

	private int panelHeight() {
		return Math.max(80, this.height - OUTER_MARGIN * 2);
	}

	private int resizeEdgeX() {
		int px = panelX();
		return panelSide() == LightningNotesConfig.PanelSide.LEFT ? px + effectivePanelWidth() : px;
	}

	private int editorLeft() {
		return panelX() + EDITOR_PAD_X;
	}

	private int editorTop() {
		return panelY() + HEADER_HEIGHT + EDITOR_PAD_Y;
	}

	private int editorWidth() {
		return Math.max(40, effectivePanelWidth() - EDITOR_PAD_X * 2 - SCROLLBAR_WIDTH - 3);
	}

	private boolean hasFooter() {
		return this.pathError != null || this.externalConflict;
	}

	private boolean isFooterTwoRow() {
		int pw = effectivePanelWidth();
		if (this.font == null) {
			return this.pathError != null ? pw < 190 : pw < 220;
		}
		if (this.pathError != null) {
			int msgW = this.font.width(Component.translatable("screen.lightningnotes.notes.path_error"));
			int btnW = this.font.width(Component.translatable("screen.lightningnotes.notes.open_settings")) + FOOTER_BTN_PAD_X * 2;
			return 8 + msgW + 8 + btnW + 6 > pw;
		}
		if (this.externalConflict) {
			int msgW = this.font.width(Component.translatable("screen.lightningnotes.notes.conflict"));
			int reloadW = this.font.width(Component.translatable("screen.lightningnotes.notes.conflict.reload")) + FOOTER_BTN_PAD_X * 2;
			int overwriteW = this.font.width(Component.translatable("screen.lightningnotes.notes.conflict.overwrite")) + FOOTER_BTN_PAD_X * 2;
			return 8 + msgW + 8 + reloadW + FOOTER_BTN_GAP + overwriteW + 6 > pw;
		}
		return false;
	}

	private int footerHeight() {
		if (!hasFooter()) {
			return 0;
		}
		return isFooterTwoRow() ? FOOTER_TWO_ROW_H : FOOTER_SINGLE_ROW_H;
	}

	private int footerTop() {
		return panelY() + panelHeight() - footerHeight();
	}

	private FooterButton footerSettingsButton() {
		Component label = Component.translatable("screen.lightningnotes.notes.open_settings");
		int btnW = this.font.width(label) + FOOTER_BTN_PAD_X * 2;
		int px = panelX();
		int pw = effectivePanelWidth();
		int fy = footerTop();
		if (isFooterTwoRow()) {
			return new FooterButton(px + 6, fy + 18, Math.min(pw - 12, btnW), FOOTER_BTN_H);
		}
		return new FooterButton(px + pw - 6 - btnW, fy + (FOOTER_SINGLE_ROW_H - FOOTER_BTN_H) / 2, btnW, FOOTER_BTN_H);
	}

	private ConflictFooterButtons conflictFooterButtons() {
		Component reloadLabel = Component.translatable("screen.lightningnotes.notes.conflict.reload");
		Component overwriteLabel = Component.translatable("screen.lightningnotes.notes.conflict.overwrite");
		int reloadW = this.font.width(reloadLabel) + FOOTER_BTN_PAD_X * 2;
		int overwriteW = this.font.width(overwriteLabel) + FOOTER_BTN_PAD_X * 2;
		int px = panelX();
		int pw = effectivePanelWidth();
		int fy = footerTop();
		if (isFooterTwoRow()) {
			int avail = Math.max(20, pw - 12 - FOOTER_BTN_GAP);
			int total = reloadW + overwriteW;
			if (total > avail) {
				reloadW = Math.max(10, avail * reloadW / total);
				overwriteW = Math.max(10, avail - reloadW);
			}
			int btnY = fy + 18;
			return new ConflictFooterButtons(
				new FooterButton(px + 6, btnY, reloadW, FOOTER_BTN_H),
				new FooterButton(px + 6 + reloadW + FOOTER_BTN_GAP, btnY, overwriteW, FOOTER_BTN_H)
			);
		}
		int btnY = fy + (FOOTER_SINGLE_ROW_H - FOOTER_BTN_H) / 2;
		int overwriteX = px + pw - 6 - overwriteW;
		int reloadX = overwriteX - FOOTER_BTN_GAP - reloadW;
		return new ConflictFooterButtons(
			new FooterButton(reloadX, btnY, reloadW, FOOTER_BTN_H),
			new FooterButton(overwriteX, btnY, overwriteW, FOOTER_BTN_H)
		);
	}

	private int editorHeight() {
		return Math.max(30, panelHeight() - HEADER_HEIGHT - footerHeight() - EDITOR_PAD_Y * 2);
	}

	private boolean isInsidePanel(double x, double y) {
		int px = panelX();
		int py = panelY();
		return x >= px && x <= px + effectivePanelWidth() && y >= py && y <= py + panelHeight();
	}

	private boolean isOnResizeEdge(double x, double y) {
		int py = panelY();
		return y >= py && y <= py + panelHeight() && Math.abs(x - resizeEdgeX()) <= RESIZE_HIT_HALF;
	}

	private int headerButtonY() {
		return panelY() + (HEADER_HEIGHT - HEADER_BTN_SIZE) / 2;
	}

	private int closeBtnX() {
		return panelX() + effectivePanelWidth() - 6 - HEADER_BTN_SIZE;
	}

	private int settingsBtnX() {
		return closeBtnX() - HEADER_BTN_GAP - HEADER_BTN_SIZE;
	}

	private int pinBtnX() {
		return settingsBtnX() - HEADER_BTN_GAP - HEADER_BTN_SIZE;
	}

	private boolean hitBtn(int bx, int by, double mx, double my) {
		return mx >= bx && mx < bx + HEADER_BTN_SIZE && my >= by && my < by + HEADER_BTN_SIZE;
	}

	private void ensureLayoutUpToDate() {
		int selStart = document.getSelectionStart();
		int selEnd = document.getSelectionEnd();
		int ew = editorWidth();

		if (parsedDocument == null
			|| layoutResult == null
			|| cachedVersion != document.getVersion()
			|| cachedSelStart != selStart
			|| cachedSelEnd != selEnd
			|| cachedLayoutWidth != ew) {
			parsedDocument = MarkdownParser.parse(document.getText(), selStart, selEnd);
			layoutResult = MarkdownLayoutRenderer.layout(this.font, parsedDocument, ew);
			cachedVersion = document.getVersion();
			cachedSelStart = selStart;
			cachedSelEnd = selEnd;
			cachedLayoutWidth = ew;
			clampScroll();
		}
	}

	private void clampScroll() {
		if (layoutResult == null) {
			scrollY = 0;
			return;
		}
		int maxScroll = Math.max(0, layoutResult.totalHeight() - editorHeight());
		scrollY = Math.clamp(scrollY, 0, maxScroll);
	}

	private void ensureCaretVisible() {
		ensureLayoutUpToDate();
		CaretPos pos = MarkdownLayoutRenderer.locateCaret(layoutResult, this.font, document.getCaret());
		int vh = editorHeight();
		if (pos.y() < scrollY) {
			scrollY = pos.y();
		} else if (pos.y() + pos.height() > scrollY + vh) {
			scrollY = pos.y() + pos.height() - vh;
		}
		clampScroll();
	}

	private void markEdited() {
		this.dirty = true;
		this.lastEditMs = System.currentTimeMillis();
		this.lastCaretActivityMs = this.lastEditMs;
		this.preferredCaretX = -1f;
	}

	private void touchCaret() {
		this.lastCaretActivityMs = System.currentTimeMillis();
	}

	// ---- Rendering ----

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		ensureLayoutUpToDate();

		LightningNotesConfig cfg = ConfigManager.get();
		int px = panelX();
		int py = panelY();
		int pw = effectivePanelWidth();
		int ph = panelHeight();

		float bgOpacity = cfg.getPanelOpacity();
		int bgAlpha = Math.clamp(Math.round(bgOpacity * 255.0f), 40, 255);
		int panelBg = (bgAlpha << 24) | 0x0013161E;
		int headerBg = (Math.min(255, bgAlpha + 16) << 24) | 0x00191D28;
		int borderColor = 0x99353D52;
		int dividerColor = 0x66353D52;

		// Main translucent dark panel
		graphics.fill(px, py, px + pw, py + ph, panelBg);
		graphics.fill(px, py, px + pw, py + HEADER_HEIGHT, headerBg);
		graphics.outline(px, py, pw, ph, borderColor);
		graphics.fill(px + 1, py + HEADER_HEIGHT, px + pw - 1, py + HEADER_HEIGHT + 1, dividerColor);

		// Resize handle highlight on inner edge
		boolean hoveringResize = draggingResize || isOnResizeEdge(mouseX, mouseY);
		if (hoveringResize) {
			int edgeX = resizeEdgeX();
			int hlX = panelSide() == LightningNotesConfig.PanelSide.LEFT ? edgeX - 2 : edgeX;
			graphics.fill(hlX, py + 1, hlX + 2, py + ph - 1, draggingResize ? 0xFF7289DA : 0xAA5865F2);
			graphics.requestCursor(CursorTypes.RESIZE_EW);
		}

		// Slim top bar title + icon buttons
		int titleY = py + (HEADER_HEIGHT - this.font.lineHeight) / 2;
		graphics.text(this.font, this.title, px + 8, titleY, 0xFFB8C0D4, false);
		if (this.pathError != null || this.externalConflict) {
			int dotX = px + 8 + this.font.width(this.title) + 5;
			int dotY = py + (HEADER_HEIGHT - 5) / 2;
			if (dotX + 5 < pinBtnX() - 4) {
				int dotColor = this.pathError != null ? 0xFFE05A66 : 0xFFE8A838;
				graphics.fill(dotX, dotY, dotX + 5, dotY + 5, dotColor);
			}
		}

		int btnY = headerButtonY();
		int pinX = pinBtnX();
		int setX = settingsBtnX();
		int clsX = closeBtnX();

		boolean hoverPin = !draggingResize && hitBtn(pinX, btnY, mouseX, mouseY);
		boolean hoverSet = !draggingResize && hitBtn(setX, btnY, mouseX, mouseY);
		boolean hoverCls = !draggingResize && hitBtn(clsX, btnY, mouseX, mouseY);

		drawHeaderButtonBg(graphics, pinX, btnY, hoverPin, cfg.isPinned());
		drawPinIcon(graphics, pinX, btnY, cfg.isPinned() ? 0xFFFFFFFF : (hoverPin ? 0xFFFFFFFF : 0xFFA2ABC0));

		drawHeaderButtonBg(graphics, setX, btnY, hoverSet, false);
		drawGearIcon(graphics, setX, btnY, hoverSet ? 0xFFFFFFFF : 0xFFA2ABC0);

		drawHeaderButtonBg(graphics, clsX, btnY, hoverCls, false);
		drawCloseIcon(graphics, clsX, btnY, hoverCls ? 0xFFFFFFFF : 0xFFA2ABC0);

		if (hoverPin || hoverSet || hoverCls) {
			graphics.requestCursor(CursorTypes.POINTING_HAND);
			Component tip = hoverPin
				? Component.translatable(cfg.isPinned() ? "screen.lightningnotes.notes.unpin" : "screen.lightningnotes.notes.pin")
				: hoverSet
					? Component.translatable("screen.lightningnotes.notes.settings")
					: Component.translatable("screen.lightningnotes.notes.close");
			graphics.setTooltipForNextFrame(this.font, tip, mouseX, mouseY);
		}

		// Scissored Markdown Live Preview viewport
		int edLeft = editorLeft();
		int edTop = editorTop();
		int edW = editorWidth();
		int edH = editorHeight();

		if (slideProgress() >= 1.0f) {
			ClientCompat.setTextInputArea(this.minecraft, edLeft, edTop, edLeft + edW, edTop + edH);
		}

		int viewportBottom = py + ph - footerHeight() - 2;
		graphics.enableScissor(px + 2, py + HEADER_HEIGHT + 1, px + pw - 2, Math.max(py + HEADER_HEIGHT + 1, viewportBottom));

		if (document.getText().isEmpty() && this.pathError == null) {
			graphics.text(
				this.font,
				Component.translatable("screen.lightningnotes.notes.placeholder"),
				edLeft,
				edTop,
				0x669AA3B8,
				false
			);
		}

		boolean caretVisible = ((System.currentTimeMillis() - this.lastCaretActivityMs) / 500L) % 2L == 0L;
		MarkdownLayoutRenderer.render(
			graphics,
			this.font,
			layoutResult,
			edLeft,
			edTop,
			edW,
			edH,
			scrollY,
			document.getSelectionStart(),
			document.getSelectionEnd(),
			document.getCaret(),
			caretVisible,
			1.0f
		);

		graphics.disableScissor();

		// Scrollbar when content overflows
		if (layoutResult.totalHeight() > edH) {
			int trackX = px + pw - SCROLLBAR_WIDTH - 3;
			int trackY = edTop;
			int trackH = edH;
			graphics.fill(trackX, trackY, trackX + SCROLLBAR_WIDTH, trackY + trackH, 0x22FFFFFF);

			int thumbH = Math.max(18, Math.round((float) edH * edH / layoutResult.totalHeight()));
			int maxScroll = Math.max(1, layoutResult.totalHeight() - edH);
			int thumbY = trackY + Math.round((float) scrollY / maxScroll * (trackH - thumbH));
			graphics.fill(trackX, thumbY, trackX + SCROLLBAR_WIDTH, thumbY + thumbH, 0x889AA4BC);
		}

		// Footer bar for path error or external sync conflict
		boolean hoveringFooterBtn = false;
		if (this.pathError != null) {
			hoveringFooterBtn = renderPathErrorFooter(graphics, px, footerTop(), pw, footerHeight(), bgAlpha, mouseX, mouseY);
		} else if (this.externalConflict) {
			hoveringFooterBtn = renderConflictFooter(graphics, px, footerTop(), pw, footerHeight(), bgAlpha, mouseX, mouseY);
		}

		// Editor cursor & interactive hover tooltips (checkboxes & @username mentions)
		if (!hoveringResize && !hoverPin && !hoverSet && !hoverCls && !hoveringFooterBtn
			&& mouseX >= px + 2 && mouseX <= px + pw - 2
			&& mouseY >= py + HEADER_HEIGHT + 1 && mouseY < py + ph - footerHeight()) {
			double relX = mouseX - edLeft;
			double relY = mouseY - edTop + scrollY;
			CheckboxRect cb = MarkdownLayoutRenderer.hitTestCheckbox(layoutResult, relX, relY);
			if (cb != null) {
				graphics.requestCursor(CursorTypes.POINTING_HAND);
			} else {
				graphics.requestCursor(CursorTypes.IBEAM);
				String mention = MarkdownLayoutRenderer.hitTestMention(layoutResult, relX, relY);
				if (mention != null) {
					boolean online = PlayerHeadCache.isOnline(mention);
					Component tip = Component.translatable(
						online ? "screen.lightningnotes.mention.online" : "screen.lightningnotes.mention.offline",
						mention
					);
					graphics.setTooltipForNextFrame(this.font, tip, mouseX, mouseY);
				}
			}
		}

		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
	}

	private boolean renderPathErrorFooter(
		GuiGraphicsExtractor graphics,
		int px,
		int fy,
		int pw,
		int fh,
		int bgAlpha,
		int mouseX,
		int mouseY
	) {
		int footerBg = (Math.min(255, bgAlpha + 20) << 24) | 0x002B161A;
		graphics.fill(px + 1, fy, px + pw - 1, fy + fh - 1, footerBg);
		graphics.fill(px + 1, fy, px + pw - 1, fy + 1, 0xCCE05A66);

		Component msg = Component.translatable("screen.lightningnotes.notes.path_error");
		int textY = isFooterTwoRow() ? fy + 5 : fy + (fh - this.font.lineHeight) / 2;
		graphics.text(this.font, msg, px + 8, textY, 0xFFF5A3AA, false);

		FooterButton settingsBtn = footerSettingsButton();
		boolean hovered = !draggingResize && settingsBtn.contains(mouseX, mouseY);
		drawFooterButton(
			graphics,
			settingsBtn,
			Component.translatable("screen.lightningnotes.notes.open_settings"),
			hovered,
			0xFF3A4154,
			0xFF4C5670
		);
		if (hovered) {
			graphics.requestCursor(CursorTypes.POINTING_HAND);
			return true;
		}
		if (!draggingResize && mouseX >= px && mouseX <= px + pw && mouseY >= fy && mouseY <= fy + fh) {
			Component detail = Component.translatable(ConfigManager.getNotePathErrorKey(this.pathError.error()));
			graphics.setTooltipForNextFrame(this.font, detail, mouseX, mouseY);
		}
		return false;
	}

	private boolean renderConflictFooter(
		GuiGraphicsExtractor graphics,
		int px,
		int fy,
		int pw,
		int fh,
		int bgAlpha,
		int mouseX,
		int mouseY
	) {
		int footerBg = (Math.min(255, bgAlpha + 20) << 24) | 0x002B2214;
		graphics.fill(px + 1, fy, px + pw - 1, fy + fh - 1, footerBg);
		graphics.fill(px + 1, fy, px + pw - 1, fy + 1, 0xCCE8A838);

		Component msg = Component.translatable("screen.lightningnotes.notes.conflict");
		int textY = isFooterTwoRow() ? fy + 5 : fy + (fh - this.font.lineHeight) / 2;
		graphics.text(this.font, msg, px + 8, textY, 0xFFF5D08A, false);

		ConflictFooterButtons buttons = conflictFooterButtons();
		boolean hoverReload = !draggingResize && buttons.reload().contains(mouseX, mouseY);
		boolean hoverOverwrite = !draggingResize && buttons.overwrite().contains(mouseX, mouseY);
		drawFooterButton(
			graphics,
			buttons.reload(),
			Component.translatable("screen.lightningnotes.notes.conflict.reload"),
			hoverReload,
			0xFF3A4154,
			0xFF4C5670
		);
		drawFooterButton(
			graphics,
			buttons.overwrite(),
			Component.translatable("screen.lightningnotes.notes.conflict.overwrite"),
			hoverOverwrite,
			0xFF8A5A1C,
			0xFFA86F24
		);
		if (hoverReload || hoverOverwrite) {
			graphics.requestCursor(CursorTypes.POINTING_HAND);
			return true;
		}
		if (!draggingResize && mouseX >= px && mouseX <= px + pw && mouseY >= fy && mouseY <= fy + fh) {
			Component detail = Component.translatable("screen.lightningnotes.notes.conflict.tooltip");
			graphics.setTooltipForNextFrame(this.font, detail, mouseX, mouseY);
		}
		return false;
	}

	private void drawFooterButton(
		GuiGraphicsExtractor graphics,
		FooterButton btn,
		Component label,
		boolean hovered,
		int bgColor,
		int hoverColor
	) {
		graphics.fill(btn.x(), btn.y(), btn.x() + btn.width(), btn.y() + btn.height(), hovered ? hoverColor : bgColor);
		graphics.outline(btn.x(), btn.y(), btn.width(), btn.height(), 0x88FFFFFF);
		int tx = btn.x() + (btn.width() - this.font.width(label)) / 2;
		int ty = btn.y() + (btn.height() - this.font.lineHeight) / 2;
		graphics.text(this.font, label, tx, ty, 0xFFFFFFFF, false);
	}

	private void drawHeaderButtonBg(GuiGraphicsExtractor graphics, int x, int y, boolean hovered, boolean active) {
		int bg = active ? (hovered ? 0xDD6C7AF5 : 0xBB5865F2) : (hovered ? 0x44FFFFFF : 0x00000000);
		if (bg != 0) {
			graphics.fill(x, y, x + HEADER_BTN_SIZE, y + HEADER_BTN_SIZE, bg);
		}
	}

	private void drawPinIcon(GuiGraphicsExtractor graphics, int x, int y, int color) {
		// Crisp 16x16 pushpin glyph
		graphics.fill(x + 6, y + 3, x + 10, y + 5, color);  // top cap
		graphics.fill(x + 7, y + 5, x + 9, y + 8, color);   // neck
		graphics.fill(x + 5, y + 8, x + 11, y + 10, color); // flange
		graphics.fill(x + 7, y + 10, x + 9, y + 13, color); // needle
	}

	private void drawGearIcon(GuiGraphicsExtractor graphics, int x, int y, int color) {
		// Crisp 16x16 gear glyph
		graphics.fill(x + 7, y + 3, x + 9, y + 5, color);   // top tooth
		graphics.fill(x + 7, y + 11, x + 9, y + 13, color); // bottom tooth
		graphics.fill(x + 3, y + 7, x + 5, y + 9, color);   // left tooth
		graphics.fill(x + 11, y + 7, x + 13, y + 9, color); // right tooth
		graphics.fill(x + 5, y + 5, x + 11, y + 6, color);  // top ring
		graphics.fill(x + 5, y + 10, x + 11, y + 11, color);// bottom ring
		graphics.fill(x + 5, y + 5, x + 6, y + 11, color);  // left ring
		graphics.fill(x + 10, y + 5, x + 11, y + 11, color);// right ring
	}

	private void drawCloseIcon(GuiGraphicsExtractor graphics, int x, int y, int color) {
		// Crisp diagonal X inside 16x16
		for (int i = 0; i < 7; i++) {
			graphics.fill(x + 4 + i, y + 4 + i, x + 6 + i, y + 6 + i, color);
			graphics.fill(x + 10 - i, y + 4 + i, x + 12 - i, y + 6 + i, color);
		}
	}

	// ---- Mouse input ----

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return super.mouseClicked(event, doubled);
		}
		double mx = event.x();
		double my = event.y();

		// 1. Resize border drag
		if (isOnResizeEdge(mx, my)) {
			this.draggingResize = true;
			return true;
		}

		// 2. Clicking outside panel closes immediately
		if (!isInsidePanel(mx, my)) {
			onClose();
			return true;
		}

		// 3. Top bar icon buttons
		int btnY = headerButtonY();
		if (hitBtn(pinBtnX(), btnY, mx, my)) {
			LightningNotesConfig cfg = ConfigManager.get();
			cfg.setPinned(!cfg.isPinned());
			ConfigManager.saveConfig();
			return true;
		}
		if (hitBtn(settingsBtnX(), btnY, mx, my)) {
			flushSave();
			if (this.minecraft != null) {
				ClientCompat.setScreen(this.minecraft, new ConfigScreen(this, this::onConfigUpdated));
			}
			return true;
		}
		if (hitBtn(closeBtnX(), btnY, mx, my)) {
			onClose();
			return true;
		}

		// 4. Footer buttons
		if (hasFooter() && my >= footerTop()) {
			if (this.pathError != null) {
				if (footerSettingsButton().contains(mx, my)) {
					if (this.minecraft != null) {
						ClientCompat.setScreen(this.minecraft, new ConfigScreen(this, this::onConfigUpdated));
					}
				}
			} else if (this.externalConflict) {
				ConflictFooterButtons buttons = conflictFooterButtons();
				if (buttons.reload().contains(mx, my)) {
					resolveConflictByReload();
				} else if (buttons.overwrite().contains(mx, my)) {
					resolveConflictByOverwrite();
				}
			}
			return true;
		}

		// 5. Inside editor viewport
		if (my >= panelY() + HEADER_HEIGHT && my < footerTop()) {
			ensureLayoutUpToDate();
			double relX = mx - editorLeft();
			double relY = my - editorTop() + scrollY;

			// Direct checkbox toggle
			CheckboxRect cb = MarkdownLayoutRenderer.hitTestCheckbox(layoutResult, relX, relY);
			if (cb != null) {
				if (document.toggleCheckboxAtLine(cb.lineIndex())) {
					markEdited();
					flushSave();
				}
				return true;
			}

			int offset = MarkdownLayoutRenderer.hitTestOffset(layoutResult, this.font, relX, relY);
			long now = System.currentTimeMillis();
			boolean nearPrev = Math.hypot(mx - lastClickX, my - lastClickY) <= 5.0;
			if (now - lastClickMs <= MULTI_CLICK_WINDOW_MS && nearPrev) {
				clickStreak = Math.min(3, clickStreak + 1);
			} else {
				clickStreak = 1;
			}
			lastClickMs = now;
			lastClickX = mx;
			lastClickY = my;

			if (clickStreak == 2) {
				document.selectWordAt(offset);
				draggingSelection = false;
			} else if (clickStreak >= 3) {
				document.selectLineAt(offset);
				draggingSelection = false;
			} else {
				document.setCaret(offset, event.hasShiftDown());
				draggingSelection = true;
			}

			preferredCaretX = -1f;
			touchCaret();
			return true;
		}

		return true;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return super.mouseDragged(event, dx, dy);
		}
		if (draggingResize) {
			int maxAllowed = Math.max(LightningNotesConfig.MIN_PANEL_WIDTH, this.width - 36);
			int newWidth;
			if (panelSide() == LightningNotesConfig.PanelSide.LEFT) {
				newWidth = (int) Math.round(event.x() - OUTER_MARGIN);
			} else {
				newWidth = (int) Math.round((this.width - OUTER_MARGIN) - event.x());
			}
			ConfigManager.get().setPanelWidth(Math.clamp(newWidth, LightningNotesConfig.MIN_PANEL_WIDTH, maxAllowed));
			invalidateLayout();
			return true;
		}

		if (draggingSelection) {
			ensureLayoutUpToDate();
			// Auto-scroll gently if dragging above or below viewport
			int edTop = editorTop();
			int edBottom = edTop + editorHeight();
			if (event.y() < edTop) {
				scrollY -= 8;
				clampScroll();
			} else if (event.y() > edBottom) {
				scrollY += 8;
				clampScroll();
			}
			double relX = event.x() - editorLeft();
			double relY = event.y() - edTop + scrollY;
			int offset = MarkdownLayoutRenderer.hitTestOffset(layoutResult, this.font, relX, relY);
			document.setCaret(offset, true);
			touchCaret();
			return true;
		}

		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			if (draggingResize) {
				draggingResize = false;
				ConfigManager.saveConfig();
				return true;
			}
			if (draggingSelection) {
				draggingSelection = false;
				return true;
			}
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollYDelta) {
		if (isInsidePanel(mouseX, mouseY)) {
			ensureLayoutUpToDate();
			scrollY -= (int) Math.round(scrollYDelta * 18.0);
			clampScroll();
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollYDelta);
	}

	// ---- Keyboard input ----

	@Override
	public boolean keyPressed(KeyEvent event) {
		int key = event.key();
		boolean ctrl = event.hasControlDownWithQuirk();
		boolean shift = event.hasShiftDown();

		// Escape closes immediately
		if (event.isEscape()) {
			onClose();
			return true;
		}

		// If the user bound a non-typing function key (F1-F24) to open notes, pressing it again closes
		if (openKeyMapping != null && openKeyMapping.matches(event) && isNonTypingToggleKey(key)) {
			onClose();
			return true;
		}

		// Invalid note path: the buffer is empty and unsavable, so the editor is read-only
		if (this.pathError != null) {
			return true;
		}

		// Clipboard & standard shortcuts
		if (event.isSelectAll()) {
			document.selectAll();
			touchCaret();
			return true;
		}
		if (event.isCopy()) {
			if (document.hasSelection() && this.minecraft != null) {
				this.minecraft.keyboardHandler.setClipboard(document.getSelectedText());
			}
			return true;
		}
		if (event.isCut()) {
			if (document.hasSelection() && this.minecraft != null) {
				this.minecraft.keyboardHandler.setClipboard(document.cutSelection());
				markEdited();
				ensureCaretVisible();
			}
			return true;
		}
		if (event.isPaste()) {
			if (this.minecraft != null) {
				String clip = this.minecraft.keyboardHandler.getClipboard();
				if (clip != null && !clip.isEmpty()) {
					document.insertText(clip);
					markEdited();
					ensureCaretVisible();
				}
			}
			return true;
		}

		if (ctrl) {
			//? if >=26.3 {
			int shortcut = event.shortcutKey();
			boolean isUndo = shortcut == InputConstants.KEYCODE_Z;
			boolean isRedo = shortcut == InputConstants.KEYCODE_Y;
			boolean isBold = shortcut == InputConstants.KEYCODE_B;
			boolean isItalic = shortcut == 'i';
			//?} else {
			/*boolean isUndo = key == InputConstants.KEY_Z;
			boolean isRedo = key == InputConstants.KEY_Y;
			boolean isBold = key == InputConstants.KEY_B;
			boolean isItalic = key == InputConstants.KEY_I;
			*///?}
			if (isUndo) {
				boolean changed = shift ? document.redo() : document.undo();
				if (changed) {
					markEdited();
					ensureCaretVisible();
				}
				return true;
			}
			if (isRedo) {
				if (document.redo()) {
					markEdited();
					ensureCaretVisible();
				}
				return true;
			}
			if (isBold) {
				document.toggleWrap("**");
				markEdited();
				ensureCaretVisible();
				return true;
			}
			if (isItalic) {
				document.toggleWrap("*");
				markEdited();
				ensureCaretVisible();
				return true;
			}
		}

		switch (key) {
			case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
				document.insertNewlineWithAutoContinue();
				markEdited();
				ensureCaretVisible();
				return true;
			}
			case InputConstants.KEY_TAB -> {
				document.indent(shift);
				markEdited();
				ensureCaretVisible();
				return true;
			}
			case InputConstants.KEY_BACKSPACE -> {
				document.backspace(ctrl);
				markEdited();
				ensureCaretVisible();
				return true;
			}
			case InputConstants.KEY_DELETE -> {
				document.deleteForward(ctrl);
				markEdited();
				ensureCaretVisible();
				return true;
			}
			case InputConstants.KEY_LEFT -> {
				document.moveLeft(shift, ctrl);
				preferredCaretX = -1f;
				touchCaret();
				ensureCaretVisible();
				return true;
			}
			case InputConstants.KEY_RIGHT -> {
				document.moveRight(shift, ctrl);
				preferredCaretX = -1f;
				touchCaret();
				ensureCaretVisible();
				return true;
			}
			case InputConstants.KEY_UP -> {
				moveVertical(-1, shift);
				return true;
			}
			case InputConstants.KEY_DOWN -> {
				moveVertical(1, shift);
				return true;
			}
			case InputConstants.KEY_PAGEUP -> {
				moveVertical(-Math.max(1, editorHeight() / (this.font.lineHeight + 4)), shift);
				return true;
			}
			case InputConstants.KEY_PAGEDOWN -> {
				moveVertical(Math.max(1, editorHeight() / (this.font.lineHeight + 4)), shift);
				return true;
			}
			case InputConstants.KEY_HOME -> {
				if (ctrl) {
					document.moveDocStart(shift);
				} else {
					document.moveLineStart(shift);
				}
				preferredCaretX = -1f;
				touchCaret();
				ensureCaretVisible();
				return true;
			}
			case InputConstants.KEY_END -> {
				if (ctrl) {
					document.moveDocEnd(shift);
				} else {
					document.moveLineEnd(shift);
				}
				preferredCaretX = -1f;
				touchCaret();
				ensureCaretVisible();
				return true;
			}
			default -> {
				return super.keyPressed(event);
			}
		}
	}

	private void moveVertical(int deltaLines, boolean select) {
		ensureLayoutUpToDate();
		List<VisualLine> lines = layoutResult.visualLines();
		if (lines.isEmpty()) {
			return;
		}
		CaretPos current = MarkdownLayoutRenderer.locateCaret(layoutResult, this.font, document.getCaret());
		if (preferredCaretX < 0f) {
			preferredCaretX = current.x();
		}
		int targetIdx = Math.clamp(current.visualLineIndex() + deltaLines, 0, lines.size() - 1);
		if (targetIdx == current.visualLineIndex()) {
			document.setCaret(deltaLines < 0 ? 0 : document.getText().length(), select);
		} else {
			int nextOffset = MarkdownLayoutRenderer.hitTestOffsetOnVisualLine(this.font, lines.get(targetIdx), preferredCaretX);
			document.setCaret(nextOffset, select);
		}
		touchCaret();
		ensureCaretVisible();
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		int cp = event.codepoint();
		if (this.pathError != null || Character.isISOControl(cp)) {
			return false;
		}
		String ch = event.codepointAsString();
		if (!ch.isEmpty()) {
			document.insertText(ch);
			markEdited();
			ensureCaretVisible();
			return true;
		}
		return false;
	}

	private static boolean isNonTypingToggleKey(int key) {
		return (key >= InputConstants.KEY_F1 && key <= InputConstants.KEY_F12)
			|| (key >= InputConstants.KEY_F13 && key <= InputConstants.KEY_F24)
			|| key == InputConstants.KEY_INSERT
			|| key == InputConstants.KEY_PAUSE;
	}
}
