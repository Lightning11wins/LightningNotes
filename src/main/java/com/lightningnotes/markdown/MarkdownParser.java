package com.lightningnotes.markdown;

import com.lightningnotes.markdown.MarkdownModel.BlockType;
import com.lightningnotes.markdown.MarkdownModel.ParsedDocument;
import com.lightningnotes.markdown.MarkdownModel.ParsedLine;
import com.lightningnotes.markdown.MarkdownModel.StyledSegment;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Obsidian-style Live Preview Markdown parser.
 *
 * <ul>
 *   <li>Block markers (#, -, 1., - [ ], >, ---, ```) reveal muted on the active line while keeping styling.</li>
 *   <li>Inline markers (**, *, ***, ~~, `, @mention) reveal muted only when the cursor/selection touches that span.</li>
 *   <li>Every emitted StyledSegment tracks exact [rawStart, rawEnd] offsets in the raw document for accurate
 *       caret mapping and click hit-testing.</li>
 * </ul>
 */
public final class MarkdownParser {
	private static final Pattern HEADING_PATTERN = Pattern.compile("^(#{1,6})\\s+(.*)$");
	private static final Pattern CHECKBOX_PATTERN = Pattern.compile("^([ \\t]*)[-*]\\s+\\[([ xX])]\\s(.*)$");
	private static final Pattern BULLET_PATTERN = Pattern.compile("^([ \\t]*)[-*]\\s+(.*)$");
	private static final Pattern ORDERED_PATTERN = Pattern.compile("^([ \\t]*)(\\d+\\.)\\s+(.*)$");
	private static final Pattern BLOCKQUOTE_PATTERN = Pattern.compile("^(>\\s?)(.*)$");
	private static final Pattern HR_PATTERN = Pattern.compile("^\\s*(?:(-\\s*){3,}|(\\*\\s*){3,}|(_\\s*){3,})$");
	private static final Pattern CODE_FENCE_PATTERN = Pattern.compile("^\\s*```.*$");

	private MarkdownParser() {
	}

	/**
	 * Parses the full document with Live Preview visibility computed against [selStart, selEnd].
	 * Pass selStart = -1, selEnd = -1 for fully-rendered mode (e.g., pinned HUD).
	 */
	public static ParsedDocument parse(String rawDocument, int selStart, int selEnd) {
		String doc = rawDocument == null ? "" : rawDocument;
		List<ParsedLine> lines = new ArrayList<>();

		boolean inCodeBlock = false;
		int lineIndex = 0;
		int pos = 0;
		int len = doc.length();

		while (true) {
			int nl = doc.indexOf('\n', pos);
			int lineEnd = (nl == -1) ? len : nl;
			String rawLine = doc.substring(pos, lineEnd);
			boolean activeLine = selStart >= 0 && selEnd >= pos && selStart <= lineEnd;

			ParsedLine parsed;
			if (CODE_FENCE_PATTERN.matcher(rawLine).matches()) {
				BlockType fenceType = inCodeBlock ? BlockType.CODE_FENCE_END : BlockType.CODE_FENCE_START;
				inCodeBlock = !inCodeBlock;
				List<StyledSegment> segs = new ArrayList<>();
				if (activeLine) {
					segs.add(new StyledSegment(rawLine, pos, lineEnd, false, false, false, true, true, null, false));
				}
				parsed = new ParsedLine(lineIndex, pos, lineEnd, rawLine, fenceType, 0, rawLine.length(), "", activeLine, segs);
			} else if (inCodeBlock) {
				List<StyledSegment> segs = new ArrayList<>();
				segs.add(new StyledSegment(rawLine, pos, lineEnd, false, false, false, true, false, null, false));
				parsed = new ParsedLine(lineIndex, pos, lineEnd, rawLine, BlockType.CODE_BLOCK_LINE, 0, 0, "", activeLine, segs);
			} else {
				parsed = parseNormalLine(lineIndex, pos, lineEnd, rawLine, activeLine, selStart, selEnd);
			}

			lines.add(parsed);
			lineIndex++;

			if (nl == -1) {
				break;
			}
			pos = nl + 1;
		}

		return new ParsedDocument(lines);
	}

	private static ParsedLine parseNormalLine(
		int lineIndex,
		int docStart,
		int docEnd,
		String rawLine,
		boolean activeLine,
		int selStart,
		int selEnd
	) {
		// Horizontal rule
		if (!rawLine.isBlank() && HR_PATTERN.matcher(rawLine).matches()) {
			List<StyledSegment> segs = new ArrayList<>();
			if (activeLine) {
				segs.add(new StyledSegment(rawLine, docStart, docEnd, false, false, false, false, true, null, false));
			}
			return new ParsedLine(lineIndex, docStart, docEnd, rawLine, BlockType.HORIZONTAL_RULE, 0, rawLine.length(), "", activeLine, segs);
		}

		// Heading
		Matcher heading = HEADING_PATTERN.matcher(rawLine);
		if (heading.matches()) {
			int hashes = heading.group(1).length();
			BlockType type = switch (hashes) {
				case 1 -> BlockType.HEADING_1;
				case 2 -> BlockType.HEADING_2;
				default -> BlockType.HEADING_3;
			};
			int prefixEnd = heading.start(2);
			List<StyledSegment> segs = new ArrayList<>();
			if (activeLine) {
				segs.add(new StyledSegment(
					rawLine.substring(0, prefixEnd),
					docStart,
					docStart + prefixEnd,
					true, false, false, false, true, null, false
				));
			}
			parseInline(rawLine, prefixEnd, rawLine.length(), docStart, true, false, false, selStart, selEnd, segs);
			return new ParsedLine(lineIndex, docStart, docEnd, rawLine, type, 0, prefixEnd, "", activeLine, segs);
		}

		// Checkbox list (- [ ] / - [x])
		Matcher checkbox = CHECKBOX_PATTERN.matcher(rawLine);
		if (checkbox.matches()) {
			int indent = computeIndentLevel(checkbox.group(1));
			boolean checked = !checkbox.group(2).equals(" ");
			int prefixEnd = checkbox.start(3);
			BlockType type = checked ? BlockType.CHECKBOX_CHECKED : BlockType.CHECKBOX_UNCHECKED;
			List<StyledSegment> segs = new ArrayList<>();
			if (activeLine) {
				segs.add(new StyledSegment(
					rawLine.substring(0, prefixEnd),
					docStart,
					docStart + prefixEnd,
					false, false, false, false, true, null, false
				));
			}
			parseInline(rawLine, prefixEnd, rawLine.length(), docStart, false, false, checked, selStart, selEnd, segs);
			return new ParsedLine(lineIndex, docStart, docEnd, rawLine, type, indent, prefixEnd, "", activeLine, segs);
		}

		// Bullet list
		Matcher bullet = BULLET_PATTERN.matcher(rawLine);
		if (bullet.matches()) {
			int indent = computeIndentLevel(bullet.group(1));
			int prefixEnd = bullet.start(2);
			List<StyledSegment> segs = new ArrayList<>();
			if (activeLine) {
				segs.add(new StyledSegment(
					rawLine.substring(0, prefixEnd),
					docStart,
					docStart + prefixEnd,
					false, false, false, false, true, null, false
				));
			}
			parseInline(rawLine, prefixEnd, rawLine.length(), docStart, false, false, false, selStart, selEnd, segs);
			return new ParsedLine(lineIndex, docStart, docEnd, rawLine, BlockType.BULLET_LIST, indent, prefixEnd, "•", activeLine, segs);
		}

		// Ordered list
		Matcher ordered = ORDERED_PATTERN.matcher(rawLine);
		if (ordered.matches()) {
			int indent = computeIndentLevel(ordered.group(1));
			String marker = ordered.group(2);
			int prefixEnd = ordered.start(3);
			List<StyledSegment> segs = new ArrayList<>();
			if (activeLine) {
				segs.add(new StyledSegment(
					rawLine.substring(0, prefixEnd),
					docStart,
					docStart + prefixEnd,
					false, false, false, false, true, null, false
				));
			}
			parseInline(rawLine, prefixEnd, rawLine.length(), docStart, false, false, false, selStart, selEnd, segs);
			return new ParsedLine(lineIndex, docStart, docEnd, rawLine, BlockType.ORDERED_LIST, indent, prefixEnd, marker, activeLine, segs);
		}

		// Blockquote
		Matcher quote = BLOCKQUOTE_PATTERN.matcher(rawLine);
		if (quote.matches()) {
			int prefixEnd = quote.start(2);
			List<StyledSegment> segs = new ArrayList<>();
			if (activeLine) {
				segs.add(new StyledSegment(
					rawLine.substring(0, prefixEnd),
					docStart,
					docStart + prefixEnd,
					false, true, false, false, true, null, false
				));
			}
			parseInline(rawLine, prefixEnd, rawLine.length(), docStart, false, true, false, selStart, selEnd, segs);
			return new ParsedLine(lineIndex, docStart, docEnd, rawLine, BlockType.BLOCKQUOTE, 0, prefixEnd, "", activeLine, segs);
		}

		// Plain paragraph
		List<StyledSegment> segs = new ArrayList<>();
		parseInline(rawLine, 0, rawLine.length(), docStart, false, false, false, selStart, selEnd, segs);
		return new ParsedLine(lineIndex, docStart, docEnd, rawLine, BlockType.PARAGRAPH, 0, 0, "", activeLine, segs);
	}

	private static void parseInline(
		String line,
		int start,
		int end,
		int lineDocStart,
		boolean bold,
		boolean italic,
		boolean strike,
		int selStart,
		int selEnd,
		List<StyledSegment> out
	) {
		int i = start;
		int plainStart = start;

		while (i < end) {
			char c = line.charAt(i);

			// 1. Inline code (`...`)
			if (c == '`') {
				int close = line.indexOf('`', i + 1);
				if (close != -1 && close < end && close > i + 1) {
					flushPlain(line, plainStart, i, lineDocStart, bold, italic, strike, out);
					int outerDocStart = lineDocStart + i;
					int outerDocEnd = lineDocStart + close + 1;
					boolean active = spanTouchesSelection(outerDocStart, outerDocEnd, selStart, selEnd);
					if (active) {
						out.add(new StyledSegment("`", outerDocStart, outerDocStart + 1, bold, italic, strike, true, true, null, false));
					}
					out.add(new StyledSegment(
						line.substring(i + 1, close),
						lineDocStart + i + 1,
						lineDocStart + close,
						bold, italic, strike, true, false, null, false
					));
					if (active) {
						out.add(new StyledSegment("`", lineDocStart + close, outerDocEnd, bold, italic, strike, true, true, null, false));
					}
					i = close + 1;
					plainStart = i;
					continue;
				}
			}

			// 2. Minecraft @username mention
			if (c == '@' && isMentionBoundaryBefore(line, i)) {
				int nameStart = i + 1;
				int nameEnd = scanUsernameEnd(line, nameStart, end);
				int nameLen = nameEnd - nameStart;
				if (nameLen >= 3 && nameLen <= 16 && isMentionBoundaryAfter(line, nameEnd, end)) {
					flushPlain(line, plainStart, i, lineDocStart, bold, italic, strike, out);
					String username = line.substring(nameStart, nameEnd);
					int outerDocStart = lineDocStart + i;
					int outerDocEnd = lineDocStart + nameEnd;
					boolean active = spanTouchesSelection(outerDocStart, outerDocEnd, selStart, selEnd);
					if (active) {
						// Live Preview editing state: show muted @ + username inside mention pill
						out.add(new StyledSegment("@", outerDocStart, outerDocStart + 1, bold, italic, strike, false, true, username, true));
						out.add(new StyledSegment(username, outerDocStart + 1, outerDocEnd, bold, italic, strike, false, false, username, true));
					} else {
						// Rendered pill: face replaces @, followed by username
						out.add(new StyledSegment(username, outerDocStart, outerDocEnd, bold, italic, strike, false, false, username, false));
					}
					i = nameEnd;
					plainStart = i;
					continue;
				}
			}

			// 3. Bold + Italic (***text***)
			if (c == '*' && i + 2 < end && line.charAt(i + 1) == '*' && line.charAt(i + 2) == '*') {
				int close = findClosingDelimiter(line, "***", i + 3, end);
				if (close != -1 && close > i + 3) {
					flushPlain(line, plainStart, i, lineDocStart, bold, italic, strike, out);
					emitDelimitedSpan(line, i, close, 3, "***", lineDocStart, true, true, strike, selStart, selEnd, out);
					i = close + 3;
					plainStart = i;
					continue;
				}
			}

			// 4. Bold (**text** or __text__)
			if ((c == '*' && i + 1 < end && line.charAt(i + 1) == '*')
				|| (c == '_' && i + 1 < end && line.charAt(i + 1) == '_' && isUnderscoreOpenBoundary(line, i))) {
				String delim = c == '*' ? "**" : "__";
				int close = findClosingDelimiter(line, delim, i + 2, end);
				if (close != -1 && close > i + 2 && (c == '*' || isUnderscoreCloseBoundary(line, close + 2, end))) {
					flushPlain(line, plainStart, i, lineDocStart, bold, italic, strike, out);
					emitDelimitedSpan(line, i, close, 2, delim, lineDocStart, true, italic, strike, selStart, selEnd, out);
					i = close + 2;
					plainStart = i;
					continue;
				}
			}

			// 5. Strikethrough (~~text~~)
			if (c == '~' && i + 1 < end && line.charAt(i + 1) == '~') {
				int close = findClosingDelimiter(line, "~~", i + 2, end);
				if (close != -1 && close > i + 2) {
					flushPlain(line, plainStart, i, lineDocStart, bold, italic, strike, out);
					emitDelimitedSpan(line, i, close, 2, "~~", lineDocStart, bold, italic, true, selStart, selEnd, out);
					i = close + 2;
					plainStart = i;
					continue;
				}
			}

			// 6. Italic (*text* or _text_)
			if (c == '*' || (c == '_' && isUnderscoreOpenBoundary(line, i))) {
				String delim = String.valueOf(c);
				int close = findClosingSingleDelimiter(line, c, i + 1, end);
				if (close != -1 && close > i + 1 && (c == '*' || isUnderscoreCloseBoundary(line, close + 1, end))) {
					flushPlain(line, plainStart, i, lineDocStart, bold, italic, strike, out);
					emitDelimitedSpan(line, i, close, 1, delim, lineDocStart, bold, true, strike, selStart, selEnd, out);
					i = close + 1;
					plainStart = i;
					continue;
				}
			}

			i++;
		}

		flushPlain(line, plainStart, end, lineDocStart, bold, italic, strike, out);
	}

	private static void emitDelimitedSpan(
		String line,
		int openIdx,
		int closeIdx,
		int delimLen,
		String delim,
		int lineDocStart,
		boolean bold,
		boolean italic,
		boolean strike,
		int selStart,
		int selEnd,
		List<StyledSegment> out
	) {
		int outerDocStart = lineDocStart + openIdx;
		int outerDocEnd = lineDocStart + closeIdx + delimLen;
		boolean active = spanTouchesSelection(outerDocStart, outerDocEnd, selStart, selEnd);
		if (active) {
			out.add(new StyledSegment(delim, outerDocStart, outerDocStart + delimLen, bold, italic, strike, false, true, null, false));
		}
		parseInline(line, openIdx + delimLen, closeIdx, lineDocStart, bold, italic, strike, selStart, selEnd, out);
		if (active) {
			out.add(new StyledSegment(delim, lineDocStart + closeIdx, outerDocEnd, bold, italic, strike, false, true, null, false));
		}
	}

	private static void flushPlain(
		String line,
		int from,
		int to,
		int lineDocStart,
		boolean bold,
		boolean italic,
		boolean strike,
		List<StyledSegment> out
	) {
		if (to > from) {
			out.add(new StyledSegment(
				line.substring(from, to),
				lineDocStart + from,
				lineDocStart + to,
				bold, italic, strike, false, false, null, false
			));
		}
	}

	private static boolean spanTouchesSelection(int spanStart, int spanEnd, int selStart, int selEnd) {
		return selStart >= 0 && selEnd >= spanStart && selStart <= spanEnd;
	}

	private static int findClosingDelimiter(String line, String delim, int from, int end) {
		if (from >= end || Character.isWhitespace(line.charAt(from))) {
			return -1;
		}
		int idx = from;
		while (idx <= end - delim.length()) {
			int found = line.indexOf(delim, idx);
			if (found == -1 || found > end - delim.length()) {
				return -1;
			}
			if (found > from && !Character.isWhitespace(line.charAt(found - 1))) {
				return found;
			}
			idx = found + 1;
		}
		return -1;
	}

	private static int findClosingSingleDelimiter(String line, char delim, int from, int end) {
		if (from >= end || Character.isWhitespace(line.charAt(from)) || line.charAt(from) == delim) {
			return -1;
		}
		for (int i = from; i < end; i++) {
			if (line.charAt(i) == delim) {
				// Avoid matching inside a double delimiter
				boolean prevSame = i > from && line.charAt(i - 1) == delim;
				boolean nextSame = i + 1 < end && line.charAt(i + 1) == delim;
				if (!prevSame && !nextSame && !Character.isWhitespace(line.charAt(i - 1))) {
					return i;
				}
			}
		}
		return -1;
	}

	private static boolean isUnderscoreOpenBoundary(String line, int index) {
		if (index == 0) {
			return true;
		}
		char prev = line.charAt(index - 1);
		return !Character.isLetterOrDigit(prev) && prev != '_';
	}

	private static boolean isUnderscoreCloseBoundary(String line, int afterIndex, int end) {
		if (afterIndex >= end) {
			return true;
		}
		char next = line.charAt(afterIndex);
		return !Character.isLetterOrDigit(next) && next != '_';
	}

	private static boolean isMentionBoundaryBefore(String line, int atIndex) {
		if (atIndex == 0) {
			return true;
		}
		char prev = line.charAt(atIndex - 1);
		return !isUsernameChar(prev) && prev != '@';
	}

	private static boolean isMentionBoundaryAfter(String line, int afterIndex, int end) {
		if (afterIndex >= end) {
			return true;
		}
		char next = line.charAt(afterIndex);
		return !isUsernameChar(next);
	}

	private static int scanUsernameEnd(String line, int start, int end) {
		int i = start;
		while (i < end && isUsernameChar(line.charAt(i))) {
			i++;
		}
		return i;
	}

	public static boolean isUsernameChar(char c) {
		return (c >= 'a' && c <= 'z')
			|| (c >= 'A' && c <= 'Z')
			|| (c >= '0' && c <= '9')
			|| c == '_';
	}

	private static int computeIndentLevel(String whitespace) {
		int spaces = 0;
		for (int i = 0; i < whitespace.length(); i++) {
			spaces += (whitespace.charAt(i) == '\t') ? 2 : 1;
		}
		return Math.min(6, spaces / 2);
	}
}
