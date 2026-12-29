<!-- rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob -->
<p align="center">
  <img src="front/public/logo.png" alt="GoodJob Logo" width="120" />
</p>

<h1 align="center">GoodJob</h1>

<p align="center">本地运行的自动化求职投递管理系统</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-21-orange?logo=openjdk&logoColor=white" alt="Java 21" />
  <img src="https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F?logo=springboot&logoColor=white" alt="Spring Boot" />
  <img src="https://img.shields.io/badge/Next.js-16-000000?logo=nextdotjs&logoColor=white" alt="Next.js" />
  <img src="https://img.shields.io/badge/Playwright-2EAD33?logo=playwright&logoColor=white" alt="Playwright" />
  <img src="https://img.shields.io/badge/SQLite-local-003B57?logo=sqlite&logoColor=white" alt="SQLite" />
  <img src="https://img.shields.io/badge/License-PolyForm%20Noncommercial%201.0.0-blue" alt="License" />
</p>

---

## 项目简介

GoodJob 是一个面向个人求职者的自动化投递工具。后端使用 Spring Boot + Playwright 驱动真实浏览器完成扫码登录、岗位抓取、筛选和投递；前端是 Next.js 管理面板，用来配置搜索条件、上传图片简历、启动任务和查看岗位分析。

所有配置、Cookie、黑名单和投递记录都保存在本地 SQLite 与本地目录中，不上传云端，也不会收集你的简历和聊天内容。

> 建议在本机家用或办公网络运行，不要部署到云服务器；招聘平台对机房 IP 有严格风控。

---

## 功能特性

- **多平台自动投递**：Boss 直聘、猎聘、前程无忧正常维护；智联招聘暂未维护，后续会维护。
- **Boss 发送内容与顺序可选**：只发招呼语、只发图片简历、先发图片简历再发招呼语、先发招呼语再发图片简历。
- **工作城市自由输入**：Boss 工作城市直接打字输入城市名，不再受静态下拉列表限制；支持「北京市」等写法自动规范，输入简称也能匹配。
- **AI 智能打招呼**：兼容 OpenAI 接口协议的大模型，结合个人介绍和岗位 JD 生成招呼语；仅发送图片简历时不会调用 AI。
- **图片简历**：在 Boss 页面直接上传、预览图片简历，投递时按设定顺序发送。
- **重复沟通**：遇到「继续沟通」时从自定义消息列表中随机发送一条跟进消息。
- **智能过滤与黑名单**：按城市、薪资、经验、学历、HR 活跃度等条件筛选岗位，不合适的企业自动进入本地黑名单。
- **岗位分析**：按薪资、城市、行业、经验、学历等维度查看已抓取岗位的图表和明细。
- **企业微信推送**：配置群机器人 Webhook 后，投递进度和每日统计推送到手机。
- **本地持久化**：SQLite 保存配置、Cookie、黑名单和投递记录，数据库启动时自动补齐新增字段。

---

## 界面截图

### Boss 配置

![Boss 配置](screenshots/boss-config.jpg)

### AI 与推送配置

![AI 配置](screenshots/ai-config.jpg)

### 岗位分析

| Boss 岗位分析 | 猎聘岗位分析 |
| :---: | :---: |
| ![Boss 岗位分析](screenshots/boss-analysis.jpg) | ![猎聘岗位分析](screenshots/liepin-analysis.jpg) |

### 其他平台配置

| 猎聘配置 | 智联配置（暂未维护，后续会维护） | 前程无忧配置 |
| :---: | :---: | :---: |
| ![猎聘配置](screenshots/liepin-config.jpg) | ![智联配置](screenshots/zhilian-config.jpg) | ![前程无忧配置](screenshots/51job-config.jpg) |

---

## 技术栈

| 层次 | 技术 |
| :--- | :--- |
| 前端 | Next.js 16（静态导出）、React 19、TypeScript、Tailwind CSS、shadcn/ui、Chart.js |
| 后端 | JDK 21、Spring Boot 3.5、MyBatis-Plus、SSE |
| 自动化 | Playwright（patchright driver） |
| 存储 | SQLite（`db/goodjob.db`） |
| 构建 | Gradle 9（Wrapper）、pnpm |

```
┌──────────────────────────────────────────────┐
│ 前端 Next.js 管理面板（端口 6866）            │
│ 配置管理 / 简历上传 / 投递监控 / 岗位分析      │
└───────────────────┬──────────────────────────┘
                    │ HTTP / SSE
                    ▼
┌──────────────────────────────────────────────┐
│ 后端 Spring Boot API（端口 9527）             │
│ 任务调度 / 配置持久化 / 状态推送 / 静态资源     │
└───────────────────┬──────────────────────────┘
                    │
                    ▼
┌──────────────────────────────────────────────┐
│ Worker 执行层：Java + Playwright              │
│ boss / liepin / zhilian / job51               │
└──────────────────────────────────────────────┘
```

---

## 快速开始

### 1. 环境要求

- **JDK 21**（推荐 Temurin 21）
- **Node.js 20.19+** 与 **pnpm**（仅重新构建前端时需要）
- 本地安装 Chrome / Chromium
- Windows 10/11 或 macOS / Linux 桌面环境

