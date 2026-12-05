package com.lightningnotes.editor;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java text editor document model supporting caret, selection, word navigation,
 * undo/redo history, Markdown list auto-continuation, indent/outdent, wrap formatting,
 * and direct checkbox toggling.
 */
public class EditorDocument {
	private static final int MAX_UNDO_HISTORY = 200;
	private static final long TYPING_COALESCE_MS = 450L;

	private static final Pattern CHECKBOX_LINE = Pattern.compile("^([ \\t]*)([-*])\\s+\\[([ xX])]\\s(.*)$");
	private static final Pattern BULLET_LINE = Pattern.compile("^([ \\t]*)([-*])\\s+(.*)$");
	private static final Pattern ORDERED_LINE = Pattern.compile("^([ \\t]*)(\\d+)\\.\\s+(.*)$");
	private static final Pattern BLOCKQUOTE_LINE = Pattern.compile("^([ \\t]*>\\s?)(.*)$");

	private record Snapshot(String text, int caret, int anchor) {
	}

	private String text = "";
	private int caret = 0;
	private int anchor = 0;
	private long version = 0L;

	private final Deque<Snapshot> undoStack = new ArrayDeque<>();
	private final Deque<Snapshot> redoStack = new ArrayDeque<>();
	private long lastTypingEditTime = 0L;
	private boolean lastEditWasTyping = false;

	public EditorDocument() {
	}

	public EditorDocument(String initialText) {
		setTextAndReset(initialText);
	}

	public void setTextAndReset(String newText) {
		this.text = normalize(newText);
		this.caret = 0;
		this.anchor = 0;
		this.undoStack.clear();
		this.redoStack.clear();
		this.lastEditWasTyping = false;
		this.version++;
	}

	public void placeCaretAtTop() {
		this.caret = 0;
		this.anchor = 0;
	}

	public String getText() {
		return text;
	}

	public int getCaret() {
		return caret;
	}

	public int getAnchor() {
		return anchor;
	}

	public boolean hasSelection() {
		return caret != anchor;
	}

	public int getSelectionStart() {
		return Math.min(caret, anchor);
	}

	public int getSelectionEnd() {
		return Math.max(caret, anchor);
	}

	public String getSelectedText() {
		if (!hasSelection()) {
			return "";
		}
		return text.substring(getSelectionStart(), getSelectionEnd());
	}

	public long getVersion() {
		return version;
	}

	public void setCaret(int offset, boolean keepSelection) {
		int clamped = clamp(offset);
		this.caret = clamped;
		if (!keepSelection) {
			this.anchor = clamped;
		}
	}

	public void selectAll() {
		this.anchor = 0;
		this.caret = this.text.length();
	}

	public void selectWordAt(int offset) {
		int pos = clamp(offset);
		if (text.isEmpty()) {
			caret = 0;
			anchor = 0;
			return;
		}
		if (pos == text.length() && pos > 0) {
			pos--;
		}
		int start = pos;
		int end = pos;
		if (isWordChar(text.charAt(pos))) {
			while (start > 0 && isWordChar(text.charAt(start - 1))) {
				start--;
			}
			while (end < text.length() && isWordChar(text.charAt(end))) {
				end++;
			}
		} else {
			end = Math.min(text.length(), pos + 1);
		}
		this.anchor = start;
		this.caret = end;
	}

	public void selectLineAt(int offset) {
		int pos = clamp(offset);
		int lineStart = findLineStart(pos);
		int lineEnd = findLineEnd(pos);
		this.anchor = lineStart;
		this.caret = lineEnd;
	}

	public void moveLeft(boolean select, boolean byWord) {
		if (!select && hasSelection()) {
			int target = getSelectionStart();
			caret = target;
			anchor = target;
			return;
		}
		int next = byWord ? findPrevWordBoundary(caret) : Math.max(0, caret - 1);
		setCaret(next, select);
	}

	public void moveRight(boolean select, boolean byWord) {
		if (!select && hasSelection()) {
			int target = getSelectionEnd();
			caret = target;
			anchor = target;
			return;
		}
		int next = byWord ? findNextWordBoundary(caret) : Math.min(text.length(), caret + 1);
		setCaret(next, select);
	}

	public void moveLineStart(boolean select) {
		setCaret(findLineStart(caret), select);
	}

	public void moveLineEnd(boolean select) {
		setCaret(findLineEnd(caret), select);
	}

	public void moveDocStart(boolean select) {
		setCaret(0, select);
	}

