'use client'
// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob

import { useState, useEffect, useRef } from 'react'
import { createSSEWithBackoff } from '@/lib/sse'
import {
  BiSave,
  BiPlay,
  BiStop,
  BiLogOut,
  BiMessageRoundedDots,
  BiFilterAlt,
  BiBlock,
  BiPlus,
  BiX,
  BiErrorCircle,
} from 'react-icons/bi'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
import { Textarea } from '@/components/ui/textarea'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import AnalysisContent from '@/app/liepin/analysis/AnalysisContent'
import PageHeader from '@/app/components/PageHeader'
import { LiepinIcon } from '@/app/components/BrandIcons'
import { API_BASE } from '@/lib/api'

interface LiepinConfig {
  id?: number
  keywords?: string
  city?: string
  salaryCode?: string
  // 以下字段与后端 /api/liepin/config 对齐，均以逗号分隔字符串存储
  experience?: string
  degree?: string
  industry?: string
  scale?: string
  expectedSalary?: string
  blackCompanies?: string
  blackRecruiters?: string
  blackJobs?: string
  // 招呼语内容与是否启用 AI 生成招呼语
  sayHi?: string
  enableAI?: boolean
}

interface LiepinOption {
  id: number
  type: string
  name: string
  code: string
}

interface LiepinOptions {
  city: LiepinOption[]
}

// 黑名单字段类型
type BlacklistField = 'blackCompanies' | 'blackRecruiters' | 'blackJobs'

// 筛选标签字段类型
type TagField = 'experience' | 'degree' | 'scale'

// 职位筛选标签选项（与后端筛选字段取值保持一致）
const EXPERIENCE_OPTIONS = ['不限', '在校/应届', '1年以内', '1-3年', '3-5年', '5-10年', '10年以上']
const DEGREE_OPTIONS = ['不限', '大专', '本科', '硕士', '博士']
const SCALE_OPTIONS = ['不限', '0-20人', '20-99人', '100-499人', '500-999人', '1000-9999人', '10000人以上']

// 黑名单分组配置：字段、标题与输入框占位文案
const BLACKLIST_GROUPS: { field: BlacklistField; label: string; placeholder: string }[] = [
  { field: 'blackCompanies', label: '公司黑名单', placeholder: '输入公司名称' },
  { field: 'blackRecruiters', label: 'HR黑名单', placeholder: '输入 HR 名称' },
  { field: 'blackJobs', label: '岗位黑名单', placeholder: '输入岗位关键词' },
]

// 将逗号分隔字符串拆分为去空去重的标签数组（兼容中文逗号）
const parseTagList = (raw?: string): string[] => {
  if (!raw) return []
  const seen = new Set<string>()
  const result: string[] = []
  raw
    .replace(/，/g, ',')
    .split(',')
    .forEach((item) => {
      const value = item.trim()
      if (!value) return
      const key = value.toLowerCase()
      if (seen.has(key)) return
      seen.add(key)
      result.push(value)
    })
  return result
}

