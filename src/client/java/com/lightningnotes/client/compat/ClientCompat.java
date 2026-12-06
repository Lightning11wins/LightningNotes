package com.lightningnotes.client.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Isolates minor Minecraft client API differences across 26.1.x, 26.2.x, and 26.3.x
 * using Stonecutter preprocessor directives.
 */
public final class ClientCompat {
	private ClientCompat() {
	}

	public static Screen getScreen(Minecraft mc) {
		//? if >=26.2 {
		return mc.gui.screen();
		//?} else {
		/*return mc.screen;
		*///?}
	}

	public static void setScreen(Minecraft mc, Screen screen) {
		//? if >=26.2 {
		mc.gui.setScreen(screen);
		//?} else {
		/*mc.setScreen(screen);
		*///?}
	}

	public static boolean isHudHidden(Minecraft mc) {
		//? if >=26.2 {
		return mc.gui.hud.isHidden();
		//?} else {
		/*return mc.options.hideGui;
		*///?}
	}

	public static void startTextInput(Minecraft mc, Object owner) {
		if (mc == null) {
			return;
		}
		//? if >=26.3 {
		mc.textInputManager().startTextInput(owner);
		//?} else if >=26.2 {
		/*mc.textInputManager().startTextInput();
		*///?}
	}

	public static void stopTextInput(Minecraft mc, Object owner) {
		if (mc == null) {
			return;
		}
		//? if >=26.3 {
		mc.textInputManager().stopTextInput(owner);
		//?} else if >=26.2 {
		/*mc.textInputManager().stopTextInput();
		*///?}
	}

	public static void setTextInputArea(Minecraft mc, int x0, int y0, int x1, int y1) {
		if (mc == null) {
			return;
		}
		//? if >=26.2 {
		mc.textInputManager().setTextInputArea(x0, y0, x1, y1);
		//?}
	}
}
