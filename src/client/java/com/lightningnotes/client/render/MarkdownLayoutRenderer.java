package com.lightningnotes.client.render;

import com.lightningnotes.markdown.MarkdownModel.BlockType;
import com.lightningnotes.markdown.MarkdownModel.ParsedDocument;
import com.lightningnotes.markdown.MarkdownModel.ParsedLine;
import com.lightningnotes.markdown.MarkdownModel.StyledSegment;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared Live Preview Markdown layout and rendering engine used by both
 * the interactive NotesScreen editor and the passive PinnedNotesHud overlay.
 */
public final class MarkdownLayoutRenderer {
	private static final int BASE_LINE_GAP = 4;
	private static final int LIST_INDENT_STEP = 12;
	private static final int CHECKBOX_SIZE = 8;
	private static final int CHECKBOX_GAP = 5;
	private static final int BLOCKQUOTE_INDENT = 10;
	private static final int CODE_BLOCK_PAD_X = 6;
	private static final int MENTION_PAD_X = 2;
	private static final int MENTION_FACE_GAP = 2;

	// Clean dark Obsidian + Discord-inspired palette
	private static final int COLOR_TEXT = 0xFFECEFF4;
	private static final int COLOR_H1 = 0xFFFFFFFF;
	private static final int COLOR_H2 = 0xFFF3F6FC;
	private static final int COLOR_H3 = 0xFFE5EAF5;
	private static final int COLOR_SYNTAX = 0xFF7B8499;
	private static final int COLOR_QUOTE_TEXT = 0xFFC5CDDD;
	private static final int COLOR_QUOTE_BAR = 0xFF6B8AFD;
	private static final int COLOR_CHECKED_TEXT = 0xFF8C94A6;
	private static final int COLOR_CHECKBOX_BORDER = 0xFF8C96AD;
	private static final int COLOR_CHECKBOX_FILL = 0xFF5865F2;
	private static final int COLOR_LIST_MARKER = 0xFF8892A8;
	private static final int COLOR_HR = 0x668894AA;
	private static final int COLOR_INLINE_CODE_BG = 0x771C2230;
	private static final int COLOR_INLINE_CODE_TEXT = 0xFFB8E1FF;
	private static final int COLOR_CODE_BLOCK_BG = 0x66121622;
	private static final int COLOR_CODE_BLOCK_BORDER = 0xFF3E4A61;
	private static final int COLOR_CODE_BLOCK_TEXT = 0xFFD4DCEB;

	private static final int COLOR_MENTION_ONLINE_BG = 0x485865F2;
	private static final int COLOR_MENTION_ONLINE_BORDER = 0x707289DA;
	private static final int COLOR_MENTION_ONLINE_TEXT = 0xFFDEE3FF;
	private static final int COLOR_MENTION_OFFLINE_BG = 0x38586070;
	private static final int COLOR_MENTION_OFFLINE_BORDER = 0x55707888;
	private static final int COLOR_MENTION_OFFLINE_TEXT = 0xFFAAB2C2;

	private static final int COLOR_SELECTION = 0x665865F2;
	private static final int COLOR_CARET = 0xFFFFFFFF;

	private MarkdownLayoutRenderer() {
	}

	public record CheckboxRect(int lineIndex, int x, int y, int size, boolean checked) {
		public boolean contains(double relX, double relY) {
			return relX >= x - 2 && relX <= x + size + 2 && relY >= y - 2 && relY <= y + size + 2;
		}
	}

	public record VisualRun(
		StyledSegment segment,
		String text,
		int rawStart,
		int rawEnd,
		float x,
		float width,
		boolean hasMentionFace,
		float faceSize
	) {
		public boolean isMentionPill() {
			return segment.isMention();
		}
	}

	public record VisualLine(
		ParsedLine sourceLine,
		boolean firstWrapLine,
		int y,
		int height,
		int contentX,
		int rawStart,
		int rawEnd,
		CheckboxRect checkboxRect,
		List<VisualRun> runs
	) {
	}

	public record LayoutResult(List<VisualLine> visualLines, int totalHeight) {
	}

	public record CaretPos(float x, int y, int height, int visualLineIndex) {
	}