// 猎聘配置页：维护搜索关键词、城市、筛选条件、黑名单与招呼语，并控制自动投递启停
export default function LiepinPage() {
  const [config, setConfig] = useState<LiepinConfig>({
    keywords: '',
    city: '',
    experience: '',
    degree: '',
    industry: '',
    scale: '',
    expectedSalary: '',
    blackCompanies: '',
    blackRecruiters: '',
    blackJobs: '',
    sayHi: '',
    enableAI: false,
  })
  // 黑名单三个分组各自的输入框内容
  const [blacklistInputs, setBlacklistInputs] = useState<Record<BlacklistField, string>>({
    blackCompanies: '',
    blackRecruiters: '',
    blackJobs: '',
  })
  // 投递失败/警告提示条内容，为空时不展示
  const [deliveryNotice, setDeliveryNotice] = useState<string>('')
  const [options, setOptions] = useState<LiepinOptions>({
    city: [],
  })
  const [loading, setLoading] = useState(true)
  const [showSaveDialog, setShowSaveDialog] = useState(false)
  const [saveResult, setSaveResult] = useState<{ success: boolean; message: string } | null>(null)
  const [isCustomCity, setIsCustomCity] = useState(false) // 是否手动输入城市
  const [isLoggedIn, setIsLoggedIn] = useState(false)
  const [isDelivering, setIsDelivering] = useState(false)
  // 停止请求已发出、等待后端任务真正结束的过渡状态
  const [isStopping, setIsStopping] = useState(false)
  // 标记启动请求进行中，避免轮询早于启动响应覆盖按钮状态
  const startingRef = useRef(false)
  const [checkingLogin, setCheckingLogin] = useState(true)
  const [showLogoutDialog, setShowLogoutDialog] = useState(false)
  const [showLogoutResultDialog, setShowLogoutResultDialog] = useState(false)
  const [logoutResult, setLogoutResult] = useState<{ success: boolean; message: string } | null>(null)

  useEffect(() => {
    fetchAllData()

    // 确保在客户端环境且 EventSource 可用
    if (typeof window === 'undefined' || typeof EventSource === 'undefined') {
      console.warn('EventSource 不可用，无法连接SSE')
      setCheckingLogin(false)
      return
    }

    const client = createSSEWithBackoff(`${API_BASE}/api/jobs/login-status/stream`, {
      onOpen: () => {
        console.log('[SSE] 连接已打开')
      },
      onError: (e, attempt, delay) => {
        console.warn(`[SSE] 连接错误，准备第${attempt}次重连，延迟 ${delay}ms`, e)
        setCheckingLogin(false)
      },
      listeners: [
        {
          name: 'connected',
          handler: (event) => {
            try {
              const data = JSON.parse(event.data)
              setIsLoggedIn(data.liepinLoggedIn || false)
              setCheckingLogin(false)
            } catch (error) {
              console.error('[SSE] 解析连接消息失败:', error)
            }
          },
        },
        {
          name: 'login-status',
          handler: (event) => {
            try {
              const data = JSON.parse(event.data)
              if (data.platform === 'liepin') {
                setIsLoggedIn(data.isLoggedIn)
                setCheckingLogin(false)
              }
            } catch (error) {
              console.error('[SSE] 解析登录状态消息失败:', error)
            }
          },
        },
        { name: 'ping', handler: () => {} },
      ],
    })

    // 监听猎聘投递进度 SSE，捕获启动失败或运行中的 error/warning 消息并展示到顶部提示条
    const handleProgressEvent = (event: MessageEvent) => {
      try {
        const data = JSON.parse(event.data)
        if (data?.type === 'error' || data?.type === 'warning') {
          setDeliveryNotice(data.message || '投递失败，请检查登录状态或筛选配置')
          setIsDelivering(false)
          setIsStopping(false)
        } else if (/完成|结束|停止/.test(String(data?.message || ''))) {
          // 收到任务结束/停止消息时同步复位按钮状态
          setIsDelivering(false)
          setIsStopping(false)
        }
      } catch (error) {
        console.error('[SSE] 解析猎聘投递进度消息失败:', error)
      }
    }
    const progressClient = createSSEWithBackoff(`${API_BASE}/api/liepin/progress`, {
      onError: () => {
        // 进度连接异常不打断页面操作，由自动重连处理
      },
      listeners: [
        { name: 'progress', handler: handleProgressEvent },
        { name: 'message', handler: handleProgressEvent },
      ],
    })

    return () => {
      client.close()
      progressClient.close()
    }
  }, [])

  // 轮询后端投递状态：刷新页面或多标签页打开时同步按钮显示
  useEffect(() => {
    let cancelled = false
    const syncStatus = async () => {
      try {
        const res = await fetch(`${API_BASE}/api/liepin/status`)
        if (!res.ok) return
        const data = await res.json()
        if (cancelled) return
        // 启动请求进行中时跳过本轮，避免状态被旧结果覆盖
        if (startingRef.current) return
        const running = Boolean(data.isRunning)
        setIsDelivering(running)
        // 后端返回 stopping 时同步停止中状态；任务结束后两者同时复位
        if (data.stopping !== undefined) {
          setIsStopping(running && Boolean(data.stopping))
        } else if (!running) {
          setIsStopping(false)
        }
      } catch (error) {
        // 网络异常时忽略本轮轮询，等待下一轮自动恢复
      }
    }
    syncStatus()
    const timer = setInterval(syncStatus, 3000)
    return () => {
      cancelled = true
      clearInterval(timer)
    }
  }, [])

  // 将数据库中的 JSON 数组字符串转换为逗号分隔的可读字符串
  const parseKeywordsFromDb = (raw?: string): string => {
    if (!raw) return ''
    const t = raw.trim()
    if (t.startsWith('[') && t.endsWith(']')) {
      try {
        const arr = JSON.parse(t)
        if (Array.isArray(arr)) return arr.filter(Boolean).join(', ')
      } catch (e) {
        console.warn('解析关键词JSON失败，使用原值:', e)
      }
    }
    // 兼容逗号或中文逗号分隔的原始字符串
    return t.replace(/，/g, ',')
  }

  // 将输入的逗号分隔字符串转换为 JSON 数组字符串保存到数据库
  const serializeKeywordsForDb = (display?: string): string => {
    const raw = (display || '').trim()
    if (!raw) return '[]'
    const norm = raw.replace(/，/g, ',')
    const tokens = norm
      .split(',')
      .map((s) => s.trim())
      .filter((s) => s.length > 0)
    return JSON.stringify(tokens)
  }

  const fetchAllData = async () => {
    try {
      const response = await fetch(`${API_BASE}/api/liepin/config`)
      const data = await response.json()

      console.log('Fetched liepin data:', data)

      if (data.config) {
        const normalized = { ...data.config }
        normalized.keywords = parseKeywordsFromDb(data.config.keywords)
        // 规范化招呼语与 AI 开关（兼容后端返回布尔值、数字或字符串）
        normalized.sayHi = data.config.sayHi ?? ''
        const enableRaw = String(data.config.enableAI ?? '').trim().toLowerCase()
        normalized.enableAI = enableRaw === 'true' || enableRaw === '1' || enableRaw === 'on'
        // 规范化新增筛选与黑名单字段，避免受控输入出现 undefined
        normalized.experience = data.config.experience ?? ''
        normalized.degree = data.config.degree ?? ''
        normalized.industry = data.config.industry ?? ''
        normalized.scale = data.config.scale ?? ''
        // 薪资唯一来源为期望薪资：expectedSalary 为空时用历史 salaryCode 回显（5$15 -> 5-15）
        const expectedRaw = String(data.config.expectedSalary ?? '').trim()
        const legacySalaryCode = String(data.config.salaryCode ?? '').trim()
        normalized.expectedSalary = expectedRaw || (legacySalaryCode ? legacySalaryCode.replace(/\$/g, '-') : '')
        normalized.blackCompanies = data.config.blackCompanies ?? ''
        normalized.blackRecruiters = data.config.blackRecruiters ?? ''
        normalized.blackJobs = data.config.blackJobs ?? ''
        setConfig(normalized)
        // 检查当前城市是否在选项列表中
        if (data.options?.city && data.config.city) {
          const cityExists = data.options.city.some((c: LiepinOption) => c.name === data.config.city || c.code === data.config.city)
          setIsCustomCity(!cityExists)
        }
      }
      if (data.options) {
        setOptions(data.options)
      }
    } catch (error) {
      console.error('Failed to fetch liepin data:', error)
    } finally {
      setLoading(false)
    }
  }

  const handleSave = async () => {
    try {
      // 显式携带招呼语、AI 开关与筛选/黑名单字段，确保后端完整持久化
      const expectedSalary = String(config.expectedSalary ?? '').trim()
      // 保存时将期望薪资同步归一化写入 salaryCode（5-15 -> 5$15），前后端只维护这一份薪资值
      const salaryCode = expectedSalary ? expectedSalary.replace(/-/g, '$') : ''
      const payload = {
        ...config,
        keywords: serializeKeywordsForDb(config.keywords),
        salaryCode,
        experience: config.experience ?? '',
        degree: config.degree ?? '',
        industry: config.industry ?? '',
        scale: config.scale ?? '',
        expectedSalary,
        blackCompanies: config.blackCompanies ?? '',
        blackRecruiters: config.blackRecruiters ?? '',
        blackJobs: config.blackJobs ?? '',
        sayHi: config.sayHi ?? '',
        enableAI: Boolean(config.enableAI),
      }
      const response = await fetch(`${API_BASE}/api/liepin/config`, {
        method: 'PUT',
        headers: {
          'Content-Type': 'application/json',
        },
        body: JSON.stringify(payload),
      })

      if (response.ok) {
        // 统一保存 Cookie（Liepin）
        try {
          await fetch(`${API_BASE}/api/cookie/save?platform=liepin`, { method: 'POST' })
        } catch (e) {
          console.warn('保存 Cookie 失败（Liepin）:', e)
        }

        fetchAllData()
        setSaveResult({ success: true, message: '保存成功，配置与Cookie已更新。' })
        setShowSaveDialog(true)
      } else {
        console.warn('保存失败：后端返回非 2xx 状态')
        setSaveResult({ success: false, message: '保存失败：后端返回异常状态。' })
        setShowSaveDialog(true)
      }
    } catch (error) {
      console.error('Failed to save config:', error)
      setSaveResult({ success: false, message: '保存失败：网络或服务异常。' })
      setShowSaveDialog(true)
    }
  }

  // 切换筛选标签：选「不限」与其他选项互斥，结果以逗号分隔写回配置
  const toggleTagOption = (field: TagField, option: string) => {
    const current = parseTagList(config[field])
    let next: string[]
    if (option === '不限') {
      // 再次点击「不限」取消选择，否则仅保留「不限」
      next = current.length === 1 && current[0] === '不限' ? [] : ['不限']
    } else {
      const withoutUnlimited = current.filter((item) => item !== '不限')
      next = withoutUnlimited.includes(option)
        ? withoutUnlimited.filter((item) => item !== option)
        : [...withoutUnlimited, option]
    }
    setConfig((prev) => ({ ...prev, [field]: next.join(',') }))
  }

  // 向指定黑名单分组添加条目：去空、去重并写回逗号分隔字符串
  const handleAddBlacklistTag = (field: BlacklistField) => {
    const value = blacklistInputs[field].trim()
    if (!value) return
    const list = parseTagList(config[field])
    const exists = list.some((item) => item.toLowerCase() === value.toLowerCase())
    if (!exists) {
      setConfig((prev) => ({ ...prev, [field]: [...list, value].join(',') }))
    }
    setBlacklistInputs((prev) => ({ ...prev, [field]: '' }))
  }

  // 从指定黑名单分组移除条目
  const handleRemoveBlacklistTag = (field: BlacklistField, value: string) => {
    const list = parseTagList(config[field]).filter((item) => item !== value)
    setConfig((prev) => ({ ...prev, [field]: list.join(',') }))
  }

  const handleStartDelivery = async () => {
    startingRef.current = true
    try {
      setIsDelivering(true)
      setIsStopping(false)
      setDeliveryNotice('')
      const response = await fetch(`${API_BASE}/api/liepin/start`, {
        method: 'POST',
      })
      const data = await response.json().catch(() => ({}))

      if (response.ok && data.success) {
        // 启动成功：进度与异常通过 SSE 推送
      } else {
        // 启动失败：在页面顶部提示条展示具体原因，并复位投递状态
        console.warn('启动失败：', data.message)
        setDeliveryNotice(data.message || `启动投递失败（HTTP ${response.status}）`)
        setIsDelivering(false)
      }
    } catch (error) {
      console.error('Failed to start delivery:', error)
      setDeliveryNotice(`无法连接后端服务（${API_BASE}），请确认服务已启动`)
      setIsDelivering(false)
    } finally {
      startingRef.current = false
    }
  }

  const handleStopDelivery = async () => {
    // 立即进入停止中状态，防止后端收尾期间重复点击
    setIsStopping(true)
    try {
      const response = await fetch(`${API_BASE}/api/liepin/stop`, {
        method: 'POST',
      })
      const data = await response.json().catch(() => ({}))

      if (!response.ok || !data.success) {
        // 后端返回未在运行（如 400）时直接复位按钮
        console.warn('停止失败：', data.message)
        setIsDelivering(false)
        setIsStopping(false)
      }
      // 停止成功时保持停止中，等待 /status 轮询或 SSE 确认任务结束
    } catch (error) {
      console.error('Failed to stop delivery:', error)
      // 网络异常无法确认运行状态，直接复位避免按钮卡在停止中
      setIsDelivering(false)
      setIsStopping(false)
    }
  }

  const triggerLogout = async () => {
    try {
      const response = await fetch(`${API_BASE}/api/liepin/logout`, { method: 'POST' })
      const data = await response.json()
      if (data.success) {
        setIsLoggedIn(false)
        setIsDelivering(false)
        setIsStopping(false)
        console.info('已退出登录，数据库Cookie已置空')
        setLogoutResult({ success: true, message: '已退出登录，Cookie已清空。' })
        setShowLogoutResultDialog(true)
      } else {
        console.warn('退出登录失败：', data.message)
        setLogoutResult({ success: false, message: `退出登录失败：${data.message || '服务返回异常。'}` })
        setShowLogoutResultDialog(true)
      }
    } catch (error) {
      console.error('Failed to logout:', error)
      setLogoutResult({ success: false, message: '退出登录失败：网络或服务异常。' })
      setShowLogoutResultDialog(true)
    }
  }

  if (loading) {
    return <div className="flex items-center justify-center h-screen">加载中...</div>
  }

  return (
    <div className="space-y-6">
      <PageHeader
        icon={<LiepinIcon />}
        title="猎聘配置"
        brand="liepin"
        actions={
          <div className="flex flex-wrap items-center gap-2">
            {checkingLogin ? (
              <Button size="sm" variant="outline" disabled>
                <BiPlay /> 检查登录中...
              </Button>
            ) : !isLoggedIn ? (
              <Button size="sm" variant="outline" disabled>
                <BiPlay /> 请先登录猎聘
              </Button>
            ) : isDelivering ? (
              <Button onClick={handleStopDelivery} size="sm" variant="destructive" disabled={isStopping}>
                <BiStop /> {isStopping ? '停止中...' : '停止投递'}
              </Button>
            ) : (
              <Button onClick={handleStartDelivery} size="sm" variant="liepin">
                <BiPlay /> 开始投递
              </Button>
            )}
            <Button
              onClick={() => setShowLogoutDialog(true)}
              size="sm"
              variant="outline"
              className="border-red-200 text-red-600 hover:bg-red-50 hover:text-red-700 dark:border-red-900/60 dark:text-red-400 dark:hover:bg-red-950/30"
            >
              <BiLogOut /> 退出登录
            </Button>
            <Button onClick={handleSave} size="sm">
              <BiSave /> 保存配置
            </Button>
          </div>
        }
      />

      {/* 投递失败/警告提示条 */}
      {deliveryNotice && (
        <div
          role="alert"
          className="flex items-start justify-between gap-3 rounded-md border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-400"
        >
          <div className="flex min-w-0 items-start gap-2">
            <BiErrorCircle className="mt-0.5 h-4 w-4 shrink-0" />
            <span className="break-words">{deliveryNotice}</span>
          </div>
          <button
            type="button"
            onClick={() => setDeliveryNotice('')}
            aria-label="关闭提示"
            className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded text-red-500 transition-colors hover:bg-red-100 dark:hover:bg-red-950/50"
          >
            <BiX className="h-4 w-4" />
          </button>
        </div>
      )}

      <Tabs defaultValue="config" className="w-full">
        <TabsList className="grid w-full grid-cols-2">
          <TabsTrigger value="config">平台配置</TabsTrigger>
          <TabsTrigger value="analytics">投递分析</TabsTrigger>
        </TabsList>

        <TabsContent value="config" className="space-y-6 mt-6">
        {/* 搜索配置 */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <LiepinIcon className="h-4 w-4 shrink-0 text-muted-foreground" />
              搜索配置
            </CardTitle>
          </CardHeader>
          <CardContent>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
              <div className="space-y-2">
                <Label htmlFor="keywords">搜索关键词</Label>
                <Input
                  id="keywords"
                  value={config.keywords || ''}
                  onChange={(e) => setConfig({ ...config, keywords: e.target.value })}
                  placeholder="例如：大模型, Python, Golang"
                />
              </div>

              <div className="space-y-2">
                <div className="flex items-center justify-between">
                  <Label htmlFor="city">工作城市</Label>
                  <button
                    type="button"
                    onClick={() => {
                      setIsCustomCity(!isCustomCity)
                      if (!isCustomCity) {
                        // 切换到手动输入时，清空当前值
                        setConfig({ ...config, city: '' })
                      }
                    }}
                    className="text-xs text-primary hover:underline"
                  >
                    {isCustomCity ? '从列表选择' : '手动输入'}
                  </button>
                </div>
                {isCustomCity ? (
                  <Input
                    id="city"
                    value={config.city || ''}
                    onChange={(e) => setConfig({ ...config, city: e.target.value })}
                    placeholder="请输入城市码，例如：410"
                  />
                ) : (
                  <Select
                    id="city"
                    value={config.city || ''}
                    onChange={(e) => setConfig({ ...config, city: e.target.value })}
                  >
                    <option value="">请选择城市</option>
                    {options.city.map((city) => (
                      <option key={city.id} value={city.name}>
                        {city.name}
                      </option>
                    ))}
                  </Select>
                )}
              </div>
            </div>
          </CardContent>
        </Card>

        {/* 职位筛选 */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <BiFilterAlt className="h-4 w-4 shrink-0 text-muted-foreground" />
              职位筛选
            </CardTitle>
          </CardHeader>
          <CardContent>
            <div className="space-y-5">
              {/* 工作经验 */}
              <div className="space-y-2">
                <Label>工作经验</Label>
                <div className="flex flex-wrap gap-2">
                  {EXPERIENCE_OPTIONS.map((option) => {
                    const selected = parseTagList(config.experience).includes(option)
                    return (
                      <button
                        key={option}
                        type="button"
                        aria-pressed={selected}
                        onClick={() => toggleTagOption('experience', option)}
                        className={`rounded-md border px-2.5 py-1 text-xs font-medium transition-colors ${
                          selected
                            ? 'border-zinc-900 bg-zinc-900 text-white dark:border-zinc-100 dark:bg-zinc-100 dark:text-zinc-900'
                            : 'border-border bg-background text-foreground hover:bg-accent'
                        }`}
                      >
                        {option}
                      </button>
                    )
                  })}
                </div>
              </div>

              {/* 学历要求 */}
              <div className="space-y-2">
                <Label>学历要求</Label>
                <div className="flex flex-wrap gap-2">
                  {DEGREE_OPTIONS.map((option) => {
                    const selected = parseTagList(config.degree).includes(option)
                    return (
                      <button
                        key={option}
                        type="button"
                        aria-pressed={selected}
                        onClick={() => toggleTagOption('degree', option)}
                        className={`rounded-md border px-2.5 py-1 text-xs font-medium transition-colors ${
                          selected
                            ? 'border-zinc-900 bg-zinc-900 text-white dark:border-zinc-100 dark:bg-zinc-100 dark:text-zinc-900'
                            : 'border-border bg-background text-foreground hover:bg-accent'
                        }`}
                      >
                        {option}
                      </button>
                    )
                  })}
                </div>
              </div>

              {/* 公司规模 */}
              <div className="space-y-2">
                <Label>公司规模</Label>
                <div className="flex flex-wrap gap-2">
                  {SCALE_OPTIONS.map((option) => {
                    const selected = parseTagList(config.scale).includes(option)
                    return (
                      <button
                        key={option}
                        type="button"
                        aria-pressed={selected}
                        onClick={() => toggleTagOption('scale', option)}
                        className={`rounded-md border px-2.5 py-1 text-xs font-medium transition-colors ${
                          selected
                            ? 'border-zinc-900 bg-zinc-900 text-white dark:border-zinc-100 dark:bg-zinc-100 dark:text-zinc-900'
                            : 'border-border bg-background text-foreground hover:bg-accent'
                        }`}
                      >
                        {option}
                      </button>
                    )
                  })}
                </div>
              </div>

              {/* 期望薪资与期望行业 */}
              <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                <div className="space-y-2">
                  <Label htmlFor="expectedSalary">期望薪资（K）</Label>
                  <Input
                    id="expectedSalary"
                    value={config.expectedSalary || ''}
                    onChange={(e) => setConfig({ ...config, expectedSalary: e.target.value })}
                    placeholder="例如：5-15"
                  />
                </div>
                <div className="space-y-2">
                  <Label htmlFor="industry">期望行业</Label>
                  <Input
                    id="industry"
                    value={config.industry || ''}
                    onChange={(e) => setConfig({ ...config, industry: e.target.value })}
                    placeholder="例如：互联网,人工智能"
                  />
                </div>
              </div>
            </div>
          </CardContent>
        </Card>

        {/* 黑名单管理 */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <BiBlock className="h-4 w-4 shrink-0 text-muted-foreground" />
              黑名单管理
            </CardTitle>
          </CardHeader>
          <CardContent>
            <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
              {BLACKLIST_GROUPS.map((group) => {
                const items = parseTagList(config[group.field])
                return (
                  <div key={group.field} className="space-y-3 rounded-lg border bg-muted/20 p-3">
                    <div className="flex items-center gap-2 text-sm font-medium text-foreground">
                      <span>{group.label}</span>
                      <span className="rounded bg-muted px-1.5 py-0.5 text-xs font-normal text-muted-foreground">
                        {items.length}
                      </span>
                    </div>
                    <div className="flex items-center gap-2">
                      <Input
                        value={blacklistInputs[group.field]}
                        onChange={(e) =>
                          setBlacklistInputs((prev) => ({ ...prev, [group.field]: e.target.value }))
                        }
                        onKeyDown={(e) => {
                          // 回车快捷添加
                          if (e.key === 'Enter') {
                            e.preventDefault()
                            handleAddBlacklistTag(group.field)
                          }
                        }}
                        placeholder={group.placeholder}
                        className="h-8 text-xs"
                      />
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        className="h-8 shrink-0 px-2"
                        onClick={() => handleAddBlacklistTag(group.field)}
                        aria-label={`添加${group.label}`}
                      >
                        <BiPlus />
                      </Button>
                    </div>
                    {items.length === 0 ? (
                      <div className="rounded-md border border-dashed border-border px-2 py-3 text-center text-xs text-muted-foreground">
                        暂无
                      </div>
                    ) : (
                      <div className="flex flex-wrap gap-1.5">
                        {items.map((item) => (
                          <span
                            key={item}
                            className="inline-flex max-w-full items-center gap-1 rounded-md border border-border bg-background px-2 py-0.5 text-xs text-foreground"
                          >
                            <span className="truncate">{item}</span>
                            <button
                              type="button"
                              onClick={() => handleRemoveBlacklistTag(group.field, item)}
                              aria-label={`删除${group.label}：${item}`}
                              className="inline-flex h-3.5 w-3.5 shrink-0 items-center justify-center rounded text-muted-foreground transition-colors hover:bg-muted hover:text-foreground"
                            >
                              <BiX className="h-3 w-3" />
                            </button>
                          </span>
                        ))}
                      </div>
                    )}
                  </div>
                )
              })}
            </div>
          </CardContent>
        </Card>

        {/* 招呼语设置 */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <BiMessageRoundedDots className="h-4 w-4 shrink-0 text-muted-foreground" />
              招呼语设置
            </CardTitle>
          </CardHeader>
          <CardContent>
            <div className="space-y-4">
              <div className="space-y-2 rounded-lg border bg-muted/20 p-4">
                <Label htmlFor="sayHi">自定义打招呼语</Label>
                <Textarea
                  id="sayHi"
                  rows={4}
                  value={config.sayHi ?? ''}
                  onChange={(e) => setConfig({ ...config, sayHi: e.target.value })}
                  placeholder="请输入你的自我介绍和求职意向"
                  className="min-h-[110px] resize-y"
                />
              </div>
              <div className="flex flex-col gap-4 rounded-lg border bg-muted/20 p-4 sm:flex-row sm:items-center sm:justify-between">
                <Label htmlFor="enableAI" className="text-base font-medium">
                  启用 AI 生成招呼语
                </Label>
                {/* 黑白极简开关，与 Boss 页保持一致 */}
                <button
                  id="enableAI"
                  type="button"
                  role="switch"
                  aria-checked={Boolean(config.enableAI)}
                  aria-label="启用 AI 生成招呼语"
                  onClick={() => setConfig({ ...config, enableAI: !config.enableAI })}
                  className={`relative inline-flex h-7 w-12 shrink-0 cursor-pointer items-center rounded-full border-2 border-transparent transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary focus-visible:ring-offset-2 ${
                    config.enableAI ? 'bg-primary' : 'bg-muted-foreground/40'
                  }`}
                >
                  <span
                    aria-hidden="true"
                    className={`pointer-events-none block h-5 w-5 rounded-full bg-background shadow-lg ring-0 transition-transform ${
                      config.enableAI ? 'translate-x-5' : 'translate-x-0.5'
                    }`}
                  />
                </button>
              </div>
            </div>
          </CardContent>
        </Card>
        </TabsContent>

        <TabsContent value="analytics" className="space-y-6 mt-6">
          <AnalysisContent />
        </TabsContent>
      </Tabs>

      {/* 退出确认弹框 */}
      {showLogoutDialog && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 dark:bg-black/60">
          <div className="w-full max-w-sm rounded-lg border border-border bg-card shadow-lg">
            <Card className="border-0 shadow-none">
              <CardHeader className="pb-2">
                <CardTitle className="flex items-center gap-2 text-base">
                  <BiLogOut className="h-4 w-4 shrink-0 text-red-500" />
                  确认退出登录
                </CardTitle>
              </CardHeader>
              <CardContent className="pt-0">
                <p className="mb-4 text-sm text-muted-foreground">退出后将清除Cookie并切换为未登录状态。</p>
                <div className="flex justify-end gap-2">
                  <Button
                    variant="outline"
                    onClick={() => setShowLogoutDialog(false)}
                  >
                    取消
                  </Button>
                  <Button
                    variant="destructive"
                    onClick={async () => {
                      await triggerLogout()
                      setShowLogoutDialog(false)
                    }}
                  >
                    确认退出
                  </Button>
                </div>
              </CardContent>
            </Card>
          </div>
        </div>
      )}

      {/* 退出登录结果弹框 */}
      {showLogoutResultDialog && logoutResult && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 dark:bg-black/60" role="dialog" aria-modal="true">
          <div className="w-full max-w-sm rounded-lg border border-border bg-card shadow-lg">
            <Card className="border-0 shadow-none">
              <CardHeader className="pb-2">
                <CardTitle className="flex items-center gap-2 text-base">
                  <BiLogOut className={`h-4 w-4 shrink-0 ${logoutResult.success ? 'text-emerald-600' : 'text-red-500'}`} />
                  {logoutResult.success ? '退出登录成功' : '退出登录失败'}
                </CardTitle>
              </CardHeader>
              <CardContent className="pt-0">
                <p className="mb-4 text-sm text-muted-foreground">{logoutResult.message}</p>
                <div className="flex justify-end gap-2">
                  <Button onClick={() => setShowLogoutResultDialog(false)}>
                    知道了
                  </Button>
                </div>
              </CardContent>
            </Card>
          </div>
        </div>
      )}

      {/* 保存结果弹框 */}
      {showSaveDialog && saveResult && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 dark:bg-black/60" role="dialog" aria-modal="true">
          <div className="w-full max-w-sm rounded-lg border border-border bg-card shadow-lg">
            <Card className="border-0 shadow-none">
              <CardHeader className="pb-2">
                <CardTitle className="flex items-center gap-2 text-base">
                  <BiSave className={`h-4 w-4 shrink-0 ${saveResult.success ? 'text-emerald-600' : 'text-red-500'}`} />
                  {saveResult.success ? '保存成功' : '保存失败'}
                </CardTitle>
              </CardHeader>
              <CardContent className="pt-0">
                <p className="mb-4 text-sm text-muted-foreground">{saveResult.message}</p>
                <div className="flex justify-end gap-2">
                  <Button onClick={() => setShowSaveDialog(false)}>
                    知道了
                  </Button>
                </div>
              </CardContent>
            </Card>
          </div>
        </div>
      )}
    </div>
  )
}
