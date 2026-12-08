package com.soothingtech.glean.task;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 在 Windows 上发现 Docker 桌面/引擎为本机 postgres 容器分配的动态端口。
 *
 * <p>com.docker.backend 每次启动会把端口映射监听在
 * {@code %LOCALAPPDATA%\Docker\run\dockerVpnKit.<port>.sock}（旧版为 {@code dockerForWinNat.<port>.sock}），
 * 2026 年的 Docker Desktop 不再写入固定的 {@code ListenAddr} 文件，因此这里：
 * <ol>
 *   <li>列出用户 Docker 运行目录下所有 {@code *.sock} 记录的端口号；</li>
 *   <li>按端口从高到低尝试，登录探测由调用方完成；</li>
 *   <li>同时读取 {@code %USERPROFILE%\.docker\} 下可能存在的 {@code ListenAddr} / {@code listen_addr}，
 *       兼容手动端口映射的旧环境。</li>
 * </ol>
 * 找不到时返回 null，由调用方退回 5432。
 */
final class DockerPortDiscovery {

    private static final Pattern SOCK_PORT = Pattern.compile("(\\d{4,5})\\.sock$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ADDR_PORT =
            Pattern.compile("127\\.0\\.0\\.1:(\\d{4,5})|tcp://0\\.0\\.0\\.0:(\\d{4,5})|:(\\d{4,5})\\b");

    private DockerPortDiscovery() {
    }

    static Integer findPostgresPort() {
        List<Integer> candidates = new ArrayList<>();
        candidates.addAll(socketPorts());
        candidates.addAll(legacyListenAddressPorts());
        // 约定之外的显式端口（例如本机自建的临时实例），按 ``GLEAN_TEST_DB_PORTS=5433,5434`` 追加
        candidates.addAll(extraPorts());
        // 桌面端口一般在高位段，优先探测；去重保序
        List<Integer> unique = candidates.stream().distinct().sorted((a, b) -> Integer.compare(b, a)).toList();
        for (Integer port : unique) {
            if (port != 6379 && TestDataSourceConfig.canConnect(port)) {
                return port;
            }
        }
        return null;
    }

    private static List<Integer> extraPorts() {
        List<Integer> ports = new ArrayList<>();
        String raw = System.getenv("GLEAN_TEST_DB_PORTS");
        if (raw == null || raw.isBlank()) {
            return ports;
        }
        for (String part : raw.split(",")) {
            try {
                ports.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException ignored) {
                // 跳过非法项
            }
        }
        return ports;
    }

    private static List<Integer> socketPorts() {
        List<Integer> ports = new ArrayList<>();
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData == null) {
            return ports;
        }
        File[] runDirs = {
                new File(localAppData, "Docker\\run"),
                new File(localAppData, "Docker")
        };
        for (File dir : runDirs) {
            File[] socks = dir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".sock"));
            if (socks == null) {
                continue;
            }
            for (File sock : socks) {
                Matcher m = SOCK_PORT.matcher(sock.getName());
                if (m.find()) {
                    ports.add(Integer.parseInt(m.group(1)));
                }
            }
        }
        return ports;
    }

    private static List<Integer> legacyListenAddressPorts() {
        List<Integer> ports = new ArrayList<>();
        String userHome = System.getProperty("user.home");
        if (userHome == null) {
            return ports;
        }
        Path dockerDir = Path.of(userHome, ".docker");
        File[] files = dockerDir.toFile().listFiles((d, name) ->
                name.toLowerCase(Locale.ROOT).contains("listen") || name.toLowerCase(Locale.ROOT).contains("port"));
        if (files == null) {
            return ports;
        }
        for (File file : files) {
            try {
                String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
                Matcher m = ADDR_PORT.matcher(text);
                while (m.find()) {
                    for (int g = 1; g <= 3; g++) {
                        if (m.group(g) != null) {
                            ports.add(Integer.parseInt(m.group(g)));
                        }
                    }
                }
            } catch (Exception ignored) {
                // 读不到就跳过
            }
        }
        return ports;
    }
}