	public void moveDocEnd(boolean select) {
		setCaret(text.length(), select);
	}

	public void insertText(String input) {
		String normalized = normalize(input);
		if (normalized.isEmpty()) {
			return;
		}
		boolean singleCharTyping = !hasSelection() && normalized.length() == 1 && !normalized.equals("\n") && !normalized.equals(" ");
		pushUndoIfNeeded(singleCharTyping);

		int start = getSelectionStart();
		int end = getSelectionEnd();
		this.text = this.text.substring(0, start) + normalized + this.text.substring(end);
		this.caret = start + normalized.length();
		this.anchor = this.caret;
		this.version++;
	}

	public String cutSelection() {
		if (!hasSelection()) {
			return "";
		}
		String selected = getSelectedText();
		pushUndoForce();
		deleteRange(getSelectionStart(), getSelectionEnd());
		return selected;
	}

	public void backspace(boolean byWord) {
		if (hasSelection()) {
			pushUndoForce();
			deleteRange(getSelectionStart(), getSelectionEnd());
			return;
		}
		if (caret == 0) {
			return;
		}
		int from = byWord ? findPrevWordBoundary(caret) : caret - 1;
		pushUndoIfNeeded(!byWord);
		deleteRange(from, caret);
	}

	public void deleteForward(boolean byWord) {
		if (hasSelection()) {
			pushUndoForce();
			deleteRange(getSelectionStart(), getSelectionEnd());
			return;
		}
		if (caret >= text.length()) {
			return;
		}
		int to = byWord ? findNextWordBoundary(caret) : caret + 1;
		pushUndoForce();
		deleteRange(caret, to);
	}

	/**
	 * Handles Enter with Obsidian-style auto-continuation for bullet lists, ordered lists,
	 * checkboxes, and blockquotes (exiting the list if the current item is empty).
	 */
	public void insertNewlineWithAutoContinue() {
		pushUndoForce();
		if (hasSelection()) {
			deleteRange(getSelectionStart(), getSelectionEnd());
		}

		int lineStart = findLineStart(caret);
		int lineEnd = findLineEnd(caret);
		String currentLine = text.substring(lineStart, lineEnd);
		String beforeCaret = text.substring(lineStart, caret);

		// Check checkbox
		Matcher checkbox = CHECKBOX_LINE.matcher(currentLine);
		if (checkbox.matches() && caret >= lineStart + checkbox.start(4)) {
			String indent = checkbox.group(1);
			String bullet = checkbox.group(2);
			String content = checkbox.group(4);
			if (content.isEmpty() && caret == lineEnd) {
				replaceRange(lineStart, lineEnd, "");
				return;
			}
			insertRaw("\n" + indent + bullet + " [ ] ");
			return;
		}

		// Check bullet list
		Matcher bullet = BULLET_LINE.matcher(currentLine);
		if (bullet.matches() && caret >= lineStart + bullet.start(3)) {
			String indent = bullet.group(1);
			String marker = bullet.group(2);
			String content = bullet.group(3);
			if (content.isEmpty() && caret == lineEnd) {
				replaceRange(lineStart, lineEnd, "");
				return;
			}
			insertRaw("\n" + indent + marker + " ");
			return;
		}

		// Check ordered list
		Matcher ordered = ORDERED_LINE.matcher(currentLine);
		if (ordered.matches() && caret >= lineStart + ordered.start(3)) {
			String indent = ordered.group(1);
			String numberStr = ordered.group(2);
			String content = ordered.group(3);
			if (content.isEmpty() && caret == lineEnd) {
				replaceRange(lineStart, lineEnd, "");
				return;
			}
			long nextNum = 2;
			try {
				nextNum = Long.parseLong(numberStr) + 1;
			} catch (NumberFormatException ignored) {
			}
			insertRaw("\n" + indent + nextNum + ". ");
			return;
		}

		// Check blockquote
		Matcher quote = BLOCKQUOTE_LINE.matcher(currentLine);
		if (quote.matches() && caret >= lineStart + quote.start(2)) {
			String prefix = quote.group(1);
			String content = quote.group(2);
			if (content.isEmpty() && caret == lineEnd) {
				replaceRange(lineStart, lineEnd, "");
				return;
			}
			String nextPrefix = prefix.endsWith(" ") ? prefix : prefix + " ";
			insertRaw("\n" + nextPrefix);
			return;
		}

		// Preserve simple leading indentation if caret is after non-empty indent
		int indentEnd = 0;
		while (indentEnd < beforeCaret.length() && (beforeCaret.charAt(indentEnd) == ' ' || beforeCaret.charAt(indentEnd) == '\t')) {
			indentEnd++;
		}
		if (indentEnd > 0 && indentEnd < beforeCaret.length()) {
			insertRaw("\n" + beforeCaret.substring(0, indentEnd));
		} else {
			insertRaw("\n");
		}
	}

