package com.soothingtech.glean.ingest.api.dto;

/** 外部推理服务（OCR + ASR）健康状态；available 表示服务可连接 */
public record ExternalStatusView(
        boolean available,
        boolean ocrReady,
        boolean asrReady,
        String baseUrl,
        String message
) {
}
