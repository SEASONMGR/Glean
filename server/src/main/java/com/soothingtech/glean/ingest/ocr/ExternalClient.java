package com.soothingtech.glean.ingest.ocr;

import com.soothingtech.glean.common.BizException;
import com.soothingtech.glean.common.ErrorCodes;
import com.soothingtech.glean.ingest.api.dto.AsrTranscribeResult;
import com.soothingtech.glean.ingest.api.dto.ExternalStatusView;
import com.soothingtech.glean.ingest.config.ExternalProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 调用外部 Python 推理服务执行 RapidOCR 图片识别与 SenseVoice 语音转写。
 */
@Component
public class ExternalClient {

    private static final Logger log = LoggerFactory.getLogger(ExternalClient.class);

    private final ExternalProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public ExternalClient(ExternalProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(Math.max(1000, properties.getConnectTimeoutMs())))
                .build();
    }

    public boolean isConfigured() {
        return properties.isEnabled()
                && properties.getBaseUrl() != null
                && !properties.getBaseUrl().isBlank();
    }

    /**
     * 探测外部推理服务 /health，供前端在页面上展示“未启动 / 无法连接 / 模型未就绪”。
     * 探测失败不抛异常，返回 available=false 的状态对象。
     */
    public ExternalStatusView status() {
        String base = normalizedBase();
        if (!isConfigured()) {
            return new ExternalStatusView(false, false, false, base, "外部推理服务未启用");
        }
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(base + "/health"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return new ExternalStatusView(false, false, false, base,
                        "外部推理服务健康检查失败（HTTP " + response.statusCode() + "）");
            }
            JsonNode root = objectMapper.readTree(response.body());
            boolean ocrReady = root.path("ocr_ready").asBoolean(false);
            boolean asrReady = root.path("asr_ready").asBoolean(false);
            String message;
            if (ocrReady && asrReady) {
                message = "外部推理服务已连接，OCR 与语音转写均可用";
            } else if (!ocrReady && !asrReady) {
                message = "外部推理服务已连接，但 OCR 与语音模型均未就绪";
            } else if (!ocrReady) {
                message = "外部推理服务已连接，但 OCR 引擎未就绪";
            } else {
                message = "外部推理服务已连接，但语音模型未就绪，请先运行 python download_models.py";
            }
            return new ExternalStatusView(true, ocrReady, asrReady, base, message);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ExternalStatusView(false, false, false, base, "外部推理服务状态检测被中断，请重试");
        } catch (IOException | RuntimeException e) {
            return new ExternalStatusView(false, false, false, base,
                    "外部推理服务未启动或无法连接，请确认服务已运行在 " + base);
        }
    }

    public OcrDocument recognizeImage(String filename, byte[] bytes) {
        JsonNode root = postMultipart("/ocr", filename, bytes, "image/png", "图片文字识别");
        int width = root.path("width").asInt(0);
        int height = root.path("height").asInt(0);
        List<OcrBoxedLine> lines = new ArrayList<>();
        JsonNode linesNode = root.path("lines");
        if (linesNode.isArray()) {
            for (JsonNode ln : linesNode) {
                String txt = ln.path("text").asString("");
                if (!txt.isBlank()) {
                    lines.add(new OcrBoxedLine(
                            txt,
                            ln.path("x").asInt(0),
                            ln.path("y").asInt(0),
                            ln.path("width").asInt(0),
                            ln.path("height").asInt(0)));
                }
            }
        } else {
            String fullText = root.path("text").asString("");
            if (!fullText.isBlank()) {
                int y = 0;
                for (String line : fullText.split("\\R")) {
                    if (!line.isBlank()) {
                        lines.add(new OcrBoxedLine(line.trim(), 0, y, 400, 30));
                        y += 40;
                    }
                }
            }
        }
        return new OcrDocument(width, height, List.copyOf(lines), null);
    }

    public AsrTranscribeResult transcribeAudio(String filename, byte[] bytes, String contentType) {
        String safeCt = (contentType == null || contentType.isBlank()) ? "audio/mpeg" : contentType;
        JsonNode root = postMultipart(
                "/asr",
                filename,
                bytes,
                safeCt,
                "语音转写",
                Duration.ofMillis(Math.max(60_000, properties.getAsrReadTimeoutMs())));
        String text = root.path("text").asString("").trim();
        long elapsedMs = Math.round(root.path("elapsed_ms").asDouble(0));
        Double durationSeconds = root.path("duration_seconds").isNumber()
                ? root.path("duration_seconds").asDouble()
                : null;
        return new AsrTranscribeResult(text, elapsedMs, durationSeconds);
    }

    private JsonNode postMultipart(String path,
                                   String filename,
                                   byte[] bytes,
                                   String contentType,
                                   String sceneLabel) {
        return postMultipart(
                path,
                filename,
                bytes,
                contentType,
                sceneLabel,
                Duration.ofMillis(Math.max(60_000, properties.getReadTimeoutMs())));
    }

    private JsonNode postMultipart(String path,
                                   String filename,
                                   byte[] bytes,
                                   String contentType,
                                   String sceneLabel,
                                   Duration timeout) {
        if (!isConfigured()) {
            throw new BizException(ErrorCodes.EXTERNAL_UNAVAILABLE, 503, "外部推理服务未启用");
        }
        String base = normalizedBase();
        String boundary = "----GleanExternalBoundary" + UUID.randomUUID().toString().replace("-", "");
        String safeName = (filename == null || filename.isBlank()) ? "upload.bin" : filename.replace("\"", "_");
        byte[] body = buildMultipartBody(boundary, safeName, contentType, bytes);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(base + path))
                .timeout(timeout)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();

        try {
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return objectMapper.readTree(response.body());
            }
            String detail = extractErrorDetail(response.body());
            log.warn("external {} 返回异常 status={} body={}", path, response.statusCode(), response.body());
            if (response.statusCode() >= 400 && response.statusCode() < 500) {
                throw new BizException(ErrorCodes.BAD_REQUEST, 400,
                        detail != null ? detail : sceneLabel + "请求参数不合法");
            }
            throw new BizException(ErrorCodes.EXTERNAL_UNAVAILABLE, 503,
                    detail != null ? detail : "外部推理服务处理" + sceneLabel + "失败，请稍后重试");
        } catch (BizException ex) {
            throw ex;
        } catch (HttpTimeoutException ex) {
            log.warn("external {} 请求超时", path, ex);
            throw new BizException(ErrorCodes.EXTERNAL_UNAVAILABLE, 504,
                    "外部推理服务" + sceneLabel + "超时，请缩短文件时长或减少图片数量后重试");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCodes.EXTERNAL_UNAVAILABLE, 503, "请求已中断，请重试");
        } catch (IOException ex) {
            log.warn("无法连接外部推理服务 ({}{}): {}", base, path, ex.getMessage());
            throw new BizException(ErrorCodes.EXTERNAL_UNAVAILABLE, 503,
                    "外部推理服务未启动或无法连接，请确认服务已运行在 " + base);
        }
    }

    private String normalizedBase() {
        String raw = properties.getBaseUrl();
        return raw == null ? "" : raw.trim().replaceAll("/+$", "");
    }

    private String extractErrorDetail(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(responseBody);
            String detail = node.path("detail").asString("");
            if (!detail.isBlank()) {
                return detail;
            }
            String msg = node.path("message").asString("");
            return msg.isBlank() ? null : msg;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static byte[] buildMultipartBody(String boundary,
                                             String filename,
                                             String contentType,
                                             byte[] fileBytes) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(fileBytes.length + 512);
        String header = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n";
        String footer = "\r\n--" + boundary + "--\r\n";
        out.writeBytes(header.getBytes(StandardCharsets.UTF_8));
        out.writeBytes(fileBytes);
        out.writeBytes(footer.getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }
}
