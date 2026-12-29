<!-- rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob -->
# 快速开始

## 1. 环境要求

| 组件 | 版本要求 | 说明 |
| :--- | :--- | :--- |
| 操作系统 | Windows 10/11 / macOS / Linux | 需要桌面图形环境用于扫码登录 |
| JDK | 21 及以上 | 推荐 Eclipse Temurin 21 |
| 构建工具 | Gradle 9.x | 项目自带 `gradlew`，无需单独安装 |
| Node.js | 20.19+ | 仅在重新构建前端时需要 |
| 浏览器 | Chrome / Chromium | 程序会自动匹配驱动 |

## 2. 获取源码

```bash
git clone https://github.com/rjxiaofj/GoodJob.git
cd GoodJob
```

## 3. 准备数据库

仓库不包含数据库文件，避免把个人登录态和投递记录提交到公开仓库。首次运行前请准备 `db/goodjob.db`：

```bash
mkdir -p db
# 将准备好的数据库文件放到 db/goodjob.db
```

数据库文件包含平台选项、配置、Cookie、黑名单和投递记录，升级代码时不要覆盖已有文件。

## 4. 启动

Windows 可以直接双击 `start.bat`，或在 PowerShell 中执行：

```powershell
.\start-local.ps1
```

也可以使用 Gradle Wrapper：

```bash
# Windows
.\gradlew.bat bootRun

# macOS / Linux
./gradlew bootRun
```

启动完成后访问：

- 管理面板：<http://127.0.0.1:6866>
- 后端接口：<http://127.0.0.1:9527>

首次启动会初始化 Playwright 驱动，耗时会长一点。

## 5. 前端开发模式

修改前端代码时，在 `front` 目录启动开发服务：

```bash
cd front
pnpm install
pnpm dev
```

构建并复制到后端静态目录：

```bash
cd front
node node_modules/next/dist/bin/next build
node scripts/copy-dist.mjs
```

## 6. 上传图片简历（可选）

进入 Boss 页面，在「图片简历」区域上传 JPG/PNG 图片，然后在「发送内容与顺序」中选择发送方式。
