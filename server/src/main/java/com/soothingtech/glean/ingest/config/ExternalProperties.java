package com.soothingtech.glean.ingest.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 外部推理服务（RapidOCR + SenseVoice）连接配置。
 */
@ConfigurationProperties(prefix = "glean.external")
public class ExternalProperties {

    private boolean enabled = true;
    private String baseUrl = "http://127.0.0.1:8001";
    private int connectTimeoutMs = 5000;
    private int readTimeoutMs = 90000;
    /** 语音转写可能处理较长的音频，单独放宽读取超时 */
    private int asrReadTimeoutMs = 600000;
    /** 开发环境：后端启动时若本机外部服务未运行，则自动拉起 uvicorn */
    private boolean autoStart = false;
    private String projectDir = "../external";
    /** 留空则使用 external/.venv 下的 Python（Windows: Scripts/python.exe） */
    private String pythonExecutable = "";
    /** 自动启动后等待 /health 就绪的最长时间 */
    private int autoStartWaitMs = 30000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public int getAsrReadTimeoutMs() {
        return asrReadTimeoutMs;
    }

    public void setAsrReadTimeoutMs(int asrReadTimeoutMs) {
        this.asrReadTimeoutMs = asrReadTimeoutMs;
    }

    public boolean isAutoStart() {
        return autoStart;
    }

    public void setAutoStart(boolean autoStart) {
        this.autoStart = autoStart;
    }

    public String getProjectDir() {
        return projectDir;
    }

    public void setProjectDir(String projectDir) {
        this.projectDir = projectDir;
    }

    public String getPythonExecutable() {
        return pythonExecutable;
    }

    public void setPythonExecutable(String pythonExecutable) {
        this.pythonExecutable = pythonExecutable;
    }

    public int getAutoStartWaitMs() {
        return autoStartWaitMs;
    }

    public void setAutoStartWaitMs(int autoStartWaitMs) {
        this.autoStartWaitMs = autoStartWaitMs;
    }
}