	public static LayoutResult layout(Font font, ParsedDocument doc, int contentWidth) {
		int safeWidth = Math.max(40, contentWidth);
		List<VisualLine> visualLines = new ArrayList<>();
		int y = 0;

		for (ParsedLine line : doc.lines()) {
			// Collapse hidden code fence delimiters cleanly when inactive
			if ((line.blockType() == BlockType.CODE_FENCE_START || line.blockType() == BlockType.CODE_FENCE_END) && !line.activeLine()) {
				int capH = 4;
				visualLines.add(new VisualLine(line, true, y, capH, 0, line.docStart(), line.docEnd(), null, List.of()));
				y += capH;
				continue;
			}

			// Horizontal rule when inactive
			if (line.blockType() == BlockType.HORIZONTAL_RULE && !line.activeLine()) {
				int hrH = font.lineHeight + 4;
				visualLines.add(new VisualLine(line, true, y, hrH, 0, line.docStart(), line.docEnd(), null, List.of()));
				y += hrH;
				continue;
			}

			float scale = line.fontScale();
			int extraTop = switch (line.blockType()) {
				case HEADING_1 -> (line.lineIndex() > 0 ? 5 : 1);
				case HEADING_2 -> (line.lineIndex() > 0 ? 4 : 1);
				case HEADING_3 -> (line.lineIndex() > 0 ? 2 : 0);
				default -> 0;
			};
			y += extraTop;

			int lineHeight = Math.round(font.lineHeight * scale) + BASE_LINE_GAP;
			int contentX = computeContentIndent(font, line);
			int availWidth = Math.max(24, safeWidth - contentX);

			CheckboxRect checkboxRect = null;
			if (line.isCheckbox() && !line.activeLine()) {
				int cbX = line.indentLevel() * LIST_INDENT_STEP + 1;
				int cbY = y + Math.max(0, (lineHeight - BASE_LINE_GAP - CHECKBOX_SIZE) / 2);
				checkboxRect = new CheckboxRect(line.lineIndex(), cbX, cbY, CHECKBOX_SIZE, line.blockType() == BlockType.CHECKBOX_CHECKED);
			}

			if (line.segments().isEmpty()) {
				visualLines.add(new VisualLine(
					line, true, y, lineHeight, contentX,
					line.docStart(), line.docEnd(), checkboxRect, List.of()
				));
				y += lineHeight;
				continue;
			}

			List<List<VisualRun>> wrappedRows = wrapSegments(font, line, scale, contentX, availWidth);
			for (int rowIdx = 0; rowIdx < wrappedRows.size(); rowIdx++) {
				List<VisualRun> rowRuns = wrappedRows.get(rowIdx);
				boolean first = (rowIdx == 0);
				int rowRawStart = first ? line.docStart() : (rowRuns.isEmpty() ? line.docEnd() : rowRuns.get(0).rawStart());
				int rowRawEnd = (rowIdx == wrappedRows.size() - 1)
					? line.docEnd()
					: (rowRuns.isEmpty() ? rowRawStart : rowRuns.get(rowRuns.size() - 1).rawEnd());

				visualLines.add(new VisualLine(
					line,
					first,
					y,
					lineHeight,
					contentX,
					rowRawStart,
					rowRawEnd,
					first ? checkboxRect : null,
					rowRuns
				));
				y += lineHeight;
			}
		}

		return new LayoutResult(visualLines, Math.max(y, font.lineHeight + BASE_LINE_GAP));
	}

	private static int computeContentIndent(Font font, ParsedLine line) {
		if (line.blockType() == BlockType.CODE_BLOCK_LINE) {
			return CODE_BLOCK_PAD_X;
		}
		if (line.blockType() == BlockType.BLOCKQUOTE) {
			return BLOCKQUOTE_INDENT;
		}
		if (line.activeLine()) {
			return 0;
		}
		return switch (line.blockType()) {
			case CHECKBOX_UNCHECKED, CHECKBOX_CHECKED -> line.indentLevel() * LIST_INDENT_STEP + CHECKBOX_SIZE + CHECKBOX_GAP + 1;
			case BULLET_LIST -> line.indentLevel() * LIST_INDENT_STEP + 10;
			case ORDERED_LIST -> line.indentLevel() * LIST_INDENT_STEP + font.width(line.listMarker() + " ") + 2;
			default -> 0;
		};
	}

