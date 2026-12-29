---
layout: home

hero:
  name: "GoodJob"
  text: "让 AI 替你海投简历"
  tagline: "本地运行的自动化求职投递管理系统<br>AI 智能打招呼 · 图片简历 · 岗位分析 · 实时日志"
  actions:
    - theme: brand
      text: 5 分钟快速上手
      link: /guide/quick-start
    - theme: alt
      text: GitHub 仓库
      link: https://github.com/rjxiaofj/GoodJob

features:
  - icon: 🌐
    title: 多平台覆盖
    details: 支持 Boss直聘、猎聘、前程无忧与智联招聘；智联暂未维护，后续会维护。
  - icon: 🤖
    title: AI 智能打招呼
    details: 接入兼容 OpenAI 接口协议的大模型，结合个人介绍与岗位 JD 生成打招呼语，也支持固定话术。
  - icon: 🖼️
    title: 图片简历与发送顺序
    details: 在 Boss 页面直接上传图片简历，可自由选择只发招呼语、只发简历、先简历后招呼语或先招呼语后简历。
  - icon: 🛡️
    title: 智能过滤与黑名单
    details: 按城市、薪资、经验、学历、HR 活跃度筛选岗位，不合适的企业自动加入本地黑名单。
  - icon: 📱
    title: 实时消息推送
    details: 支持企业微信群机器人 Webhook，投递进度和每日统计推送到手机。
  - icon: 💾
    title: 本地数据持久化
    details: 配置、Cookie、黑名单和投递记录全部保存在本地 SQLite，不上传云端。
---
<!-- rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob -->

## 界面预览

![Boss 配置](images/boss-config.jpg)

[浏览全部界面截图](/guide/screenshots) · [了解完整功能](/guide/introduction)

::: warning 使用前先了解
**Boss直聘、猎聘、前程无忧**正常维护；**智联招聘**暂未维护，后续会维护。建议在本机网络运行，不要部署到云服务器；非商业使用免费，AI 接口费用由所选服务商收取。
:::

## 三步启动

```bash
# 1. 克隆仓库
git clone https://github.com/rjxiaofj/GoodJob.git
cd GoodJob

# 2. 准备数据库文件并放到 db/goodjob.db
mkdir -p db

# 3. 启动项目
./gradlew bootRun
```

启动后访问 `http://127.0.0.1:6866`，配置城市、关键词和 AI Key 后即可开始投递。详细步骤见 [快速开始](/guide/quick-start)。
