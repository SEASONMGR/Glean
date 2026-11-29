# 外部推理服务（OCR + ASR）

> 目录名 `external`：独立于 `server` / `web` 的外部推理服务，不参与 Java 与前端构建。
> 后端通过 `glean.external.base-url` 连接（默认 `http://127.0.0.1:8001`）。

独立轻量级 CPU 推理微服务，为 Java 主后端提供：
- **图片 OCR**（`POST /ocr`）：基于 `RapidOCR`（PP-OCRv4 中英文模型 + `onnxruntime`）
- **语音转写**（`POST /asr`）：基于 `sherpa-onnx` + `SenseVoice int8`（`use_itn=True` 自动输出标点与规范数字），通过 `av`（PyAV）在内存中解码重采样 MP3/WAV/M4A 为 16kHz 单声道 PCM，超 30 秒音频自动按 28 秒窗口分段识别并拼接。

## 环境与启动（建议 Python 3.10–3.12）

```bash
cd external
python -m venv .venv
# Windows:
.venv\Scripts\activate
# Linux/macOS:
# source .venv/bin/activate

pip install -r requirements.txt
python download_models.py
uvicorn app:app --host 0.0.0.0 --port 8001
```

## 后端自动启动

`application.yml` 默认开启 `glean.external.auto-start`：

- 后端启动后探测 `http://127.0.0.1:8001/health`，未运行且 `external/.venv` 存在时自动执行
  `python -m uvicorn app:app --host 127.0.0.1 --port 8001`；
- 日志追加写入 `external/external.log`；
- 后端正常关闭时会一并停止由它拉起的进程；
- 测试环境、远程 `base-url`、未初始化 `.venv` 时不会自动启动，只记录提示。

首次仍需按上面的环境与启动步骤创建虚拟环境、安装依赖并下载模型。需要完全手动控制时设置
`GLEAN_EXTERNAL_AUTOSTART=false` 或把 `glean.external.auto-start` 改为 `false`。

## 接口说明

- `GET /health`：返回 OCR 与 ASR 模型就绪状态（`ocr_ready`、`asr_ready`）
- `POST /ocr`：`multipart/form-data` 上传 `file`，返回 `{ text, width, height, lines, elapsed_ms }`
- `POST /asr`：`multipart/form-data` 上传 `file`，返回 `{ text, elapsed_ms, duration_seconds }`