	private static List<List<VisualRun>> wrapSegments(Font font, ParsedLine line, float scale, int contentX, int availWidth) {
		List<List<VisualRun>> rows = new ArrayList<>();
		List<VisualRun> currentRow = new ArrayList<>();
		float cursorX = contentX;
		float maxX = contentX + availWidth;

		for (StyledSegment seg : line.segments()) {
			// Mention pills never split mid-pill
			if (seg.isMentionPill()) {
				float faceSize = 8.0f * scale;
				float textW = measureText(font, seg.text(), seg, scale);
				float pillW = MENTION_PAD_X + faceSize + MENTION_FACE_GAP + textW + MENTION_PAD_X;
				if (!currentRow.isEmpty() && cursorX + pillW > maxX) {
					rows.add(currentRow);
					currentRow = new ArrayList<>();
					cursorX = contentX;
				}
				currentRow.add(new VisualRun(seg, seg.text(), seg.rawStart(), seg.rawEnd(), cursorX, pillW, true, faceSize));
				cursorX += pillW;
				continue;
			}

			String text = seg.text();
			int segLen = text.length();
			if (segLen == 0) {
				continue;
			}

			int pos = 0;
			while (pos < segLen) {
				String remaining = text.substring(pos);
				float remWidth = measureText(font, remaining, seg, scale);
				float spaceLeft = maxX - cursorX;

				if (remWidth <= spaceLeft) {
					currentRow.add(new VisualRun(
						seg, remaining, seg.rawStart() + pos, seg.rawEnd(), cursorX, remWidth, false, 0f
					));
					cursorX += remWidth;
					break;
				}

				int fitChars = maxCharsFitting(font, remaining, seg, scale, spaceLeft);
				if (fitChars == 0) {
					if (!currentRow.isEmpty()) {
						rows.add(currentRow);
						currentRow = new ArrayList<>();
						cursorX = contentX;
						continue;
					}
					fitChars = 1; // Always make forward progress on tiny widths
				}

				// Prefer breaking at last whitespace if possible
				int breakAt = fitChars;
				if (fitChars < remaining.length()) {
					int lastSpace = remaining.lastIndexOf(' ', fitChars);
					if (lastSpace > 0) {
						breakAt = lastSpace + 1;
					} else if (!currentRow.isEmpty()) {
						// Move the whole word to the next visual line if it fits there
						int nextSpace = remaining.indexOf(' ');
						String firstWord = nextSpace == -1 ? remaining : remaining.substring(0, nextSpace);
						if (measureText(font, firstWord, seg, scale) <= availWidth) {
							rows.add(currentRow);
							currentRow = new ArrayList<>();
							cursorX = contentX;
							continue;
						}
					}
				}

				String chunk = remaining.substring(0, breakAt);
				float chunkW = measureText(font, chunk, seg, scale);
				currentRow.add(new VisualRun(
					seg, chunk, seg.rawStart() + pos, seg.rawStart() + pos + breakAt, cursorX, chunkW, false, 0f
				));
				pos += breakAt;

				if (pos < segLen) {
					rows.add(currentRow);
					currentRow = new ArrayList<>();
					cursorX = contentX;
				} else {
					cursorX += chunkW;
				}
			}
		}

		rows.add(currentRow);
		return rows;
	}

