package com.lightningnotes;

import com.lightningnotes.config.LightningNotesConfig;
import com.lightningnotes.editor.EditorDocument;
import com.lightningnotes.markdown.MarkdownModel.BlockType;
import com.lightningnotes.markdown.MarkdownModel.ParsedDocument;
import com.lightningnotes.markdown.MarkdownModel.ParsedLine;
import com.lightningnotes.markdown.MarkdownModel.StyledSegment;
import com.lightningnotes.markdown.MarkdownParser;
import com.lightningnotes.storage.NoteStorage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Self-contained verification tests for Markdown Live Preview, EditorDocument, Config, and NoteStorage.
 */
public final class LightningNotesCoreTest {
	public static void main(String[] args) throws Exception {
		testHeadingsAndLivePreview();
		testInlineFormattingAndSpanReveal();
		testMinecraftMentions();
		testListsCheckboxesAndCodeBlocks();
		testEditorDocumentEditingAndShortcuts();
		testConfigAndNoteStorage();
		System.out.println("ALL LIGHTNINGNOTES CORE TESTS PASSED!");
	}

	private static void testHeadingsAndLivePreview() {
		String md = "# Heading One\n## Heading Two\n### Heading Three";
		// Rendered mode (no cursor)
		ParsedDocument rendered = MarkdownParser.parse(md, -1, -1);
		assertEq(3, rendered.lines().size(), "3 heading lines");
		assertEq(BlockType.HEADING_1, rendered.lines().get(0).blockType(), "H1");
		assertEq(BlockType.HEADING_2, rendered.lines().get(1).blockType(), "H2");
		assertEq(BlockType.HEADING_3, rendered.lines().get(2).blockType(), "H3");
		assertEq("Heading One", joinedText(rendered.lines().get(0)), "H1 hides # when inactive");
		assertTrue(rendered.lines().get(0).segments().get(0).bold(), "H1 text is bold");

		// Cursor on line 0 reveals muted "# " while keeping bold styling
		ParsedDocument active = MarkdownParser.parse(md, 4, 4);
		ParsedLine line0 = active.lines().get(0);
		assertTrue(line0.activeLine(), "line 0 active");
		assertTrue(!active.lines().get(1).activeLine(), "line 1 inactive");
		assertEq("# Heading One", joinedText(line0), "H1 reveals # when active");
		assertTrue(line0.segments().get(0).syntaxMarker(), "prefix marked as syntaxMarker");
		assertTrue(line0.segments().get(0).bold(), "prefix keeps bold");
	}

	private static void testInlineFormattingAndSpanReveal() {
		String md = "Hello **bold** and *italic* and ***both*** and ~~gone~~ and `code` and foo_bar_baz";
		// Cursor at start of line: line active, but inline spans are NOT touched
		ParsedDocument cursorAtStart = MarkdownParser.parse(md, 0, 0);
		String visibleAtStart = joinedText(cursorAtStart.lines().get(0));
		assertEq("Hello bold and italic and both and gone and code and foo_bar_baz", visibleAtStart, "inline markers hidden when cursor outside spans");

		// Cursor inside **bold** (index 9 is inside "bold")
		ParsedDocument cursorInBold = MarkdownParser.parse(md, 9, 9);
		String visibleInBold = joinedText(cursorInBold.lines().get(0));
		assertEq("Hello **bold** and italic and both and gone and code and foo_bar_baz", visibleInBold, "only touched bold span reveals **");

		// Cursor inside `code`
		int codeIdx = md.indexOf("code") + 1;
		ParsedDocument cursorInCode = MarkdownParser.parse(md, codeIdx, codeIdx);
		String visibleInCode = joinedText(cursorInCode.lines().get(0));
		assertEq("Hello bold and italic and both and gone and `code` and foo_bar_baz", visibleInCode, "only touched inline code reveals backticks");
	}

