package com.soothingtech.glean.task;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 发现 Docker 为 postgres 容器映射到本机的端口（返修 T2 后已收窄）。
 *
 * <p><b>不再盲扫 4xxxx–6xxxx</b>：只认两类<b>有据可查</b>的来源
 * <ol>
 *   <li>{@code %LOCALAPPDATA%\Docker\run\dockerVpnKit.<port>.sock} —— Docker Desktop 为
 *       每个已发布端口建立的监听 socket，文件名本身就是映射事实；</li>
 *   <li>{@code GLEAN_TEST_DB_PORTS=5433,5434} —— 由人显式指定的端口。</li>
 * </ol>
 * 两者都会再经 {@code canConnect} 用 glean 账号登录校验，连不上就跳过。
 * 连"能不能连上"都不确定时返回 null，由调用方失败退出，绝不盲猜。
 */
final class DockerPortDiscovery {

    private static final Pattern SOCK_PORT = Pattern.compile("(\\d{4,5})\\.sock$", Pattern.CASE_INSENSITIVE);

    private DockerPortDiscovery() {
    }

    static Integer findPostgresPort() {
        LinkedHashSet<Integer> candidates = new LinkedHashSet<>();
        candidates.addAll(socketPorts());
        candidates.addAll(extraPorts());
        // 新端口优先（Docker Desktop 每次重启会换一个），逐个校验登录
        List<Integer> ordered = new ArrayList<>(candidates);
        ordered.sort((a, b) -> Integer.compare(b, a));
        for (Integer port : ordered) {
            if (canConnectSafely(port)) {
                return port;
            }
        }
        return null;
    }

    private static boolean canConnectSafely(int port) {
        try {
            return TestDataSourceConfig.canConnect(port);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 由人显式指定的候选端口，不做任何猜测 */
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

    /** Docker Desktop 为已发布端口建的监听 socket：文件名里的端口就是映射端口 */
    private static List<Integer> socketPorts() {
        List<Integer> ports = new ArrayList<>();
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData == null) {
            return ports;
        }
        File runDir = new File(localAppData, "Docker" + File.separator + "run");
        File[] socks = runDir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".sock"));
        if (socks == null) {
            return ports;
        }
        for (File sock : socks) {
            Matcher m = SOCK_PORT.matcher(sock.getName());
            if (m.find()) {
                ports.add(Integer.parseInt(m.group(1)));
            }
        }
        return ports;
    }

    /** 保留：从 docker 配置里读取显式 listen 地址（手动映射的老环境） */
    static List<Integer> legacyListenAddressPorts() {
        List<Integer> ports = new ArrayList<>();
        String userHome = System.getProperty("user.home");
        if (userHome == null) {
            return ports;
        }
        File[] files = Path.of(userHome, ".docker").toFile()
                .listFiles((d, name) -> name.toLowerCase(Locale.ROOT).contains("listen"));
        if (files == null) {
            return ports;
        }
        for (File file : files) {
            try {
                String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
                Matcher m = Pattern.compile("127\\.0\\.0\\.1:(\\d{4,5})").matcher(text);
                while (m.find()) {
                    ports.add(Integer.parseInt(m.group(1)));
                }
            } catch (Exception ignored) {
                // 读不到就跳过
            }
        }
        return ports;
    }
}