	public static void render(
		GuiGraphicsExtractor graphics,
		Font font,
		LayoutResult layout,
		int originX,
		int originY,
		int viewportWidth,
		int viewportHeight,
		int scrollY,
		int selStart,
		int selEnd,
		int caretOffset,
		boolean showCaret,
		float contentAlpha
	) {
		int visibleTop = scrollY - 24;
		int visibleBottom = scrollY + viewportHeight + 24;

		for (VisualLine vLine : layout.visualLines()) {
			if (vLine.y() + vLine.height() < visibleTop || vLine.y() > visibleBottom) {
				continue;
			}

			int drawY = originY + vLine.y() - scrollY;
			ParsedLine line = vLine.sourceLine();
			float scale = line.fontScale();

			// Block backgrounds & decorations
			if (line.blockType() == BlockType.CODE_BLOCK_LINE
				|| ((line.blockType() == BlockType.CODE_FENCE_START || line.blockType() == BlockType.CODE_FENCE_END) && !line.activeLine())) {
				graphics.fill(
					originX,
					drawY,
					originX + viewportWidth,
					drawY + vLine.height(),
					applyAlpha(COLOR_CODE_BLOCK_BG, contentAlpha)
				);
				graphics.fill(
					originX,
					drawY,
					originX + 2,
					drawY + vLine.height(),
					applyAlpha(COLOR_CODE_BLOCK_BORDER, contentAlpha)
				);
				if ((line.blockType() == BlockType.CODE_FENCE_START || line.blockType() == BlockType.CODE_FENCE_END) && !line.activeLine()) {
					continue;
				}
			}

			if (line.blockType() == BlockType.HORIZONTAL_RULE && !line.activeLine()) {
				int hrY = drawY + vLine.height() / 2;
				graphics.fill(originX, hrY, originX + viewportWidth, hrY + 1, applyAlpha(COLOR_HR, contentAlpha));
				continue;
			}

			if (line.blockType() == BlockType.BLOCKQUOTE) {
				graphics.fill(
					originX + 2,
					drawY,
					originX + 4,
					drawY + vLine.height() - 1,
					applyAlpha(COLOR_QUOTE_BAR, contentAlpha)
				);
			}

			// List / checkbox markers (when inactive)
			if (vLine.firstWrapLine() && !line.activeLine()) {
				if (vLine.checkboxRect() != null) {
					drawCheckbox(graphics, originX + vLine.checkboxRect().x(), originY + vLine.checkboxRect().y() - scrollY, vLine.checkboxRect().size(), vLine.checkboxRect().checked(), contentAlpha);
				} else if (line.blockType() == BlockType.BULLET_LIST) {
					int bx = originX + line.indentLevel() * LIST_INDENT_STEP + 2;
					graphics.text(font, "•", bx, drawY, applyAlpha(COLOR_LIST_MARKER, contentAlpha), false);
				} else if (line.blockType() == BlockType.ORDERED_LIST) {
					int ox = originX + line.indentLevel() * LIST_INDENT_STEP;
					graphics.text(font, line.listMarker(), ox, drawY, applyAlpha(COLOR_LIST_MARKER, contentAlpha), false);
				}
			}

			// Selection highlight behind text
			if (selStart >= 0 && selEnd > selStart && selEnd > vLine.rawStart() && selStart < vLine.rawEnd()) {
				drawLineSelection(graphics, font, vLine, originX, drawY, selStart, selEnd, contentAlpha);
			} else if (selStart >= 0 && selEnd > selStart && vLine.rawStart() == vLine.rawEnd()
				&& selStart <= vLine.rawStart() && selEnd > vLine.rawStart()) {
				// Empty line inside multiline selection
				int sx = originX + vLine.contentX();
				graphics.fill(sx, drawY - 1, sx + 5, drawY + vLine.height() - BASE_LINE_GAP + 1, applyAlpha(COLOR_SELECTION, contentAlpha));
			}

			// Runs
			for (VisualRun run : vLine.runs()) {
				StyledSegment seg = run.segment();
				int runX = originX + Math.round(run.x());

				if (run.hasMentionFace()) {
					drawMentionPill(graphics, font, run, runX, drawY, scale, contentAlpha);
					continue;
				}

				// Editing state of a @mention: keep subtle Discord pill backdrop while showing raw @username
				if (seg.mentionEditing()) {
					boolean online = PlayerHeadCache.isOnline(seg.mentionUsername());
					int bg = online ? COLOR_MENTION_ONLINE_BG : COLOR_MENTION_OFFLINE_BG;
					int pillH = Math.round(font.lineHeight * scale) + 2;
					graphics.fill(
						runX - 1,
						drawY - 1,
						runX + Math.round(run.width()) + 1,
						drawY + pillH - 1,
						applyAlpha(bg, contentAlpha)
					);
				} else if (seg.inlineCode() && line.blockType() != BlockType.CODE_BLOCK_LINE) {
					int pillH = Math.round(font.lineHeight * scale) + 2;
					graphics.fill(
						runX - 1,
						drawY - 1,
						runX + Math.round(run.width()) + 1,
						drawY + pillH - 1,
						applyAlpha(COLOR_INLINE_CODE_BG, contentAlpha)
					);
				}

				int color = resolveRunColor(line, seg);
				Component comp = styledComponent(run.text(), seg);
				drawScaledText(graphics, font, comp, originX + run.x(), drawY, scale, applyAlpha(color, contentAlpha));
			}
		}

		// Caret
		if (showCaret && caretOffset >= 0) {
			CaretPos caretPos = locateCaret(layout, font, caretOffset);
			int cx = originX + Math.round(caretPos.x());
			int cy = originY + caretPos.y() - scrollY;
			int ch = Math.max(font.lineHeight, caretPos.height() - BASE_LINE_GAP);
			if (cy + ch >= originY && cy <= originY + viewportHeight) {
				graphics.fill(cx, cy - 1, cx + 1, cy + ch + 1, applyAlpha(COLOR_CARET, contentAlpha));
			}
		}
	}

