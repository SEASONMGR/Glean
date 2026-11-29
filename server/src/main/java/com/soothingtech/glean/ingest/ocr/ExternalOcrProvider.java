package com.soothingtech.glean.ingest.ocr;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 基于外部 Python 推理服务（RapidOCR PP-OCRv4）的跨平台 OCR 引擎实现，
 * 替代原仅限 Windows 本机的 WinRT OCR。
 */
@Component
@Primary
public class ExternalOcrProvider implements OcrEngineProvider {

    private final ExternalClient externalClient;

    public ExternalOcrProvider(ExternalClient externalClient) {
        this.externalClient = externalClient;
    }

    @Override
    public boolean isAvailable() {
        return externalClient.isConfigured();
    }

    @Override
    public List<OcrDocument> recognizeBatch(List<ImageInput> images) {
        if (images == null || images.isEmpty()) {
            return List.of();
        }
        List<OcrDocument> docs = new ArrayList<>(images.size());
        for (ImageInput img : images) {
            docs.add(externalClient.recognizeImage(img.filename(), img.bytes()));
        }
        return docs;
    }
}