	private static void testMinecraftMentions() {
		String md = "Meet @Notch and (@Player_123), ignore email@example.com and `@InsideCode` and @ab";
		// Rendered mode (cursor outside mentions)
		ParsedDocument rendered = MarkdownParser.parse(md, -1, -1);
		List<StyledSegment> segs = rendered.lines().get(0).segments();

		List<StyledSegment> mentions = segs.stream().filter(StyledSegment::isMentionPill).toList();
		assertEq(2, mentions.size(), "exactly 2 valid mentions");
		assertEq("Notch", mentions.get(0).mentionUsername(), "first mention Notch");
		assertEq("Notch", mentions.get(0).text(), "rendered mention replaces @ with face");
		assertEq("Player_123", mentions.get(1).mentionUsername(), "second mention Player_123");

		// Verify email and @ab and `@InsideCode` were NOT parsed as mentions
		assertTrue(joinedText(rendered.lines().get(0)).contains("email@example.com"), "email untouched");
		assertTrue(joinedText(rendered.lines().get(0)).contains("@InsideCode"), "inline code mention untouched");
		assertTrue(joinedText(rendered.lines().get(0)).contains("@ab"), "too-short username untouched");

		// Cursor touching @Notch reveals raw @ + Notch in editing state
		int notchIdx = md.indexOf("@Notch") + 2;
		ParsedDocument editing = MarkdownParser.parse(md, notchIdx, notchIdx);
		List<StyledSegment> editSegs = editing.lines().get(0).segments();
		boolean foundAt = editSegs.stream().anyMatch(s -> s.mentionEditing() && s.syntaxMarker() && s.text().equals("@"));
		boolean foundName = editSegs.stream().anyMatch(s -> s.mentionEditing() && !s.syntaxMarker() && s.text().equals("Notch"));
		assertTrue(foundAt && foundName, "editing mention shows muted @ and editable username");
		// Second mention (@Player_123) should still be a rendered pill!
		assertTrue(editSegs.stream().anyMatch(s -> s.isMentionPill() && "Player_123".equals(s.mentionUsername())), "untouched mention stays pill");
	}

	private static void testListsCheckboxesAndCodeBlocks() {
		String md = "- [ ] Todo 1\n- [x] Done 2\n- Bullet\n1. First\n> Quote\n---\n```java\n@Notch **raw**\n```";
		ParsedDocument doc = MarkdownParser.parse(md, -1, -1);
		assertEq(BlockType.CHECKBOX_UNCHECKED, doc.lines().get(0).blockType(), "unchecked checkbox");
		assertEq(BlockType.CHECKBOX_CHECKED, doc.lines().get(1).blockType(), "checked checkbox");
		assertTrue(doc.lines().get(1).segments().get(0).strikethrough(), "checked item is strikethrough");
		assertEq(BlockType.BULLET_LIST, doc.lines().get(2).blockType(), "bullet");
		assertEq(BlockType.ORDERED_LIST, doc.lines().get(3).blockType(), "ordered");
		assertEq("1.", doc.lines().get(3).listMarker(), "ordered marker");
		assertEq(BlockType.BLOCKQUOTE, doc.lines().get(4).blockType(), "blockquote");
		assertEq(BlockType.HORIZONTAL_RULE, doc.lines().get(5).blockType(), "horizontal rule");
		assertEq(BlockType.CODE_FENCE_START, doc.lines().get(6).blockType(), "code fence start");
		assertEq(BlockType.CODE_BLOCK_LINE, doc.lines().get(7).blockType(), "code block line");
		assertEq("@Notch **raw**", joinedText(doc.lines().get(7)), "code block preserves raw text without mention/bold parsing");
		assertEq(BlockType.CODE_FENCE_END, doc.lines().get(8).blockType(), "code fence end");
	}