	private static void drawMentionPill(
		GuiGraphicsExtractor graphics,
		Font font,
		VisualRun run,
		int x,
		int y,
		float scale,
		float contentAlpha
	) {
		StyledSegment seg = run.segment();
		String username = seg.mentionUsername();
		PlayerHeadCache.PlayerStatus status = PlayerHeadCache.resolve(username);
		boolean online = status.online();

		int bg = online ? COLOR_MENTION_ONLINE_BG : COLOR_MENTION_OFFLINE_BG;
		int border = online ? COLOR_MENTION_ONLINE_BORDER : COLOR_MENTION_OFFLINE_BORDER;
		int textColor = online ? COLOR_MENTION_ONLINE_TEXT : COLOR_MENTION_OFFLINE_TEXT;

		int pillW = Math.round(run.width());
		int pillH = Math.round(font.lineHeight * scale) + 2;
		int pillTop = y - 1;

		// Discord-like tag pill background + crisp subtle 1px border
		graphics.fill(x, pillTop, x + pillW, pillTop + pillH, applyAlpha(bg, contentAlpha));
		graphics.outline(x, pillTop, pillW, pillH, applyAlpha(border, contentAlpha));

		// Player face in place of '@' (full color when online, grayscale when offline)
		int facePx = Math.max(7, Math.round(run.faceSize()));
		int faceX = x + MENTION_PAD_X;
		int faceY = pillTop + Math.max(1, (pillH - facePx) / 2);
		PlayerHeadCache.renderFace(graphics, status, faceX, faceY, facePx, contentAlpha);

		// Username text next to face
		float textX = faceX + facePx + MENTION_FACE_GAP;
		Component nameComp = styledComponent(run.text(), seg);
		drawScaledText(graphics, font, nameComp, textX, y, scale, applyAlpha(textColor, contentAlpha));
	}

	private static void drawCheckbox(GuiGraphicsExtractor graphics, int x, int y, int size, boolean checked, float alpha) {
		if (checked) {
			graphics.fill(x, y, x + size, y + size, applyAlpha(COLOR_CHECKBOX_FILL, alpha));
			int checkColor = applyAlpha(0xFFFFFFFF, alpha);
			// Crisp pixel checkmark inside 8x8 box
			graphics.fill(x + 2, y + 4, x + 3, y + 6, checkColor);
			graphics.fill(x + 3, y + 5, x + 4, y + 7, checkColor);
			graphics.fill(x + 4, y + 4, x + 5, y + 6, checkColor);
			graphics.fill(x + 5, y + 2, x + 6, y + 5, checkColor);
			graphics.fill(x + 6, y + 1, x + 7, y + 3, checkColor);
		} else {
			graphics.fill(x, y, x + size, y + size, applyAlpha(0x44161A24, alpha));
			graphics.outline(x, y, size, size, applyAlpha(COLOR_CHECKBOX_BORDER, alpha));
		}
	}

	private static void drawLineSelection(
		GuiGraphicsExtractor graphics,
		Font font,
		VisualLine vLine,
		int originX,
		int drawY,
		int selStart,
		int selEnd,
		float alpha
	) {
		int clampedStart = Math.max(selStart, vLine.rawStart());
		int clampedEnd = Math.min(selEnd, vLine.rawEnd());
		float x1 = xForOffsetOnVisualLine(font, vLine, clampedStart);
		float x2 = xForOffsetOnVisualLine(font, vLine, clampedEnd);
		if (x2 <= x1) {
			x2 = x1 + 4;
		}
		int top = drawY - 1;
		int bottom = drawY + vLine.height() - BASE_LINE_GAP + 1;
		graphics.fill(originX + Math.round(x1), top, originX + Math.round(x2), bottom, applyAlpha(COLOR_SELECTION, alpha));
	}

