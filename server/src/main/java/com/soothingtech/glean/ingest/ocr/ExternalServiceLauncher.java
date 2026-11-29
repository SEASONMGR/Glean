package com.soothingtech.glean.ingest.ocr;

import com.soothingtech.glean.ingest.api.dto.ExternalStatusView;
import com.soothingtech.glean.ingest.config.ExternalProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 开发环境外部推理服务自动启动器。
 *
 * <p>仅当 {@code glean.external.auto-start=true} 且 base-url 指向本机时生效：
 * 后端启动完成后探测 /health，未运行则用 external/.venv 启动 uvicorn；
 * 后端关闭时结束由本进程拉起的子进程。生产环境或未初始化虚拟环境时只记录提示，不影响后端启动。
 *
 * <p>JUnit 只存在于测试类路径，测试中跳过自动启动，避免测试进程拉起真实推理服务。
 */
@Component
@ConditionalOnProperty(prefix = "glean.external", name = "auto-start", havingValue = "true")
@ConditionalOnMissingClass("org.junit.jupiter.api.Test")
public class ExternalServiceLauncher {

    private static final Logger log = LoggerFactory.getLogger(ExternalServiceLauncher.class);
    private static final int MAX_PATH_WALK_LEVELS = 4;

    private final ExternalProperties properties;
    private final ExternalClient externalClient;

    private volatile Process process;
    private volatile boolean shuttingDown;

    public ExternalServiceLauncher(ExternalProperties properties, ExternalClient externalClient) {
        this.properties = properties;
        this.externalClient = externalClient;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void autoStart() {
        if (!properties.isEnabled()) {
            return;
        }
        Thread worker = new Thread(this::startIfNeeded, "external-auto-start");
        worker.setDaemon(true);
        worker.start();
    }

    private void startIfNeeded() {
        ExternalStatusView current = externalClient.status();
        if (current.available()) {
            log.info("外部推理服务已在运行：{}", current.baseUrl());
            return;
        }

        LocalEndpoint endpoint = parseLocalEndpoint();
        if (endpoint == null) {
            log.debug("外部推理服务不在本机，跳过自动启动：{}", properties.getBaseUrl());
            return;
        }

        Path externalDir = resolveExternalDir();
        if (externalDir == null) {
            log.warn("未找到 external 目录，跳过外部推理服务自动启动");
            return;
        }
        Path python = resolvePython(externalDir);
        if (python == null) {
            log.warn("""
                    未找到 external/.venv Python 环境，跳过外部推理服务自动启动。
                    首次使用请执行：
                      cd external
                      python -m venv .venv
                      .\\.venv\\Scripts\\python.exe -m pip install -r requirements.txt
                      .\\.venv\\Scripts\\python.exe download_models.py""");
            return;
        }

        try {
            Path logFile = externalDir.resolve("external.log");
            List<String> command = List.of(
                    python.toString(),
                    "-m", "uvicorn", "app:app",
                    "--host", endpoint.host(),
                    "--port", String.valueOf(endpoint.port()));
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.directory(externalDir.toFile());
            builder.redirectErrorStream(true);
            builder.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()));

            Process started = builder.start();
            if (shuttingDown) {
                destroy(started);
                return;
            }
            process = started;
            log.info("已自动启动外部推理服务 pid={}，日志：{}", started.pid(), logFile);
            waitUntilReady(started, logFile);
        } catch (IOException | RuntimeException e) {
            log.warn("外部推理服务自动启动失败：{}。请在 external 目录手动运行 uvicorn。", e.getMessage());
        }
    }

    private void waitUntilReady(Process started, Path logFile) {
        long timeoutMs = Math.max(1_000, properties.getAutoStartWaitMs());
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (!shuttingDown && System.nanoTime() < deadline) {
            if (!started.isAlive()) {
                log.warn("外部推理服务进程已退出（exit={}），请查看日志：{}",
                        started.exitValue(), logFile);
                return;
            }
            ExternalStatusView status = externalClient.status();
            if (status.available()) {
                log.info("外部推理服务已就绪：{}（OCR={}，ASR={}）",
                        status.baseUrl(), status.ocrReady(), status.asrReady());
                return;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        if (!shuttingDown) {
            log.warn("外部推理服务在 {} ms 内未就绪，请查看日志：{}", timeoutMs, logFile);
        }
    }

    private LocalEndpoint parseLocalEndpoint() {
        String raw = properties.getBaseUrl();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(raw.trim());
            String scheme = uri.getScheme();
            if (scheme != null && !scheme.equalsIgnoreCase("http")) {
                return null;
            }
            String host = uri.getHost();
            if (host == null) {
                return null;
            }
            String normalized = host.toLowerCase(Locale.ROOT);
            if (!"127.0.0.1".equals(normalized)
                    && !"localhost".equals(normalized)
                    && !"::1".equals(normalized)) {
                return null;
            }
            return new LocalEndpoint(host, uri.getPort() > 0 ? uri.getPort() : 8001);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Path resolveExternalDir() {
        List<Path> candidates = new ArrayList<>();
        String configured = properties.getProjectDir();
        if (configured != null && !configured.isBlank()) {
            try {
                candidates.add(Path.of(configured));
            } catch (InvalidPathException ignored) {
                // fall through to auto-discovery
            }
        }

        Path userDir = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        candidates.add(userDir.resolve("external"));
        candidates.add(userDir.resolve("..").resolve("external"));
        Path cursor = userDir;
        for (int i = 0; i < MAX_PATH_WALK_LEVELS && cursor != null; i++) {
            candidates.add(cursor.resolve("external"));
            cursor = cursor.getParent();
        }

        for (Path candidate : candidates) {
            Path normalized = candidate.toAbsolutePath().normalize();
            if (Files.isRegularFile(normalized.resolve("app.py"))) {
                return normalized;
            }
        }
        return null;
    }

    private Path resolvePython(Path externalDir) {
        String configured = properties.getPythonExecutable();
        if (configured != null && !configured.isBlank()) {
            try {
                Path path = Path.of(configured);
                if (!path.isAbsolute()) {
                    path = externalDir.resolve(path);
                }
                if (Files.isRegularFile(path)) {
                    return path;
                }
            } catch (InvalidPathException ignored) {
                // fall back to the project venv
            }
        }

        boolean windows = System.getProperty("os.name", "")
                .toLowerCase(Locale.ROOT)
                .contains("win");
        Path venvPython = externalDir.resolve(windows ? ".venv/Scripts/python.exe" : ".venv/bin/python");
        return Files.isRegularFile(venvPython) ? venvPython : null;
    }

    @PreDestroy
    public void stop() {
        shuttingDown = true;
        Process current = process;
        process = null;
        if (current != null) {
            destroy(current);
            log.info("已停止自动启动的外部推理服务 pid={}", current.pid());
        }
    }

    private void destroy(Process target) {
        if (!target.isAlive()) {
            return;
        }
        target.descendants().forEach(ProcessHandle::destroy);
        target.destroy();
        try {
            if (!target.waitFor(5, TimeUnit.SECONDS)) {
                target.descendants().forEach(ProcessHandle::destroyForcibly);
                target.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            target.destroyForcibly();
        }
    }

    private record LocalEndpoint(String host, int port) {
    }
}
