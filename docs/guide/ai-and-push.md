<!-- rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob -->
# AI 大模型与消息推送

## 1. AI 智能打招呼

GoodJob 会在抓取到岗位 JD 后，将个人介绍与岗位要求一起交给大模型，生成个性化的打招呼语。该能力目前仅用于 Boss直聘。

### 在页面配置

打开「AI 配置」页面，填写：

- 接口地址（兼容 OpenAI 接口协议，例如 `https://api.openai.com/v1` 或任意兼容服务）
- API Key
- 模型名称
- 个人介绍
- 提示词模板

可以配置多个厂商，并切换当前使用的厂商。

### 通过环境变量配置

也可以在项目根目录创建 `.env` 文件：

```dotenv
# 企业微信群机器人 Webhook（可选）
HOOK_URL=https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=your_wechat_robot_key

# 兼容 OpenAI 接口的 API 地址
BASE_URL=https://api.openai.com

# API Key
API_KEY=your_api_key

# 模型名称
MODEL=gpt-5-nano
```

> 示例中的 Key 和 Webhook 都是占位符，请替换成自己的值。不要把真实的 `API_KEY`、`HOOK_URL`、Cookie 提交到 Git 或发到公开场合。

## 2. 企业微信推送

1. 在企业微信中创建一个内部群。
2. 群设置 → 添加群机器人 → 新建机器人。
3. 复制 Webhook 地址，填入 `HOOK_URL` 或在页面配置。
4. 保存后运行一次任务，检查手机是否收到通知。

没有收到通知时，先检查 Webhook 地址是否正确，再查看运行日志。

## 3. 费用说明

AI 接口费用由所选服务商收取，与本项目无关。不同模型价格差异较大，请留意自己的用量。