	private static void drawScaledText(
		GuiGraphicsExtractor graphics,
		Font font,
		Component text,
		float x,
		int y,
		float scale,
		int color
	) {
		if (Math.abs(scale - 1.0f) < 0.001f) {
			graphics.text(font, text, Math.round(x), y, color, false);
			return;
		}
		graphics.pose().pushMatrix();
		graphics.pose().translate(x, y);
		graphics.pose().scale(scale, scale);
		graphics.text(font, text, 0, 0, color, false);
		graphics.pose().popMatrix();
	}

	private static int resolveRunColor(ParsedLine line, StyledSegment seg) {
		if (seg.syntaxMarker()) {
			return COLOR_SYNTAX;
		}
		if (seg.mentionEditing()) {
			return PlayerHeadCache.isOnline(seg.mentionUsername()) ? COLOR_MENTION_ONLINE_TEXT : COLOR_MENTION_OFFLINE_TEXT;
		}
		if (line.blockType() == BlockType.CODE_BLOCK_LINE) {
			return COLOR_CODE_BLOCK_TEXT;
		}
		if (seg.inlineCode()) {
			return COLOR_INLINE_CODE_TEXT;
		}
		if (line.blockType() == BlockType.CHECKBOX_CHECKED) {
			return COLOR_CHECKED_TEXT;
		}
		if (line.blockType() == BlockType.BLOCKQUOTE) {
			return COLOR_QUOTE_TEXT;
		}
		return switch (line.blockType()) {
			case HEADING_1 -> COLOR_H1;
			case HEADING_2 -> COLOR_H2;
			case HEADING_3 -> COLOR_H3;
			default -> COLOR_TEXT;
		};
	}

	public static int hitTestOffset(LayoutResult layout, Font font, double relX, double relY) {
		List<VisualLine> lines = layout.visualLines();
		if (lines.isEmpty()) {
			return 0;
		}
		int vIdx = findVisualLineIndexAtY(lines, relY);
		return hitTestOffsetOnVisualLine(font, lines.get(vIdx), relX);
	}

	public static int hitTestOffsetOnVisualLine(Font font, VisualLine vLine, double relX) {
		List<VisualRun> runs = vLine.runs();
		if (runs.isEmpty()) {
			return vLine.rawEnd();
		}
		float scale = vLine.sourceLine().fontScale();

		for (VisualRun run : runs) {
			if (relX <= run.x()) {
				return run.rawStart();
			}
			if (relX < run.x() + run.width()) {
				if (run.hasMentionFace()) {
					float nameStartX = run.x() + MENTION_PAD_X + run.faceSize() + MENTION_FACE_GAP;
					if (relX < nameStartX) {
						return run.rawStart(); // Clicked on face -> '@' position
					}
					int charIdx = findClosestCharIndex(font, run.text(), run.segment(), scale, relX - nameStartX);
					return Math.min(run.rawEnd(), run.rawStart() + 1 + charIdx);
				}
				int charIdx = findClosestCharIndex(font, run.text(), run.segment(), scale, relX - run.x());
				return Math.min(run.rawEnd(), run.rawStart() + charIdx);
			}
		}

		return vLine.rawEnd();
	}

	public static CaretPos locateCaret(LayoutResult layout, Font font, int rawOffset) {
		List<VisualLine> lines = layout.visualLines();
		if (lines.isEmpty()) {
			return new CaretPos(0, 0, font.lineHeight + BASE_LINE_GAP, 0);
		}

		int chosen = lines.size() - 1;
		for (int i = 0; i < lines.size(); i++) {
			VisualLine vl = lines.get(i);
			if (rawOffset >= vl.rawStart() && rawOffset <= vl.rawEnd()) {
				chosen = i;
				// If wrapped and offset is strictly less than rawEnd, or last wrap of this source line, pick it
				boolean nextSameSource = (i + 1 < lines.size()) && lines.get(i + 1).sourceLine().lineIndex() == vl.sourceLine().lineIndex();
				if (!nextSameSource || rawOffset < vl.rawEnd()) {
					break;
				}
			}
			if (rawOffset < vl.rawStart()) {
				chosen = Math.max(0, i - 1);
				break;
			}
		}

		VisualLine vl = lines.get(chosen);
		float x = xForOffsetOnVisualLine(font, vl, rawOffset);
		return new CaretPos(x, vl.y(), vl.height(), chosen);
	}