	/**
	 * Indents or outdents the active line (or all lines covered by the selection) by 2 spaces.
	 */
	public void indent(boolean outdent) {
		pushUndoForce();
		int selStart = getSelectionStart();
		int selEnd = getSelectionEnd();
		int firstLineStart = findLineStart(selStart);
		int lastLineEnd = findLineEnd(selEnd);

		String block = text.substring(firstLineStart, lastLineEnd);
		String[] lines = block.split("\n", -1);

		StringBuilder rebuilt = new StringBuilder();
		int newCaret = caret;
		int newAnchor = anchor;
		int runningOldPos = firstLineStart;
		int runningDelta = 0;

		for (int i = 0; i < lines.length; i++) {
			String line = lines[i];
			int delta = 0;
			String updatedLine;
			if (!outdent) {
				updatedLine = "  " + line;
				delta = 2;
			} else {
				if (line.startsWith("  ")) {
					updatedLine = line.substring(2);
					delta = -2;
				} else if (line.startsWith("\t") || line.startsWith(" ")) {
					updatedLine = line.substring(1);
					delta = -1;
				} else {
					updatedLine = line;
				}
			}

			int lineStartOld = runningOldPos;
			int lineEndOld = lineStartOld + line.length();

			if (caret >= lineStartOld && caret <= lineEndOld) {
				int col = caret - lineStartOld;
				int newCol = Math.max(0, col + delta);
				newCaret = lineStartOld + runningDelta + newCol;
			}
			if (anchor >= lineStartOld && anchor <= lineEndOld) {
				int col = anchor - lineStartOld;
				int newCol = Math.max(0, col + delta);
				newAnchor = lineStartOld + runningDelta + newCol;
			}

			if (i > 0) {
				rebuilt.append('\n');
			}
			rebuilt.append(updatedLine);
			runningOldPos = lineEndOld + 1;
			runningDelta += delta;
		}

		this.text = text.substring(0, firstLineStart) + rebuilt + text.substring(lastLineEnd);
		this.caret = clamp(newCaret);
		this.anchor = clamp(newAnchor);
		this.version++;
	}

	/**
	 * Toggles Markdown inline wrapper delimiters around the selection (e.g. ** for bold, * for italic).
	 */
	public void toggleWrap(String delimiter) {
		pushUndoForce();
		int len = delimiter.length();
		if (!hasSelection()) {
			insertRaw(delimiter + delimiter);
			caret -= len;
			anchor = caret;
			return;
		}

		int start = getSelectionStart();
		int end = getSelectionEnd();
		String selected = text.substring(start, end);

		// Case 1: selection already surrounded immediately outside by delimiter
		if (start >= len && end + len <= text.length()
			&& text.startsWith(delimiter, start - len)
			&& text.startsWith(delimiter, end)) {
			this.text = text.substring(0, start - len) + selected + text.substring(end + len);
			this.anchor = start - len;
			this.caret = end - len;
			this.version++;
			return;
		}

		// Case 2: selection itself begins and ends with delimiter
		if (selected.length() >= len * 2 && selected.startsWith(delimiter) && selected.endsWith(delimiter)) {
			String inner = selected.substring(len, selected.length() - len);
			this.text = text.substring(0, start) + inner + text.substring(end);
			this.anchor = start;
			this.caret = start + inner.length();
			this.version++;
			return;
		}

		// Wrap selection
		this.text = text.substring(0, start) + delimiter + selected + delimiter + text.substring(end);
		this.anchor = start + len;
		this.caret = end + len;
		this.version++;
	}