	private static void testEditorDocumentEditingAndShortcuts() {
		EditorDocument doc = new EditorDocument("- [ ] Task 1");
		doc.moveLineEnd(false);
		doc.insertNewlineWithAutoContinue();
		assertEq("- [ ] Task 1\n- [ ] ", doc.getText(), "auto-continue checkbox");

		// Enter on empty checkbox clears it
		doc.insertNewlineWithAutoContinue();
		assertEq("- [ ] Task 1\n", doc.getText(), "empty checkbox cleared on Enter");

		// Undo restores empty checkbox
		assertTrue(doc.undo(), "undo works");
		assertEq("- [ ] Task 1\n- [ ] ", doc.getText(), "undo restores");
		assertTrue(doc.redo(), "redo works");
		assertEq("- [ ] Task 1\n", doc.getText(), "redo restores");

		// Toggle checkbox on line 0
		assertTrue(doc.toggleCheckboxAtLine(0), "toggle checkbox");
		assertEq("- [x] Task 1\n", doc.getText(), "checkbox checked");
		assertTrue(doc.toggleCheckboxAtLine(0), "toggle checkbox back");
		assertEq("- [ ] Task 1\n", doc.getText(), "checkbox unchecked");

		// Ordered list increment
		doc.setTextAndReset("1. Alpha");
		doc.moveLineEnd(false);
		doc.insertNewlineWithAutoContinue();
		assertEq("1. Alpha\n2. ", doc.getText(), "ordered list increments");

		// Indent and outdent
		doc.indent(false);
		assertEq("1. Alpha\n  2. ", doc.getText(), "indent adds 2 spaces");
		doc.indent(true);
		assertEq("1. Alpha\n2. ", doc.getText(), "outdent removes 2 spaces");

		// Bold / italic toggle wrap
		doc.setTextAndReset("hello world");
		doc.setCaret(6, false);
		doc.setCaret(11, true);
		doc.toggleWrap("**");
		assertEq("hello **world**", doc.getText(), "wrap bold");
		assertEq("world", doc.getSelectedText(), "selection stays on inner text");
		doc.toggleWrap("**");
		assertEq("hello world", doc.getText(), "unwrap bold");
	}

	private static void testConfigAndNoteStorage() throws Exception {
		Path tempDir = Files.createTempDirectory("lightningnotes-test");
		try {
			LightningNotesConfig cfg = new LightningNotesConfig();
			cfg.setPanelSide(LightningNotesConfig.PanelSide.LEFT);
			cfg.setPanelWidth(9999); // should clamp
			cfg.setAutoCloseOnDamage(false);
			cfg.setReducedMotion(true);
			cfg.save(tempDir);

			LightningNotesConfig loaded = LightningNotesConfig.load(tempDir);
			assertEq(LightningNotesConfig.PanelSide.LEFT, loaded.getPanelSide(), "panel side persisted");
			assertEq(LightningNotesConfig.MAX_PANEL_WIDTH, loaded.getPanelWidth(), "width clamped");
			assertTrue(!loaded.isAutoCloseOnDamage(), "autoClose persisted");
			assertTrue(loaded.isReducedMotion(), "reducedMotion persisted");

			NoteStorage storage = new NoteStorage();
			Path notePath = loaded.resolveNotePath(tempDir);
			storage.save(notePath, "# Hello\r\n- [ ] Test");
			assertTrue(!storage.hasExternalChanges(notePath), "own save is not external change");

			// Simulate external edit
			Files.writeString(notePath, "# Updated Externally\nNew line");
			assertTrue(storage.hasExternalChanges(notePath), "detects external change");
			String reloaded = storage.reloadIfChanged(notePath);
			assertEq("# Updated Externally\nNew line", reloaded, "reloads external content");
		} finally {
			deleteRecursively(tempDir);
		}
	}

	private static void deleteRecursively(Path dir) throws Exception {
		if (!Files.exists(dir)) {
			return;
		}
		try (var stream = Files.walk(dir)) {
			stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
				try {
					Files.deleteIfExists(p);
				} catch (Exception ignored) {
				}
			});
		}
	}

	private static String joinedText(ParsedLine line) {
		StringBuilder sb = new StringBuilder();
		for (StyledSegment seg : line.segments()) {
			sb.append(seg.text());
		}
		return sb.toString();
	}

	private static void assertTrue(boolean cond, String message) {
		if (!cond) {
			throw new AssertionError("Assertion failed: " + message);
		}
	}

	private static void assertEq(Object expected, Object actual, String message) {
		if (!java.util.Objects.equals(expected, actual)) {
			throw new AssertionError(message + " — expected: <" + expected + "> but was: <" + actual + ">");
		}
	}
}