### 2. 拉取代码

```bash
git clone https://github.com/rjxiaofj/GoodJob.git
cd GoodJob
```

### 3. 准备数据库

仓库不包含 `db/goodjob.db`，避免把个人登录态和投递记录提交到公开仓库。首次运行前请准备数据库文件放到 `db/goodjob.db`：

```bash
mkdir -p db
# 将准备好的 goodjob.db 放到 db/goodjob.db
```

### 4. 启动

**Windows（推荐）**：双击 `start.bat`，或在 PowerShell 中执行：

```powershell
.\start-local.ps1
```

也可以直接使用 Gradle Wrapper：

```bash
# Windows
.\gradlew.bat bootRun

# macOS / Linux
./gradlew bootRun
```

启动完成后访问：

- 管理面板：<http://127.0.0.1:6866>
- 后端接口：<http://127.0.0.1:9527>

> 首次启动会下载 Playwright 驱动并检查前端构建产物，时间会长一点。

### 5. 前端开发模式（可选）

在 `front` 目录启动开发服务（端口 6866）：

```bash
cd front
pnpm install
pnpm dev
```

修改完成后重新构建并复制到后端静态目录：

```bash
cd front
node node_modules/next/dist/bin/next build
node scripts/copy-dist.mjs
```

---

## Boss 发送内容与顺序

在 Boss 页面「投递行为 → 发送内容与顺序」中选择：

| 选项 | 说明 |
| :--- | :--- |
| 仅发送招呼语 | 只发招呼语（AI 生成或自定义文本），不发送图片简历 |
| 仅发送图片简历 | 只发送图片简历，不调用 AI 生成招呼语 |
| 先发图片简历，再发招呼语 | 先发图片简历，再发送招呼语 |
| 先发招呼语，再发图片简历 | 兼容旧配置的默认顺序 |

图片简历在 Boss 页面直接上传，保存在本地 `data/boss/resume/`。未上传图片时只能选择「仅发送招呼语」。

---

## AI 与推送配置

可以直接在页面「AI 配置」中填写，也可以在项目根目录创建 `.env`：

```dotenv
# 企业微信群机器人 Webhook（可选）
HOOK_URL=https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=your_webhook_key

# 兼容 OpenAI 接口的 API 地址
BASE_URL=https://api.openai.com

# API Key
API_KEY=your_api_key

# 模型名称
MODEL=gpt-5-nano
```

`API_KEY`、Webhook 地址、Cookie、简历图片都属于私密信息，不要提交到 Git 或发到公开场合。

---

## 目录结构

```text
GoodJob/
├── front/                       # Next.js 管理面板
│   ├── app/                     # 页面：boss / liepin / zhilian / 51job / ai-config
│   ├── components/              # UI 组件
│   ├── public/                  # Logo 与平台官方图标
│   └── scripts/copy-dist.mjs    # 构建产物复制到后端静态目录
├── src/main/java/com/goodjob/
│   ├── application/             # 配置、控制器、实体、服务
│   └── worker/                  # 各平台自动化执行器
├── src/test/                    # 单元测试
├── docs/                        # VitePress 文档站
├── screenshots/                 # README 截图
├── db/                          # 本地 SQLite 数据库（不提交）
├── data/                        # 本地图片简历等数据（不提交）
├── browser-data/                # 浏览器登录态（不提交）
├── build.gradle.kts
├── start.bat                    # Windows 一键启动
└── start-local.ps1              # PowerShell 启动脚本
```

---

## 测试

```bash
# Windows
.\gradlew.bat test

# macOS / Linux
./gradlew test
```

---

## 文档

- [项目介绍](docs/guide/introduction.md)
- [快速开始](docs/guide/quick-start.md)
- [配置详解](docs/guide/config.md)
- [AI 与推送](docs/guide/ai-and-push.md)
- [常见问题](docs/guide/faq.md)
- [更新日志](docs/guide/changelog.md)

---

## 赞赏支持

如果 GoodJob 对你有帮助，欢迎请作者喝杯咖啡（赞赏自愿，不影响使用）。

<p align="center">
  <img src="screenshots/reward-wechat.png" alt="微信赞赏码" width="240" />
  <img src="screenshots/reward-alipay.jpg" alt="支付宝赞赏码" width="240" />
</p>

---

## 开源协议

- 本项目采用 **PolyForm Noncommercial License 1.0.0** 开源，仅限个人非商业使用与学习交流，禁止商业转售、SaaS 化收费等行为，完整条款见 [LICENSE](LICENSE)。
- **任何商业用途都必须获得作者（rjxiaofj）的书面商业授权**，授权申请请通过 [GitHub Issues](https://github.com/rjxiaofj/GoodJob/issues) 联系。
- 本项目仅供技术研究与求职辅助，请遵守各招聘平台的用户协议，合理控制投递频率，因滥用导致的账号受限由使用者自行承担。

---

<p align="center">GoodJob · rjxiaofj · https://github.com/rjxiaofj/GoodJob</p>
