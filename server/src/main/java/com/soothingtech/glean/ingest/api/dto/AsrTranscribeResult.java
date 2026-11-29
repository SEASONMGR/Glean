package com.soothingtech.glean.ingest.api.dto;

/**
 * 音频上传转写结果（由 AI 识别服务 SenseVoice 返回）。
 */
public record AsrTranscribeResult(
        String text,
        long elapsedMs,
        Double durationSeconds
) {
}
