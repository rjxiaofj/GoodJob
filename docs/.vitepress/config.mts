// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
import { defineConfig } from 'vitepress'

export default defineConfig({
  lang: 'zh-CN',
  title: 'GoodJob - 自动化求职投递管理系统',
  description: '本地运行的自动化求职投递管理系统，支持 Boss直聘、猎聘、智联招聘、前程无忧，内置 AI 智能打招呼、图片简历与岗位分析。',

  // GitHub Pages 使用仓库路径，本地开发使用根路径。
  base: process.env.DOCS_BASE || (process.env.GITHUB_ACTIONS ? '/GoodJob/' : '/'),
  lastUpdated: true,

  vite: {
    server: {
      watch: {
        ignored: ['**/dist/**', '**/.vitepress/dist/**']
      }
    }
  },

  head: [
    ['link', { rel: 'icon', href: '/logo.png' }],
    ['meta', { name: 'keywords', content: 'GoodJob, 找工作, 自动投简历, AI打招呼, Boss直聘, 猎聘, 智联招聘, 前程无忧, 求职工具' }]
  ],

  themeConfig: {
    logo: '/logo.png',
    siteTitle: 'GoodJob',

    search: {
      provider: 'local',
      options: {
        locales: {
          root: {
            translations: {
              button: {
                buttonText: '搜索文档',
                buttonAriaLabel: '搜索文档'
              },
              modal: {
                noResultsText: '无法找到相关结果',
                resetButtonTitle: '清除查询条件',
                footer: {
                  selectText: '选择',
                  navigateText: '切换',
                  closeText: '关闭'
                }
              }
            }
          }
        }
      }
    },

    nav: [
      { text: '首页', link: '/' },
      { text: '项目介绍', link: '/guide/introduction' },
      { text: '快速开始', link: '/guide/quick-start' },
      { text: '核心配置', link: '/guide/config' },
      { text: '常见问题', link: '/guide/faq' },
      {
        text: '更多',
        items: [
          { text: 'GitHub 仓库', link: 'https://github.com/rjxiaofj/GoodJob' },
          { text: '界面截图', link: '/guide/screenshots' },
          { text: '反馈与贡献', link: '/guide/community' },
          { text: '更新日志', link: '/guide/changelog' }
        ]
      }
    ],

    sidebar: [
      {
        text: '指南与入门',
        items: [
          { text: '项目介绍', link: '/guide/introduction' },
          { text: '快速开始', link: '/guide/quick-start' }
        ]
      },
      {
        text: '系统配置',
        items: [
          { text: '核心与平台配置', link: '/guide/config' },
          { text: 'AI 大模型与消息推送', link: '/guide/ai-and-push' }
        ]
      },
      {
        text: '进阶与运维',
        items: [
          { text: '常见问题与排错', link: '/guide/faq' },
          { text: '界面截图', link: '/guide/screenshots' },
          { text: '反馈与贡献', link: '/guide/community' },
          { text: '更新日志', link: '/guide/changelog' }
        ]
      }
    ],

    editLink: {
      pattern: 'https://github.com/rjxiaofj/GoodJob/edit/main/docs/:path',
      text: '在 GitHub 上编辑此页'
    },
    lastUpdated: {
      text: '最后更新于',
      formatOptions: {
        dateStyle: 'short',
        timeStyle: 'medium'
      }
    },

    socialLinks: [
      { icon: 'github', link: 'https://github.com/rjxiaofj/GoodJob' }
    ],

    footer: {
      message: 'Released under the PolyForm Noncommercial 1.0.0 License.',
      copyright: 'Copyright © 2026 GoodJob Contributors'
    },

    docFooter: {
      prev: '上一篇',
      next: '下一篇'
    },
    outline: {
      label: '页面导航',
      level: [2, 3]
    }
  }
})