	/**
	 * Toggles a Markdown checkbox (- [ ] <-> - [x]) on the given 0-based line index.
	 */
	public boolean toggleCheckboxAtLine(int lineIndex) {
		int pos = 0;
		int currentLine = 0;
		while (currentLine < lineIndex) {
			int nl = text.indexOf('\n', pos);
			if (nl == -1) {
				return false;
			}
			pos = nl + 1;
			currentLine++;
		}
		int lineEnd = text.indexOf('\n', pos);
		if (lineEnd == -1) {
			lineEnd = text.length();
		}
		String line = text.substring(pos, lineEnd);
		Matcher m = CHECKBOX_LINE.matcher(line);
		if (!m.matches()) {
			return false;
		}
		int markOffset = pos + m.start(3);
		char current = text.charAt(markOffset);
		char replacement = (current == ' ') ? 'x' : ' ';
		pushUndoForce();
		this.text = text.substring(0, markOffset) + replacement + text.substring(markOffset + 1);
		this.version++;
		return true;
	}

	public boolean undo() {
		if (undoStack.isEmpty()) {
			return false;
		}
		redoStack.push(new Snapshot(text, caret, anchor));
		Snapshot prev = undoStack.pop();
		this.text = prev.text;
		this.caret = clamp(prev.caret);
		this.anchor = clamp(prev.anchor);
		this.lastEditWasTyping = false;
		this.version++;
		return true;
	}

	public boolean redo() {
		if (redoStack.isEmpty()) {
			return false;
		}
		undoStack.push(new Snapshot(text, caret, anchor));
		Snapshot next = redoStack.pop();
		this.text = next.text;
		this.caret = clamp(next.caret);
		this.anchor = clamp(next.anchor);
		this.lastEditWasTyping = false;
		this.version++;
		return true;
	}

	private void pushUndoIfNeeded(boolean isTyping) {
		long now = System.currentTimeMillis();
		if (isTyping && lastEditWasTyping && (now - lastTypingEditTime) <= TYPING_COALESCE_MS && !undoStack.isEmpty()) {
			lastTypingEditTime = now;
			redoStack.clear();
			return;
		}
		pushSnapshot();
		lastEditWasTyping = isTyping;
		lastTypingEditTime = now;
	}

	private void pushUndoForce() {
		pushSnapshot();
		lastEditWasTyping = false;
	}

	private void pushSnapshot() {
		undoStack.push(new Snapshot(text, caret, anchor));
		while (undoStack.size() > MAX_UNDO_HISTORY) {
			undoStack.removeLast();
		}
		redoStack.clear();
	}

	private void deleteRange(int from, int to) {
		if (to <= from) {
			return;
		}
		this.text = text.substring(0, from) + text.substring(to);
		this.caret = from;
		this.anchor = from;
		this.version++;
	}

	private void replaceRange(int from, int to, String replacement) {
		this.text = text.substring(0, from) + replacement + text.substring(to);
		this.caret = from + replacement.length();
		this.anchor = this.caret;
		this.version++;
	}

	private void insertRaw(String insertion) {
		this.text = text.substring(0, caret) + insertion + text.substring(caret);
		this.caret += insertion.length();
		this.anchor = this.caret;
		this.version++;
	}

	public int findLineStart(int offset) {
		int clamped = clamp(offset);
		int nl = text.lastIndexOf('\n', clamped - 1);
		return nl == -1 ? 0 : nl + 1;
	}

	public int findLineEnd(int offset) {
		int clamped = clamp(offset);
		int nl = text.indexOf('\n', clamped);
		return nl == -1 ? text.length() : nl;
	}

	private int findPrevWordBoundary(int from) {
		int pos = clamp(from);
		if (pos == 0) {
			return 0;
		}
		pos--;
		while (pos > 0 && Character.isWhitespace(text.charAt(pos)) && text.charAt(pos) != '\n') {
			pos--;
		}
		if (pos > 0 && isWordChar(text.charAt(pos))) {
			while (pos > 0 && isWordChar(text.charAt(pos - 1))) {
				pos--;
			}
		}
		return pos;
	}

	private int findNextWordBoundary(int from) {
		int pos = clamp(from);
		int len = text.length();
		if (pos >= len) {
			return len;
		}
		if (isWordChar(text.charAt(pos))) {
			while (pos < len && isWordChar(text.charAt(pos))) {
				pos++;
			}
		} else {
			pos++;
		}
		while (pos < len && Character.isWhitespace(text.charAt(pos)) && text.charAt(pos) != '\n') {
			pos++;
		}
		return pos;
	}

	private static boolean isWordChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_';
	}

	private int clamp(int offset) {
		return Math.clamp(offset, 0, text.length());
	}

	private static String normalize(String s) {
		if (s == null || s.isEmpty()) {
			return "";
		}
		return s.replace("\r\n", "\n").replace('\r', '\n');
	}
}