	public static float xForOffsetOnVisualLine(Font font, VisualLine vLine, int rawOffset) {
		float scale = vLine.sourceLine().fontScale();
		float fallbackX = vLine.contentX();

		for (VisualRun run : vLine.runs()) {
			if (rawOffset <= run.rawStart()) {
				return run.x();
			}
			if (rawOffset <= run.rawEnd()) {
				if (run.hasMentionFace()) {
					int rel = rawOffset - run.rawStart();
					if (rel <= 0) {
						return run.x();
					}
					int nameChars = Math.clamp(rel - 1, 0, run.text().length());
					return run.x() + MENTION_PAD_X + run.faceSize() + MENTION_FACE_GAP
						+ measureText(font, run.text().substring(0, nameChars), run.segment(), scale);
				}
				int local = Math.clamp(rawOffset - run.rawStart(), 0, run.text().length());
				return run.x() + measureText(font, run.text().substring(0, local), run.segment(), scale);
			}
			fallbackX = run.x() + run.width();
		}

		return fallbackX;
	}

	public static CheckboxRect hitTestCheckbox(LayoutResult layout, double relX, double relY) {
		for (VisualLine vl : layout.visualLines()) {
			if (vl.checkboxRect() != null && vl.checkboxRect().contains(relX, relY)) {
				return vl.checkboxRect();
			}
		}
		return null;
	}

	public static String hitTestMention(LayoutResult layout, double relX, double relY) {
		for (VisualLine vl : layout.visualLines()) {
			if (relY >= vl.y() - 1 && relY <= vl.y() + vl.height()) {
				for (VisualRun run : vl.runs()) {
					if (run.isMentionPill() && relX >= run.x() && relX <= run.x() + run.width()) {
						return run.segment().mentionUsername();
					}
				}
			}
		}
		return null;
	}

	private static int findVisualLineIndexAtY(List<VisualLine> lines, double relY) {
		if (relY <= lines.get(0).y()) {
			return 0;
		}
		for (int i = 0; i < lines.size(); i++) {
			VisualLine vl = lines.get(i);
			if (relY < vl.y() + vl.height()) {
				return i;
			}
		}
		return lines.size() - 1;
	}

	private static int findClosestCharIndex(Font font, String text, StyledSegment seg, float scale, double targetX) {
		if (targetX <= 0 || text.isEmpty()) {
			return 0;
		}
		float prevW = 0f;
		for (int i = 1; i <= text.length(); i++) {
			float curW = measureText(font, text.substring(0, i), seg, scale);
			if (curW >= targetX) {
				return (targetX - prevW) < (curW - targetX) ? i - 1 : i;
			}
			prevW = curW;
		}
		return text.length();
	}

	private static int maxCharsFitting(Font font, String text, StyledSegment seg, float scale, float maxWidth) {
		if (maxWidth <= 0 || text.isEmpty()) {
			return 0;
		}
		int lo = 0;
		int hi = text.length();
		while (lo < hi) {
			int mid = (lo + hi + 1) >>> 1;
			if (measureText(font, text.substring(0, mid), seg, scale) <= maxWidth) {
				lo = mid;
			} else {
				hi = mid - 1;
			}
		}
		return lo;
	}

	private static float measureText(Font font, String text, StyledSegment seg, float scale) {
		if (text.isEmpty()) {
			return 0f;
		}
		return font.width(styledComponent(text, seg)) * scale;
	}

	private static Component styledComponent(String text, StyledSegment seg) {
		Style style = Style.EMPTY;
		if (seg.bold()) {
			style = style.withBold(true);
		}
		if (seg.italic()) {
			style = style.withItalic(true);
		}
		if (seg.strikethrough()) {
			style = style.withStrikethrough(true);
		}
		return Component.literal(text).withStyle(style);
	}

	public static int applyAlpha(int argb, float factor) {
		int a = (argb >>> 24) & 0xFF;
		int scaled = Math.clamp(Math.round(a * factor), 0, 255);
		return (scaled << 24) | (argb & 0x00FFFFFF);
	}
}
