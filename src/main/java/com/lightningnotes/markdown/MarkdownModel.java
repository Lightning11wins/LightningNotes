package com.lightningnotes.markdown;

import java.util.List;

public final class MarkdownModel {
	private MarkdownModel() {
	}

	public enum BlockType {
		PARAGRAPH,
		HEADING_1,
		HEADING_2,
		HEADING_3,
		BULLET_LIST,
		ORDERED_LIST,
		CHECKBOX_UNCHECKED,
		CHECKBOX_CHECKED,
		BLOCKQUOTE,
		HORIZONTAL_RULE,
		CODE_FENCE_START,
		CODE_FENCE_END,
		CODE_BLOCK_LINE
	}

	public record StyledSegment(
		String text,
		int rawStart,
		int rawEnd,
		boolean bold,
		boolean italic,
		boolean strikethrough,
		boolean inlineCode,
		boolean syntaxMarker,
		String mentionUsername,
		boolean mentionEditing
	) {
		public boolean isMentionPill() {
			return mentionUsername != null && !mentionEditing;
		}

		public boolean isMention() {
			return mentionUsername != null;
		}
	}

	public record ParsedLine(
		int lineIndex,
		int docStart,
		int docEnd,
		String rawText,
		BlockType blockType,
		int indentLevel,
		int prefixRawEnd,
		String listMarker,
		boolean activeLine,
		List<StyledSegment> segments
	) {
		public boolean isHeading() {
			return blockType == BlockType.HEADING_1
				|| blockType == BlockType.HEADING_2
				|| blockType == BlockType.HEADING_3;
		}

		public boolean isCheckbox() {
			return blockType == BlockType.CHECKBOX_UNCHECKED || blockType == BlockType.CHECKBOX_CHECKED;
		}

		public float fontScale() {
			return switch (blockType) {
				case HEADING_1 -> 1.45f;
				case HEADING_2 -> 1.25f;
				case HEADING_3 -> 1.12f;
				default -> 1.0f;
			};
		}
	}

	public record ParsedDocument(List<ParsedLine> lines) {
	}
}
