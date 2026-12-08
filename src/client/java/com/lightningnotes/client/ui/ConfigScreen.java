package com.lightningnotes.client.ui;

import com.lightningnotes.client.compat.ClientCompat;
import com.lightningnotes.client.config.ConfigManager;
import com.lightningnotes.config.LightningNotesConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class ConfigScreen extends Screen {
	private final Screen parent;
	private final Runnable onSaved;
	private final LightningNotesConfig draft;

	private EditBox notePathBox;
	private Button doneButton;
	private LightningNotesConfig.NotePathResolution pathValidation;
	private int panelTop;
	private int panelLeft;
	private int panelWidth;

	public ConfigScreen(Screen parent) {
		this(parent, null);
	}

	public ConfigScreen(Screen parent, Runnable onSaved) {
		super(Component.translatable("screen.lightningnotes.config.title"));
		this.parent = parent;
		this.onSaved = onSaved;
		this.draft = ConfigManager.get().copy();
	}

	@Override
	protected void init() {
		this.panelWidth = Math.min(340, this.width - 24);
		this.panelLeft = (this.width - this.panelWidth) / 2;
		int rowHeight = 24;
		int totalHeight = 217;
		this.panelTop = Math.max(24, (this.height - totalHeight) / 2);

		int y = this.panelTop + 16;

		// Note file path + reset button
		int resetWidth = 54;
		int pathWidth = this.panelWidth - resetWidth - 4;
		this.notePathBox = new EditBox(
			this.font,
			this.panelLeft,
			y,
			pathWidth,
			20,
			Component.translatable("screen.lightningnotes.config.note_path")
		);
		this.notePathBox.setMaxLength(512);
		this.notePathBox.setValue(this.draft.getNoteFilePath());
		this.notePathBox.setHint(Component.literal(ConfigManager.getDefaultNotePath().toString()));
		this.notePathBox.setResponder(value -> {
			this.draft.setNoteFilePath(value);
			updatePathValidation();
		});
		this.addRenderableWidget(this.notePathBox);

		this.addRenderableWidget(Button.builder(
			Component.translatable("screen.lightningnotes.config.reset_path"),
			btn -> {
				this.draft.setNoteFilePath("");
				this.notePathBox.setValue("");
				updatePathValidation();
			}
		).bounds(this.panelLeft + pathWidth + 4, y, resetWidth, 20).build());

		y += rowHeight + 16;

		int halfWidth = (this.panelWidth - 6) / 2;
		int rightColX = this.panelLeft + halfWidth + 6;

		// Row 2: Panel Side | Panel Width
		this.addRenderableWidget(CycleButton.<LightningNotesConfig.PanelSide>builder(
			side -> Component.translatable(
				side == LightningNotesConfig.PanelSide.LEFT
					? "screen.lightningnotes.config.panel_side.left"
					: "screen.lightningnotes.config.panel_side.right"
			),
			this.draft.getPanelSide()
		)
			.withValues(LightningNotesConfig.PanelSide.RIGHT, LightningNotesConfig.PanelSide.LEFT)
			.create(
				this.panelLeft,
				y,
				halfWidth,
				20,
				Component.translatable("screen.lightningnotes.config.panel_side"),
				(button, value) -> this.draft.setPanelSide(value)
			));

		this.addRenderableWidget(new WidthSlider(rightColX, y, halfWidth, 20));

		y += rowHeight;

		// Row 3: Panel Opacity | Pinned HUD Opacity
		this.addRenderableWidget(new OpacitySlider(
			this.panelLeft,
			y,
			halfWidth,
			20,
			"screen.lightningnotes.config.panel_opacity",
			LightningNotesConfig.MIN_PANEL_OPACITY,
			this.draft.getPanelOpacity(),
			this.draft::setPanelOpacity
		));

		this.addRenderableWidget(new OpacitySlider(
			rightColX,
			y,
			halfWidth,
			20,
			"screen.lightningnotes.config.hud_opacity",
			LightningNotesConfig.MIN_HUD_OPACITY,
			this.draft.getHudOpacity(),
			this.draft::setHudOpacity
		));

		y += rowHeight;

		// Row 4: Pause Singleplayer | Auto-Close on Damage
		this.addRenderableWidget(CycleButton.onOffBuilder(this.draft.isPauseSingleplayer())
			.create(
				this.panelLeft,
				y,
				halfWidth,
				20,
				Component.translatable("screen.lightningnotes.config.pause_singleplayer"),
				(button, value) -> this.draft.setPauseSingleplayer(value)
			));

		this.addRenderableWidget(CycleButton.onOffBuilder(this.draft.isAutoCloseOnDamage())
			.create(
				rightColX,
				y,
				halfWidth,
				20,
				Component.translatable("screen.lightningnotes.config.auto_close_damage"),
				(button, value) -> this.draft.setAutoCloseOnDamage(value)
			));

		y += rowHeight;

		// Row 5: Reduced Motion
		this.addRenderableWidget(CycleButton.onOffBuilder(this.draft.isReducedMotion())
			.create(
				this.panelLeft,
				y,
				this.panelWidth,
				20,
				Component.translatable("screen.lightningnotes.config.reduced_motion"),
				(button, value) -> this.draft.setReducedMotion(value)
			));

		y += rowHeight + 10;

		// Bottom buttons: Save & Done | Cancel
		this.doneButton = this.addRenderableWidget(Button.builder(
			Component.translatable("screen.lightningnotes.config.done"),
			btn -> saveAndClose()
		).bounds(this.panelLeft, y, halfWidth, 20).build());

		this.addRenderableWidget(Button.builder(
			Component.translatable("screen.lightningnotes.config.cancel"),
			btn -> onClose()
		).bounds(rightColX, y, halfWidth, 20).build());

		updatePathValidation();
	}

	private void updatePathValidation() {
		this.pathValidation = LightningNotesConfig.validateNotePath(
			this.draft.getNoteFilePath(),
			ConfigManager.getConfigDir()
		);
		if (this.doneButton != null) {
			this.doneButton.active = this.pathValidation.isValid();
		}
	}

	private void saveAndClose() {
		updatePathValidation();
		if (!this.pathValidation.isValid()) {
			return;
		}
		this.draft.sanitize();
		ConfigManager.get().copyFrom(this.draft);
		ConfigManager.saveConfig();
		ConfigManager.loadOrReloadNote();
		if (this.onSaved != null) {
			this.onSaved.run();
		}
		onClose();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(this.font, this.title, this.width / 2, Math.max(8, this.panelTop - 14), 0xFFFFFFFF);
		graphics.text(
			this.font,
			Component.translatable("screen.lightningnotes.config.note_path"),
			this.panelLeft,
			this.panelTop + 4,
			0xFFCCCCCC
		);
		if (this.pathValidation != null && !this.pathValidation.isValid()) {
			graphics.text(
				this.font,
				Component.translatable(ConfigManager.getNotePathErrorKey(this.pathValidation.error())),
				this.panelLeft,
				this.panelTop + 39,
				0xFFFF7A85
			);
		}
	}

	@Override
	public void onClose() {
		if (this.minecraft != null) {
			ClientCompat.setScreen(this.minecraft, this.parent);
		}
	}

	private class WidthSlider extends AbstractSliderButton {
		WidthSlider(int x, int y, int width, int height) {
			super(x, y, width, height, Component.empty(), toNormalized(draft.getPanelWidth()));
			updateMessage();
		}

		private static double toNormalized(int px) {
			return (double) (px - LightningNotesConfig.MIN_PANEL_WIDTH)
				/ (LightningNotesConfig.MAX_PANEL_WIDTH - LightningNotesConfig.MIN_PANEL_WIDTH);
		}

		private int currentPixels() {
			return LightningNotesConfig.MIN_PANEL_WIDTH + (int) Math.round(
				this.value * (LightningNotesConfig.MAX_PANEL_WIDTH - LightningNotesConfig.MIN_PANEL_WIDTH)
			);
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.translatable("screen.lightningnotes.config.panel_width", currentPixels()));
		}

		@Override
		protected void applyValue() {
			draft.setPanelWidth(currentPixels());
		}
	}

	private static class OpacitySlider extends AbstractSliderButton {
		private final String translationKey;
		private final float min;
		private final FloatConsumer setter;

		OpacitySlider(int x, int y, int width, int height, String translationKey, float min, float initial, FloatConsumer setter) {
			super(x, y, width, height, Component.empty(), (initial - min) / (1.0f - min));
			this.translationKey = translationKey;
			this.min = min;
			this.setter = setter;
			updateMessage();
		}

		private float currentOpacity() {
			return min + (float) (this.value * (1.0f - min));
		}

		@Override
		protected void updateMessage() {
			int pct = Math.round(currentOpacity() * 100.0f);
			setMessage(Component.translatable(translationKey, pct));
		}

		@Override
		protected void applyValue() {
			setter.accept(currentOpacity());
		}
	}

	@FunctionalInterface
	private interface FloatConsumer {
		void accept(float value);
	}
}
