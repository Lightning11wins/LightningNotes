package com.lightningnotes;

import com.lightningnotes.cache.LookupCooldownTracker;
import com.lightningnotes.cache.SoftEvictingCache;
import com.lightningnotes.config.LightningNotesConfig;
import com.lightningnotes.editor.EditorDocument;
import com.lightningnotes.markdown.MarkdownModel.BlockType;
import com.lightningnotes.markdown.MarkdownModel.ParsedDocument;
import com.lightningnotes.markdown.MarkdownModel.ParsedLine;
import com.lightningnotes.markdown.MarkdownModel.StyledSegment;
import com.lightningnotes.markdown.MarkdownParser;
import com.lightningnotes.storage.NoteStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LightningNotesCoreTest {
	@Test
	void headingsAndLivePreviewReveal() {
		String md = "# Heading One\n## Heading Two\n### Heading Three";
		ParsedDocument rendered = MarkdownParser.parse(md, -1, -1);
		assertEquals(3, rendered.lines().size());
		assertEquals(BlockType.HEADING_1, rendered.lines().get(0).blockType());
		assertEquals(BlockType.HEADING_2, rendered.lines().get(1).blockType());
		assertEquals(BlockType.HEADING_3, rendered.lines().get(2).blockType());
		assertEquals("Heading One", joinedText(rendered.lines().get(0)));
		assertTrue(rendered.lines().get(0).segments().get(0).bold());

		// Cursor on line 0 reveals muted "# " while keeping bold styling
		ParsedDocument active = MarkdownParser.parse(md, 4, 4);
		ParsedLine line0 = active.lines().get(0);
		assertTrue(line0.activeLine());
		assertFalse(active.lines().get(1).activeLine());
		assertEquals("# Heading One", joinedText(line0));
		assertTrue(line0.segments().get(0).syntaxMarker());
		assertTrue(line0.segments().get(0).bold());
	}

	@Test
	void inlineFormattingAndPerSpanReveal() {
		String md = "Hello **bold** and *italic* and ***both*** and ~~gone~~ and `code` and foo_bar_baz";
		ParsedDocument cursorAtStart = MarkdownParser.parse(md, 0, 0);
		assertEquals(
			"Hello bold and italic and both and gone and code and foo_bar_baz",
			joinedText(cursorAtStart.lines().get(0))
		);

		// Cursor inside **bold** reveals only that span's markers
		ParsedDocument cursorInBold = MarkdownParser.parse(md, 9, 9);
		assertEquals(
			"Hello **bold** and italic and both and gone and code and foo_bar_baz",
			joinedText(cursorInBold.lines().get(0))
		);

		// Cursor inside `code` reveals only backticks
		int codeIdx = md.indexOf("code") + 1;
		ParsedDocument cursorInCode = MarkdownParser.parse(md, codeIdx, codeIdx);
		assertEquals(
			"Hello bold and italic and both and gone and `code` and foo_bar_baz",
			joinedText(cursorInCode.lines().get(0))
		);
	}

	@Test
	void minecraftMentionsRenderedAndEditable() {
		String md = "Meet @Notch and (@Player_123), ignore email@example.com and `@InsideCode` and @ab";
		ParsedDocument rendered = MarkdownParser.parse(md, -1, -1);
		List<StyledSegment> segs = rendered.lines().get(0).segments();

		List<StyledSegment> mentions = segs.stream().filter(StyledSegment::isMentionPill).toList();
		assertEquals(2, mentions.size());
		assertEquals("Notch", mentions.get(0).mentionUsername());
		assertEquals("Notch", mentions.get(0).text());
		assertEquals("Player_123", mentions.get(1).mentionUsername());

		String visible = joinedText(rendered.lines().get(0));
		assertTrue(visible.contains("email@example.com"));
		assertTrue(visible.contains("@InsideCode"));
		assertTrue(visible.contains("@ab"));

		// Cursor touching @Notch reveals muted @ + editable username, while @Player_123 stays a pill
		int notchIdx = md.indexOf("@Notch") + 2;
		ParsedDocument editing = MarkdownParser.parse(md, notchIdx, notchIdx);
		List<StyledSegment> editSegs = editing.lines().get(0).segments();
		assertTrue(editSegs.stream().anyMatch(s -> s.mentionEditing() && s.syntaxMarker() && s.text().equals("@")));
		assertTrue(editSegs.stream().anyMatch(s -> s.mentionEditing() && !s.syntaxMarker() && s.text().equals("Notch")));
		assertTrue(editSegs.stream().anyMatch(s -> s.isMentionPill() && "Player_123".equals(s.mentionUsername())));
	}

	@Test
	void listsCheckboxesBlockquotesRulesAndCodeBlocks() {
		String md = "- [ ] Todo 1\n- [x] Done 2\n- Bullet\n1. First\n> Quote\n---\n```java\n@Notch **raw**\n```";
		ParsedDocument doc = MarkdownParser.parse(md, -1, -1);
		assertEquals(BlockType.CHECKBOX_UNCHECKED, doc.lines().get(0).blockType());
		assertEquals(BlockType.CHECKBOX_CHECKED, doc.lines().get(1).blockType());
		assertTrue(doc.lines().get(1).segments().get(0).strikethrough());
		assertEquals(BlockType.BULLET_LIST, doc.lines().get(2).blockType());
		assertEquals(BlockType.ORDERED_LIST, doc.lines().get(3).blockType());
		assertEquals("1.", doc.lines().get(3).listMarker());
		assertEquals(BlockType.BLOCKQUOTE, doc.lines().get(4).blockType());
		assertEquals(BlockType.HORIZONTAL_RULE, doc.lines().get(5).blockType());
		assertEquals(BlockType.CODE_FENCE_START, doc.lines().get(6).blockType());
		assertEquals(BlockType.CODE_BLOCK_LINE, doc.lines().get(7).blockType());
		assertEquals("@Notch **raw**", joinedText(doc.lines().get(7)));
		assertEquals(BlockType.CODE_FENCE_END, doc.lines().get(8).blockType());
	}

	@Test
	void editorDocumentEditingAutoContinueAndShortcuts() {
		EditorDocument doc = new EditorDocument("- [ ] Task 1");
		doc.moveLineEnd(false);
		doc.insertNewlineWithAutoContinue();
		assertEquals("- [ ] Task 1\n- [ ] ", doc.getText());

		// Enter on empty checkbox exits list
		doc.insertNewlineWithAutoContinue();
		assertEquals("- [ ] Task 1\n", doc.getText());

		// Undo / Redo
		assertTrue(doc.undo());
		assertEquals("- [ ] Task 1\n- [ ] ", doc.getText());
		assertTrue(doc.redo());
		assertEquals("- [ ] Task 1\n", doc.getText());

		// Checkbox toggle
		assertTrue(doc.toggleCheckboxAtLine(0));
		assertEquals("- [x] Task 1\n", doc.getText());
		assertTrue(doc.toggleCheckboxAtLine(0));
		assertEquals("- [ ] Task 1\n", doc.getText());

		// Ordered list increment + indent/outdent
		doc.setTextAndReset("1. Alpha");
		doc.moveLineEnd(false);
		doc.insertNewlineWithAutoContinue();
		assertEquals("1. Alpha\n2. ", doc.getText());
		doc.indent(false);
		assertEquals("1. Alpha\n  2. ", doc.getText());
		doc.indent(true);
		assertEquals("1. Alpha\n2. ", doc.getText());

		// Bold wrap & unwrap
		doc.setTextAndReset("hello world");
		doc.setCaret(6, false);
		doc.setCaret(11, true);
		doc.toggleWrap("**");
		assertEquals("hello **world**", doc.getText());
		assertEquals("world", doc.getSelectedText());
		doc.toggleWrap("**");
		assertEquals("hello world", doc.getText());
	}

	@Test
	void configPersistenceAndExternalNoteSync(@TempDir Path tempDir) throws Exception {
		LightningNotesConfig cfg = new LightningNotesConfig();
		cfg.setPanelSide(LightningNotesConfig.PanelSide.LEFT);
		cfg.setPanelWidth(9999);
		cfg.setAutoCloseOnDamage(false);
		cfg.setReducedMotion(true);
		cfg.save(tempDir);

		LightningNotesConfig loaded = LightningNotesConfig.load(tempDir);
		assertEquals(LightningNotesConfig.PanelSide.LEFT, loaded.getPanelSide());
		assertEquals(LightningNotesConfig.MAX_PANEL_WIDTH, loaded.getPanelWidth());
		assertFalse(loaded.isAutoCloseOnDamage());
		assertTrue(loaded.isReducedMotion());

		NoteStorage storage = new NoteStorage();
		Path notePath = loaded.validateNotePath(tempDir).path();
		storage.save(notePath, "# Hello\r\n- [ ] Test");
		assertFalse(storage.hasExternalChanges(notePath));

		Files.writeString(notePath, "# Updated Externally\nNew line");
		assertTrue(storage.hasExternalChanges(notePath));
		assertEquals("# Updated Externally\nNew line", storage.reloadIfChanged(notePath));
	}

	@Test
	void notePathValidationRejectsDirectoriesAndMalformedPaths(@TempDir Path tempDir) throws Exception {
		// Blank path resolves to default note.md
		LightningNotesConfig.NotePathResolution defaultRes = LightningNotesConfig.validateNotePath("   ", tempDir);
		assertTrue(defaultRes.isValid());
		assertEquals(LightningNotesConfig.getDefaultNotePath(tempDir), defaultRes.path());

		// Bare ~ and trailing slashes are rejected as directories
		assertEquals(
			LightningNotesConfig.NotePathError.IS_DIRECTORY,
			LightningNotesConfig.validateNotePath("~", tempDir).error()
		);
		assertEquals(
			LightningNotesConfig.NotePathError.IS_DIRECTORY,
			LightningNotesConfig.validateNotePath("~/", tempDir).error()
		);
		assertEquals(
			LightningNotesConfig.NotePathError.IS_DIRECTORY,
			LightningNotesConfig.validateNotePath(tempDir.resolve("notes") + "/", tempDir).error()
		);

		// Existing directory is rejected
		LightningNotesConfig dirCfg = new LightningNotesConfig();
		dirCfg.setNoteFilePath(tempDir.toString());
		assertEquals(
			LightningNotesConfig.NotePathError.IS_DIRECTORY,
			dirCfg.validateNotePath(tempDir).error()
		);

		// Path nested under an existing regular file is rejected
		Path existingFile = tempDir.resolve("not_a_dir.txt");
		Files.writeString(existingFile, "data");
		assertEquals(
			LightningNotesConfig.NotePathError.PARENT_NOT_DIRECTORY,
			LightningNotesConfig.validateNotePath(existingFile.resolve("note.md").toString(), tempDir).error()
		);

		// Null byte syntax error is rejected
		assertEquals(
			LightningNotesConfig.NotePathError.INVALID_SYNTAX,
			LightningNotesConfig.validateNotePath("bad\0path.md", tempDir).error()
		);

		// Non-existent file inside a creatable directory is valid
		Path customNote = tempDir.resolve("sub").resolve("custom.md");
		LightningNotesConfig.NotePathResolution validCustom = LightningNotesConfig.validateNotePath(customNote.toString(), tempDir);
		assertTrue(validCustom.isValid());
		assertEquals(customNote, validCustom.path());

		// NoteStorage also rejects null and directory paths directly
		NoteStorage storage = new NoteStorage();
		assertThrows(IOException.class, () -> storage.load(null));
		assertThrows(IOException.class, () -> storage.load(tempDir));
		assertThrows(IOException.class, () -> storage.save(null, "hello"));
		assertThrows(IOException.class, () -> storage.save(tempDir, "hello"));
	}

	@Test
	void noteStorageDetectsConflictsAndPreservesExternalEdits(@TempDir Path tempDir) throws Exception {
		Path notePath = tempDir.resolve("sync_note.md");
		NoteStorage storage = new NoteStorage();

		// Initial load of non-existent file starts a tracked revision
		storage.load(notePath);
		NoteStorage.NoteSnapshot initial = storage.getSnapshot();
		assertEquals("", initial.content());
		assertEquals(notePath, initial.path());

		// Matching expectedRevision saves normally and advances revision
		NoteStorage.SaveResult firstSave = storage.saveIfUnchanged(notePath, "# Local v1", initial.revision());
		assertTrue(firstSave.isSaved());
		assertEquals("# Local v1", Files.readString(notePath));
		long editorRevision = firstSave.snapshot().revision();
		assertTrue(editorRevision > initial.revision());

		// External edit on disk blocks saveIfUnchanged without clobbering disk
		Files.writeString(notePath, "# External edit from Obsidian\nMore text");
		NoteStorage.SaveResult conflictOnSave = storage.saveIfUnchanged(notePath, "# Local v2", editorRevision);
		assertTrue(conflictOnSave.isConflict());
		assertEquals("# External edit from Obsidian\nMore text", Files.readString(notePath));
		assertEquals("# External edit from Obsidian\nMore text", conflictOnSave.snapshot().content());

		// Background poll advancing revision also blocks stale editor revision
		long syncedRevision = conflictOnSave.snapshot().revision();
		Files.writeString(notePath, "# External edit v2");
		NoteStorage.NoteSnapshot polled = storage.reloadSnapshotIfChanged(notePath);
		assertTrue(polled.revision() > syncedRevision);
		NoteStorage.SaveResult conflictAfterPoll = storage.saveIfUnchanged(notePath, "# Stale local edit", syncedRevision);
		assertTrue(conflictAfterPoll.isConflict());
		assertEquals("# External edit v2", Files.readString(notePath));

		// Explicit overwrite saves and resumes clean saveIfUnchanged
		NoteStorage.NoteSnapshot forced = storage.save(notePath, "# Forced overwrite");
		assertEquals("# Forced overwrite", Files.readString(notePath));
		NoteStorage.SaveResult cleanSave = storage.saveIfUnchanged(notePath, "# Clean follow-up", forced.revision());
		assertTrue(cleanSave.isSaved());
		assertEquals("# Clean follow-up", Files.readString(notePath));

		// External deletion triggers a conflict without recreating the file
		Files.delete(notePath);
		NoteStorage.SaveResult conflictAfterDelete = storage.saveIfUnchanged(notePath, "# Recreated?", cleanSave.snapshot().revision());
		assertTrue(conflictAfterDelete.isConflict());
		assertFalse(Files.exists(notePath));
	}

	@Test
	void softEvictingCacheProtectsActiveWorkingSetAndEvictsStaleEntries() {
		long staleWindowMs = 5L * 60_000L;
		SoftEvictingCache<String, Integer> cache = new SoftEvictingCache<>(256, staleWindowMs);

		// 300 actively used entries stay resident without thrashing
		for (int i = 0; i < 300; i++) {
			cache.put("player_" + i, i, 1_000L + i);
		}
		List<String> evicted = new ArrayList<>();
		assertEquals(0, cache.evictStale(60_000L, (k, v) -> evicted.add(k)));
		assertEquals(300, cache.size());
		assertTrue(evicted.isEmpty());

		// Refresh 270 entries so only the last 30 become stale
		long now = 400_000L;
		for (int i = 0; i < 270; i++) {
			assertEquals(i, cache.get("player_" + i, now));
		}
		assertEquals(30, cache.evictStale(now, (k, v) -> evicted.add(k)));
		assertEquals(270, cache.size());
		assertEquals(30, evicted.size());

		// Once all remaining entries age out, eviction trims down to the 256 soft cap
		evicted.clear();
		assertEquals(14, cache.evictStale(now + staleWindowMs, (k, v) -> evicted.add(k)));
		assertEquals(256, cache.size());
		assertEquals(14, evicted.size());

		// Clearing releases every remaining entry
		evicted.clear();
		cache.clear((k, v) -> evicted.add(k));
		assertEquals(0, cache.size());
		assertEquals(256, evicted.size());
	}

	@Test
	void lookupCooldownTrackerDeduplicatesAndRetriesAfterBackoff() {
		long failCooldownMs = 60_000L;
		long notFoundTtlMs = 15L * 60_000L;
		LookupCooldownTracker tracker = new LookupCooldownTracker(failCooldownMs, notFoundTtlMs);

		assertTrue(tracker.tryStart("notch", 1_000L));
		assertFalse(tracker.tryStart("notch", 1_050L));

		tracker.markFailed("notch", 2_000L);
		assertFalse(tracker.tryStart("notch", 2_000L + failCooldownMs - 1L));
		assertTrue(tracker.tryStart("notch", 2_000L + failCooldownMs));
		tracker.markSuccess("notch");
		assertTrue(tracker.tryStart("notch", 2_000L + failCooldownMs + 10L));

		assertTrue(tracker.tryStart("typo_user", 5_000L));
		tracker.markNotFound("typo_user", 5_000L);
		assertFalse(tracker.tryStart("typo_user", 5_000L + notFoundTtlMs - 1L));
		assertTrue(tracker.tryStart("typo_user", 5_000L + notFoundTtlMs));

		// Pruning drops expired entries while preserving in-flight lookups
		tracker.markNotFound("typo_user", 10_000L);
		tracker.pruneExpired(10_000L + notFoundTtlMs);
		assertEquals(1, tracker.size());
	}

	private static String joinedText(ParsedLine line) {
		StringBuilder sb = new StringBuilder();
		for (StyledSegment seg : line.segments()) {
			sb.append(seg.text());
		}
		return sb.toString();
	}
}
