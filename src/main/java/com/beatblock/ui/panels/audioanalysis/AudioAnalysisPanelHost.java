package com.beatblock.ui.panels.audioanalysis;

import com.beatblock.ui.presenter.AudioAnalysisPanelPresenter;

import java.util.function.Consumer;

/** 音频解析面板宿主回调（路径导入、文件选择、应用后导航）。 */
public interface AudioAnalysisPanelHost {

	AudioAnalysisPanelPresenter presenter();

	AudioAnalysisPanelUiState uiState();

	boolean handleIncomingAudioPath(String path);

	String chooseAudioFilePath();

	/** 异步文件选择入口（默认回退至同步实现以兼容测试替身）。 */
	default void chooseAudioFilePathAsync(Consumer<String> onSelected) {
		String chosen = chooseAudioFilePath();
		if (chosen != null && !chosen.isBlank() && onSelected != null) {
			onSelected.accept(chosen);
		}
	}

	/** 成功应用到时间线后展示时间线面板（可由 UIManager 注入）。 */
	default void showTimelineAfterApply() {
	}
}
