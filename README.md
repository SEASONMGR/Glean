# Glean 拾零

拾零（Glean）是一个面对 18—28 岁的在校大学生和初入职场者，从日常生活事务所蕴含的信息碎片中“拾起”零碎事务、并自动组织成可执行安排的 AI 日程助手。它以聊天、通知、截图、语音等日常信息为输入，在用户授权的前提下识别其中的待办事项，抽取时间、地点、对象与期限，结合用户的空闲时段和地理关系生成可调整的安排，并在合适的时间与地点给出提醒。

## 目录结构

| 目录 | 说明 |
| --- | --- |
| `docs/` | 需求说明书、概要设计、接口设计，以及跨端枚举契约 `docs/contract/enums.json` |
| `infra/` | 本地开发依赖编排：PostgreSQL 16 + Redis 7（MinIO 可选） |
| `server/` | Spring Boot 后端：账号与授权、采集接入（端口 8080） |
| `web/` | Vue 3 管理端：登录、采集台、授权与设备（端口 5173） |
| `external/` | 独立推理服务：RapidOCR 图片识别 + SenseVoice 语音转写（端口 8001） |

## 快速开始

```bash
# 1. 中间件（PostgreSQL / Redis）
docker compose -f infra/docker-compose.yml up -d

# 2. 后端（8080，Windows 用 .\mvnw.cmd）
cd server && ./mvnw spring-boot:run

# 3. AI 识别服务首次初始化（之后后端启动时会自动拉起 8001）
cd external
python -m venv .venv
source .venv/bin/activate        # Windows: .venv\Scripts\activate
pip install -r requirements.txt
python download_models.py
# 可选：手动启动（后端默认会自动启动）
# uvicorn app:app --host 0.0.0.0 --port 8001

# 4. 前端（5173，/api 代理到 8080）
cd web && pnpm install && pnpm dev
```

浏览器打开 `http://127.0.0.1:5173`，开发环境手机号 `13800000000`、验证码 `123456`。
