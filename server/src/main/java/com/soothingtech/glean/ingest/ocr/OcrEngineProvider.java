package com.soothingtech.glean.ingest.ocr;

import java.util.List;

/** 截图 OCR 引擎 SPI：默认对接独立 Python AI 识别服务（RapidOCR），可扩展其他视觉模型 */
public interface OcrEngineProvider {

    boolean isAvailable();

    List<OcrDocument> recognizeBatch(List<ImageInput> images);

    record ImageInput(String filename, byte[] bytes) {
    }
}
