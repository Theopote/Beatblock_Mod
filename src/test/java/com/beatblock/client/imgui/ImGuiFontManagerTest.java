package com.beatblock.client.imgui;

import imgui.ImFontGlyphRangesBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImGuiFontManagerTest {

	@Test
	void langCorpusIncludesChineseFromZhCn() {
		String corpus = ImGuiFontManager.loadLangCorpusForGlyphs();
		assertFalse(corpus.isBlank());
		assertTrue(corpus.contains("偏好"), "zh_cn preferences title chars must bake into glyph atlas");
		assertTrue(corpus.contains("快捷"), "zh_cn shortcut chars must bake into glyph atlas");
		assertTrue(corpus.contains("导出"), "zh_cn export chars must bake into glyph atlas");
	}

	@Test
	void addRangesUnsignedKeepsSpansAcross0x8000() {
		// imgui-java 自带 addRanges 用有符号 short 比较，会丢掉这类区间
		short[] span = { (short) 0x4E00, (short) 0x9FAF, 0 };
		ImFontGlyphRangesBuilder builder = new ImFontGlyphRangesBuilder();
		ImGuiFontManager.addRangesUnsigned(builder, span);
		assertTrue(builder.getBit(0x4E00));
		assertTrue(builder.getBit(0x7FFF));
		assertTrue(builder.getBit(0x8000));
		assertTrue(builder.getBit(0x9FAF));
		assertFalse(builder.getBit(0x4DFF));
		assertFalse(builder.getBit(0x9FB0));
	}
}
