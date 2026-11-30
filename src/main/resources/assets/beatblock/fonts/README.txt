Fonts for BeatBlock ImGui UI.

- NotoSansSC-Regular.ttf: OFL-1.1 CJK text fallback when no system font is found.
- BeatBlock.ttf: project-owned icon PUA glyphs, generated from the retained
  bb-* SVG sources with IcoMoon; distributed under the project MIT license.
  Provenance and source archive: META-INF/licenses/ICON_FONT_PROVENANCE.txt and
  META-INF/licenses/sources/BeatBlock-icons-sources.zip.

Chinese "?" in the UI is usually a missing glyph in the ImGui atlas (not a bad zh_cn.json).
ImGuiFontManager bakes ChineseSimplifiedCommon + all characters from lang/zh_cn.json
(and en_us.json) so new preference/export strings stay visible without switching to ChineseFull
(which can overflow the atlas texture).
