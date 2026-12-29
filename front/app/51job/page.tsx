'use client'
// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob

import { useState, useEffect, useRef } from 'react'
import { createSSEWithBackoff } from '@/lib/sse'
import {
  BiLogOut,
  BiSave,
  BiPlay,
  BiStop,
  BiMessageRoundedDots,
  BiFilterAlt,
  BiSearch,
  BiBuilding,
  BiBriefcase,
  BiPlus,
  BiX,
  BiErrorCircle,
  BiCheckCircle,
  BiInfoCircle,
} from 'react-icons/bi'
import { ChevronDown } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
import { Textarea } from '@/components/ui/textarea'
import PageHeader from '@/app/components/PageHeader'
import { Job51Icon } from '@/app/components/BrandIcons'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import AnalysisContent from '@/app/51job/analysis/AnalysisContent'
import { API_BASE } from '@/lib/api'

interface Job51Config {
  id?: number
  keywords?: string
  jobArea?: string
  salary?: string // 存储JSON数组字符串，如 ["03","04","05"]
  // 职位筛选条件（均以逗号分隔存储，与后端 /api/51job/config 对齐）
  experience?: string // 工作经验，如 应届生,1-3年
  degree?: string // 学历要求，如 本科,硕士
  industry?: string // 期望行业，如 互联网,人工智能
  scale?: string // 公司规模，如 100-499人,500-999人
  expectedSalary?: string // 期望月薪区间（K），如 10-25
  // 黑名单（逗号分隔存储）
  blackCompanies?: string // 公司黑名单
  blackRecruiters?: string // HR 黑名单
  blackJobs?: string // 岗位黑名单
  // 招呼语内容与是否启用 AI 生成招呼语
  sayHi?: string
  enableAI?: boolean
}

interface Job51Option { name: string; code: string }
interface Job51Options { jobArea: Job51Option[]; salary: Job51Option[] }

// 薪资选择状态（用于多选）
const MAX_SALARY_SELECTIONS = 5

// 职位筛选多选标签选项
const EXPERIENCE_OPTIONS = ['不限', '在校/应届', '1年以内', '1-3年', '3-5年', '5-10年', '10年以上']
const DEGREE_OPTIONS = ['不限', '大专', '本科', '硕士', '博士']
const SCALE_OPTIONS = ['不限', '少于50人', '50-150人', '150-500人', '500-1000人', '1000-5000人', '5000-10000人', '10000人以上']

// 黑名单分组配置：字段、输入状态键、标题与占位文案
type BlacklistField = 'blackCompanies' | 'blackRecruiters' | 'blackJobs'
type BlacklistInputKey = 'companies' | 'recruiters' | 'jobs'
const BLACKLIST_GROUPS: Array<{
  field: BlacklistField
  inputKey: BlacklistInputKey
  label: string
  placeholder: string
  icon: typeof BiBuilding
}> = [
  { field: 'blackCompanies', inputKey: 'companies', label: '公司黑名单', placeholder: '输入公司名称', icon: BiBuilding },
  { field: 'blackRecruiters', inputKey: 'recruiters', label: 'HR黑名单', placeholder: '输入 HR 名称', icon: BiSearch },
  { field: 'blackJobs', inputKey: 'jobs', label: '岗位黑名单', placeholder: '输入岗位关键词', icon: BiBriefcase },
]

// 投递状态提示条类型
interface DeliveryStatus {
  type: 'info' | 'success' | 'warning' | 'error'
  message: string
}

// 51job 配置页：维护搜索关键词、城市区域与薪资多选范围，并控制自动投递启停
export default function Job51Page() {
  const API = process.env.API_BASE_URL || `${API_BASE}`
  const [isLoggedIn, setIsLoggedIn] = useState(false)
  const [isDelivering, setIsDelivering] = useState(false)
  // 停止请求已发出、等待后端任务真正结束的过渡状态
  const [isStopping, setIsStopping] = useState(false)
  // 标记启动请求进行中，避免轮询早于启动响应覆盖按钮状态
  const startingRef = useRef(false)
  const [checkingLogin, setCheckingLogin] = useState(true)
  const [showLogoutDialog, setShowLogoutDialog] = useState(false)
  const [showSaveDialog, setShowSaveDialog] = useState(false)
  const [saveResult, setSaveResult] = useState<{ success: boolean; message: string } | null>(null)
  const [showLogoutResultDialog, setShowLogoutResultDialog] = useState(false)
  const [logoutResult, setLogoutResult] = useState<{ success: boolean; message: string } | null>(null)

  const [config, setConfig] = useState<Job51Config>({
    keywords: '',
    jobArea: '',
    salary: '',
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
  const [options, setOptions] = useState<Job51Options>({ jobArea: [], salary: [] })
  const [loadingConfig, setLoadingConfig] = useState(true)
  const [isCustomArea, setIsCustomArea] = useState(false)
  const [backendAvailable, setBackendAvailable] = useState(false)
  const [cookieSavedAfterLogin, setCookieSavedAfterLogin] = useState(false)
  // 薪资多选状态：存储选中的code数组
  const [selectedSalaries, setSelectedSalaries] = useState<string[]>([])
  // 薪资下拉面板开关状态
  const [salaryDropdownOpen, setSalaryDropdownOpen] = useState(false)
  // 黑名单输入框内容（按分组分别维护）
  const [blackInputs, setBlackInputs] = useState<Record<BlacklistInputKey, string>>({
    companies: '',
    recruiters: '',
    jobs: '',
  })
  // 页面顶部投递状态提示条（error / warning / 完成消息）
  const [deliveryStatus, setDeliveryStatus] = useState<DeliveryStatus | null>(null)

  useEffect(() => {
    if (!backendAvailable) {
      setCheckingLogin(false)
      return
    }
    console.log('[51job] useEffect 开始执行')
    console.log('[51job] window:', typeof window)
    console.log('[51job] EventSource:', typeof EventSource)

    if (typeof window === 'undefined' || typeof EventSource === 'undefined') {
      console.warn('[51job] EventSource 不可用，无法连接SSE')
      setCheckingLogin(false)
      return
    }

    const client = createSSEWithBackoff(`${API}/api/jobs/login-status/stream`, {
      onOpen: () => {
        console.log('[51job SSE] 连接已打开')
      },
      onError: (e, attempt, delay) => {
        console.warn(`[51job SSE] 连接错误，准备第${attempt}次重连，延迟 ${delay}ms`, e)
        setCheckingLogin(false)
      },
      listeners: [
        {
          name: 'connected',
          handler: (event) => {
            console.log('[51job SSE] 收到 connected 事件:', event.data)
            try {
              const data = JSON.parse(event.data)
              setIsLoggedIn(data.job51LoggedIn || false)
              if (data.job51LoggedIn && !cookieSavedAfterLogin) {
                fetch(`${API}/api/cookie/save?platform=51job`, { method: 'POST' }).catch(() => {})
                setCookieSavedAfterLogin(true)
              }
              setCheckingLogin(false)
            } catch (error) {
              console.error('[51job SSE] 解析连接消息失败:', error)
            }
          },
        },
        {
          name: 'login-status',
          handler: (event) => {
            try {
              const data = JSON.parse(event.data)
              if (data.platform === '51job') {
                setIsLoggedIn(data.isLoggedIn)
                if (data.isLoggedIn && !cookieSavedAfterLogin) {
                  fetch(`${API}/api/cookie/save?platform=51job`, { method: 'POST' }).catch(() => {})
                  setCookieSavedAfterLogin(true)
                }
                setCheckingLogin(false)
              }
            } catch (error) {
              console.error('[51job SSE] 解析登录状态消息失败:', error)
            }
          },
        },
        {
          name: 'ping',
          handler: () => {
            // 心跳事件，无需处理
          },
        },
      ],
    })

    return () => {
      console.log('[51job SSE] 关闭SSE连接')
      client.close()
    }
  }, [backendAvailable])

  // 监听 51job 投递进度消息（SSE），错误、警告或完成时在页面顶部展示状态提示条
  useEffect(() => {
    if (!backendAvailable) return
    if (typeof window === 'undefined' || typeof EventSource === 'undefined') return

    const client = createSSEWithBackoff(`${API}/api/51job/stream`, {
      onError: () => {
        // 连接异常由退避重连处理，不覆盖当前提示
      },
      listeners: [
        {
          name: 'progress',
          handler: (event) => {
            try {
              const data = JSON.parse(event.data) as { type?: string; message?: string }
              const type = String(data?.type || '').toLowerCase()
              const message = String(data?.message || '').trim()
              if (!message) return
              // 仅在错误、警告或完成消息时展示状态提示条
              if (type === 'error' || type === 'warning' || type === 'success') {
                setDeliveryStatus({ type, message })
              }
              // 发生错误或任务完成/结束时自动恢复投递按钮
              const isFinished = type === 'error' || type === 'success' || /完成|结束|停止|失败/.test(message)
              if (isFinished) {
                setIsDelivering(false)
                setIsStopping(false)
              }
            } catch (error) {
              console.warn('[51job SSE] 解析投递进度消息失败:', error)
            }
          },
        },
        { name: 'connected', handler: () => {} },
        { name: 'ping', handler: () => {} },
      ],
    })

    return () => {
      client.close()
    }
  }, [backendAvailable])

  // 轮询后端投递状态：刷新页面或多标签页打开时同步按钮显示
  useEffect(() => {
    let cancelled = false
    const syncStatus = async () => {
      try {
        const res = await fetch(`${API}/api/51job/status`)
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
  }, [API])

  // 点击外部关闭薪资下拉面板
  useEffect(() => {
    const handleClickOutside = (event: MouseEvent) => {
      const target = event.target as HTMLElement
      // 如果点击的不是薪资下拉框或其子元素，则关闭
      if (!target.closest('.salary-dropdown-container')) {
        setSalaryDropdownOpen(false)
      }
    }

    if (salaryDropdownOpen) {
      document.addEventListener('mousedown', handleClickOutside)
    }

    return () => {
      document.removeEventListener('mousedown', handleClickOutside)
    }
  }, [salaryDropdownOpen])

  // 解析/序列化关键词（与猎聘保持一致）
  const parseKeywordsFromDb = (raw?: string): string => {
    if (!raw) return ''
    const t = raw.trim()
    if (t.startsWith('[') && t.endsWith(']')) {
      try {
        const arr = JSON.parse(t)
        if (Array.isArray(arr)) return arr.filter(Boolean).join(', ')
      } catch (e) {
        console.warn('[51job] 解析关键词JSON失败，使用原值:', e)
      }
    }
    return t.replace(/，/g, ',')
  }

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

  // 解析后端存储的列表字符串，返回第一个元素（用于单选）
  const parseSingleTokenFromDb = (raw?: string): string => {
    if (!raw) return ''
    const t = raw.trim()
    if (t.startsWith('[') && t.endsWith(']')) {
      try {
        const arr = JSON.parse(t)
        if (Array.isArray(arr) && arr.length > 0) {
          return String(arr[0] ?? '').trim()
        }
      } catch (_) {
        // ignore, fall through
      }
    }
    // 非 JSON 数组时，按逗号拆分，取第一个
    const parts = t.replace(/，/g, ',').split(',').map((s) => s.trim()).filter(Boolean)
    return parts[0] || ''
  }

  // 解析后端存储的薪资列表（多选）
  const parseMultiTokensFromDb = (raw?: string): string[] => {
    if (!raw) return []
    const t = raw.trim()
    if (t.startsWith('[') && t.endsWith(']')) {
      try {
        const arr = JSON.parse(t)
        if (Array.isArray(arr)) {
          return arr.map(v => String(v ?? '').trim()).filter(Boolean)
        }
      } catch (_) {
        // ignore, fall through
      }
    }
    // 非 JSON 数组时，按逗号拆分
    return t.replace(/，/g, ',').split(',').map((s) => s.trim()).filter(Boolean)
  }

  // 将逗号分隔字符串解析为去空后的数组
  const parseCommaList = (raw?: string): string[] => {
    if (!raw) return []
    return raw.replace(/，/g, ',').split(',').map((s) => s.trim()).filter(Boolean)
  }

  // 将数组规范化为逗号分隔字符串
  const toCommaString = (list: string[]): string => list.join(',')

  // 职位筛选标签切换：「不限」与具体选项互斥
  const toggleFilterOption = (field: 'experience' | 'degree' | 'scale', option: string) => {
    setConfig((c) => {
      const current = parseCommaList(c[field])
      let next: string[]
      if (option === '不限') {
        // 已选「不限」时再次点击取消选择
        next = current.includes('不限') ? [] : ['不限']
      } else {
        // 选择具体选项时移除「不限」
        const withoutUnlimited = current.filter((v) => v !== '不限')
        next = withoutUnlimited.includes(option)
          ? withoutUnlimited.filter((v) => v !== option)
          : [...withoutUnlimited, option]
      }
      return { ...c, [field]: toCommaString(next) }
    })
  }

  // 添加黑名单：支持逗号批量输入，去空去重
  const handleAddBlacklist = (field: BlacklistField, inputKey: BlacklistInputKey) => {
    const candidates = parseCommaList(blackInputs[inputKey])
    if (candidates.length === 0) return
    setConfig((c) => {
      const current = parseCommaList(c[field])
      const seen = new Set(current.map((v) => v.toLowerCase()))
      const next = [...current]
      for (const item of candidates) {
        const key = item.toLowerCase()
        if (seen.has(key)) continue
        seen.add(key)
        next.push(item)
      }
      return { ...c, [field]: toCommaString(next) }
    })
    setBlackInputs((prev) => ({ ...prev, [inputKey]: '' }))
  }

  // 删除黑名单中的指定条目
  const handleRemoveBlacklist = (field: BlacklistField, value: string) => {
    setConfig((c) => ({
      ...c,
      [field]: toCommaString(parseCommaList(c[field]).filter((v) => v !== value)),
    }))
  }

  const fetchAllData = async () => {
    try {
      const res = await fetch(`${API}/api/51job/config`)
      if (!res.ok) {
        console.warn(`[51job] 获取配置失败: ${res.status}`)
        setConfig({
          keywords: '',
          jobArea: '',
          salary: '',
          experience: '',
          degree: '',
          industry: '',
          scale: '',
          expectedSalary: '',
          blackCompanies: '',
          blackRecruiters: '',
          blackJobs: '',
        })
        setOptions({ jobArea: [], salary: [] })
        return
      }
      const data = await res.json()
      if (data.config || data.options) {
        const opts: Job51Options = data.options || { jobArea: [], salary: [] }
        const conf: Job51Config = data.config || { keywords: '', jobArea: '', salary: '' }

        // 关键词标准化（展示用）
        const normalizedKeywords = parseKeywordsFromDb(conf.keywords)

        // 从服务端字段提取第一个token，然后映射到code
        const rawArea = parseSingleTokenFromDb(conf.jobArea)
        const rawSalaries = parseMultiTokensFromDb(conf.salary) // 薪资支持多个

        const areaList = opts.jobArea || []
        const salaryList = opts.salary || []

        const matchArea = areaList.find((o) => o.code === rawArea || o.name === rawArea)
        
        // 薪资多选：将每个值映射为code
        const salaryCodes = rawSalaries
          .map(raw => {
            const match = salaryList.find(o => o.code === raw || o.name === raw)
            return match?.code || raw
          })
          .filter(Boolean)
          .slice(0, MAX_SALARY_SELECTIONS) // 最多5个

        const areaCode = matchArea?.code || (areaList.find((o) => o.name === '不限')?.code || areaList.find((o) => o.code === '0')?.code || '')

        // 规范化招呼语与 AI 开关（兼容后端返回布尔值、数字或字符串）
        const normalizedSayHi = conf.sayHi ?? ''
        const enableRaw = String(conf.enableAI ?? '').trim().toLowerCase()
        const normalizedEnableAI = enableRaw === 'true' || enableRaw === '1' || enableRaw === 'on'

        setOptions(opts)
        setConfig({
          ...conf,
          keywords: normalizedKeywords,
          jobArea: areaCode,
          salary: JSON.stringify(salaryCodes),
          // 职位筛选字段统一规范为逗号分隔字符串
          experience: toCommaString(parseMultiTokensFromDb(conf.experience)),
          degree: toCommaString(parseMultiTokensFromDb(conf.degree)),
          industry: toCommaString(parseMultiTokensFromDb(conf.industry)),
          scale: toCommaString(parseMultiTokensFromDb(conf.scale)),
          expectedSalary: (conf.expectedSalary ?? '').trim(),
          // 黑名单字段统一规范为逗号分隔字符串
          blackCompanies: toCommaString(parseMultiTokensFromDb(conf.blackCompanies)),
          blackRecruiters: toCommaString(parseMultiTokensFromDb(conf.blackRecruiters)),
          blackJobs: toCommaString(parseMultiTokensFromDb(conf.blackJobs)),
          sayHi: normalizedSayHi,
          enableAI: normalizedEnableAI,
        })
        setSelectedSalaries(salaryCodes)
        setIsCustomArea(false)
      }
    } catch (e) {
      console.warn('[51job] 获取配置异常（可能后端未启动）:', e)
    } finally {
      setLoadingConfig(false)
    }
  }

  // 后端可用性探测：成功则加载配置，否则停止加载并禁用SSE
  useEffect(() => {
    (async () => {
      try {
        const res = await fetch(`${API}/api/51job/config`, { method: 'GET' })
        const ok = !!res && res.ok
        setBackendAvailable(ok)
        if (ok) {
          await fetchAllData()
        } else {
          setLoadingConfig(false)
        }
      } catch (e) {
        setBackendAvailable(false)
        setLoadingConfig(false)
      }
    })()
  }, [])

  const handleStartDelivery = async () => {
    startingRef.current = true
    try {
      setIsDelivering(true)
      setIsStopping(false)
      setDeliveryStatus(null)
      const response = await fetch(`${API}/api/51job/start`, { method: 'POST' })
      const data = await response.json().catch(() => ({}))
      if (!data.success) {
        console.warn('[51job] 启动失败：', data.message)
        // 任务已在运行中属于警告，其余启动失败按错误提示
        const isWarning = data.status === 'running' || String(data.message || '').includes('运行中')
        setDeliveryStatus({
          type: isWarning ? 'warning' : 'error',
          message: data.message || '启动投递失败，请查看后端日志。',
        })
        setIsDelivering(false)
      } else {
        setDeliveryStatus({ type: 'info', message: data.message || '投递任务已启动。' })
      }
    } catch (error) {
      console.error('[51job] 启动投递失败：', error)
      setDeliveryStatus({ type: 'error', message: '启动投递失败：无法连接后端服务。' })
      setIsDelivering(false)
    } finally {
      startingRef.current = false
    }
  }

  const handleStopDelivery = async () => {
    // 立即进入停止中状态，防止后端收尾期间重复点击
    setIsStopping(true)
    try {
      const response = await fetch(`${API}/api/51job/stop`, { method: 'POST' })
      const data = await response.json().catch(() => ({}))
      console.log('[51job] 停止投递响应:', data)

      if (!response.ok || !data.success) {
        // 后端返回未在运行（如 400）时直接复位按钮
        console.warn('[51job] 停止投递失败:', data.message)
        setIsDelivering(false)
        setIsStopping(false)
      }
      // 停止成功时保持停止中，等待 /status 轮询或 SSE 确认任务结束
    } catch (error) {
      // 网络异常无法确认运行状态，直接复位避免按钮卡在停止中
      console.error('[51job] 停止投递请求异常:', error)
      setIsDelivering(false)
      setIsStopping(false)
    }
  }

  const triggerLogout = async () => {
    try {
      const response = await fetch(`${API}/api/51job/logout`, { method: 'POST' })
      const data = await response.json()
      setIsLoggedIn(false)
      setLogoutResult({ success: data.success, message: data.success ? '已退出登录，Cookie已清空。' : data.message })
      setShowLogoutResultDialog(true)
    } catch (error) {
      setLogoutResult({ success: false, message: '退出登录失败：网络或服务异常。' })
      setShowLogoutResultDialog(true)
    }
  }

  const handleSaveCookie = async () => {
    try {
      const response = await fetch(`${API}/api/cookie/save?platform=51job`, { method: 'POST' })
      const data = await response.json()
      setSaveResult({ success: data.success, message: data.success ? '配置保存成功。' : data.message })
      setShowSaveDialog(true)
    } catch (error) {
      setSaveResult({ success: false, message: '配置保存失败：网络或服务异常。' })
      setShowSaveDialog(true)
    }
  }

  const handleSaveConfig = async () => {
    try {
      // 将 jobArea / salary 统一为“中文名”的括号列表字符串，满足后端保存中文的要求
      const toBracketListString = (v?: string, type?: 'jobArea' | 'salary') => {
        const t = (v || '').trim()
        if (!t) return '[]'
        if (type === 'jobArea') {
          // 城市允许手动输入，若下拉匹配不到则直接保存输入值
          const match = (options.jobArea || []).find((o) => o.code === t || o.name === t)
          const name = match?.name || t
          return `["${name.replace(/"/g, '\\"')}"]`
        }
        if (type === 'salary') {
          // 薪资多选：将selectedSalaries数组映射为中文名数组
          const names = selectedSalaries
            .map(code => {
              const match = (options.salary || []).find(o => o.code === code)
              return match?.name || ''
            })
            .filter(Boolean)
          return names.length > 0 ? JSON.stringify(names) : '[]'
        }
        return `["${t.replace(/"/g, '\\"')}"]"`
      }
      const payload = {
        ...config,
        keywords: serializeKeywordsForDb(config.keywords),
        jobArea: toBracketListString(config.jobArea, 'jobArea'),
        salary: toBracketListString(config.salary, 'salary'),
        // 职位筛选与黑名单字段：统一以逗号分隔字符串透传给后端
        experience: toCommaString(parseCommaList(config.experience)),
        degree: toCommaString(parseCommaList(config.degree)),
        industry: toCommaString(parseCommaList(config.industry)),
        scale: toCommaString(parseCommaList(config.scale)),
        // 薪资筛选唯一由 salary 多选档位维护，expectedSalary 固定置空
        expectedSalary: '',
        blackCompanies: toCommaString(parseCommaList(config.blackCompanies)),
        blackRecruiters: toCommaString(parseCommaList(config.blackRecruiters)),
        blackJobs: toCommaString(parseCommaList(config.blackJobs)),
        // 显式携带招呼语与 AI 开关，确保后端完整持久化
        sayHi: config.sayHi ?? '',
        enableAI: Boolean(config.enableAI),
      }
      const response = await fetch(`${API}/api/51job/config`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      })
      if (response.ok) {
        // 保存配置成功后，同步保存 Cookie（按你的要求加到保存按钮）
        try {
          await fetch(`${API}/api/cookie/save?platform=51job`, { method: 'POST' })
        } catch (e) {
          console.warn('[51job] 保存 Cookie 失败:', e)
        }
        await fetchAllData()
        setSaveResult({ success: true, message: '保存成功，配置与Cookie已更新。' })
      } else {
        setSaveResult({ success: false, message: '保存失败：后端返回异常状态。' })
      }
      setShowSaveDialog(true)
    } catch (error) {
      console.error('[51job] 保存配置失败:', error)
      setSaveResult({ success: false, message: '保存失败：网络或服务异常。' })
      setShowSaveDialog(true)
    }
  }

  // 渲染职位筛选多选标签组（「不限」与具体选项互斥）
  const renderFilterTags = (field: 'experience' | 'degree' | 'scale', label: string, opts: string[]) => {
    const selectedList = parseCommaList(config[field])
    return (
      <div className="space-y-2">
        <Label>{label}</Label>
        <div className="flex flex-wrap gap-1.5">
          {opts.map((opt) => {
            const selected = selectedList.includes(opt)
            return (
              <button
                key={opt}
                type="button"
                aria-pressed={selected}
                onClick={() => toggleFilterOption(field, opt)}
                className={`rounded-md border px-2.5 py-1 text-xs transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/40 ${
                  selected
                    ? 'border-primary bg-primary text-primary-foreground'
                    : 'border-input bg-background text-foreground hover:bg-accent'
                }`}
              >
                {opt}
              </button>
            )
          })}
        </div>
      </div>
    )
  }

  return (
    <div className="space-y-6">
      <PageHeader
        icon={<Job51Icon />}
        title="51job配置"
        brand="job51"
        actions={
          <div className="flex flex-wrap items-center gap-2">
            {checkingLogin ? (
              <Button size="sm" variant="outline" disabled>
                <BiPlay /> 检查登录中...
              </Button>
            ) : !isLoggedIn ? (
              <Button size="sm" variant="outline" disabled>
                <BiPlay /> 请先登录51job
              </Button>
            ) : isDelivering ? (
              <Button onClick={handleStopDelivery} size="sm" variant="destructive" disabled={isStopping}>
                <BiStop /> {isStopping ? '停止中...' : '停止投递'}
              </Button>
            ) : (
              <Button onClick={handleStartDelivery} size="sm" variant="job51">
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
            <Button onClick={handleSaveConfig} size="sm">
              <BiSave /> 保存配置
            </Button>
          </div>
        }
      />

      {/* 投递状态提示条：展示错误、警告或完成消息 */}
      {deliveryStatus && (
        <div
          role="status"
          className={`flex items-start justify-between gap-3 rounded-md border px-3 py-2 text-sm ${
            deliveryStatus.type === 'error'
              ? 'border-red-200 bg-red-50 text-red-700 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-400'
              : deliveryStatus.type === 'warning'
                ? 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-900/60 dark:bg-amber-950/30 dark:text-amber-400'
                : 'border-border bg-muted/40 text-foreground'
          }`}
        >
          <div className="flex min-w-0 items-start gap-2">
            {deliveryStatus.type === 'error' ? (
              <BiErrorCircle className="mt-0.5 h-4 w-4 shrink-0" />
            ) : deliveryStatus.type === 'warning' ? (
              <BiInfoCircle className="mt-0.5 h-4 w-4 shrink-0" />
            ) : deliveryStatus.type === 'success' ? (
              <BiCheckCircle className="mt-0.5 h-4 w-4 shrink-0" />
            ) : (
              <BiInfoCircle className="mt-0.5 h-4 w-4 shrink-0" />
            )}
            <span className="break-words leading-5">{deliveryStatus.message}</span>
          </div>
          <button
            type="button"
            onClick={() => setDeliveryStatus(null)}
            aria-label="关闭提示"
            className="shrink-0 rounded p-0.5 text-muted-foreground transition-colors hover:text-foreground"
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
          {/* 配置表单 */}
          <Card>
            <CardHeader>
              <CardTitle className="flex items-center gap-2 text-base">
                <Job51Icon className="h-4 w-4 shrink-0 text-muted-foreground" />
                配置参数
              </CardTitle>
            </CardHeader>
            <CardContent>
              {loadingConfig ? (
                <p className="text-sm text-muted-foreground">配置加载中...</p>
              ) : (
                <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                  <div className="space-y-2">
                    <Label>搜索关键词（逗号分隔）</Label>
                    <Input
                      placeholder="如：Java, 后端, Spring"
                      value={config.keywords || ''}
                      onChange={(e) => setConfig((c) => ({ ...c, keywords: e.target.value }))}
                    />
                  </div>
                  <div className="space-y-2">
                    <div className="flex items-center justify-between">
                      <Label>城市区域</Label>
                      <button
                        type="button"
                        onClick={() => {
                          setIsCustomArea(!isCustomArea)
                          if (!isCustomArea) setConfig((c) => ({ ...c, jobArea: '' }))
                        }}
                        className="text-xs text-primary hover:underline"
                      >
                        {isCustomArea ? '从列表选择' : '手动输入'}
                      </button>
                    </div>
                    {isCustomArea ? (
                      <Input
                        placeholder="请输入城市码，例如：410"
                        value={config.jobArea || ''}
                        onChange={(e) => setConfig((c) => ({ ...c, jobArea: e.target.value }))}
                      />
                    ) : (
                      <Select
                        value={config.jobArea || ''}
                        onChange={(e) => setConfig((c) => ({ ...c, jobArea: e.target.value }))}
                        placeholder="请选择城市"
                      >
                        <option value="">请选择城市</option>
                        {options.jobArea.map((o) => (
                          <option key={o.code} value={o.code}>{o.name}</option>
                        ))}
                      </Select>
                    )}
                  </div>
                  <div className="space-y-2">
                    <Label>薪资范围（最多选择5个）</Label>
                    <div className="relative salary-dropdown-container">
                      {/* 下拉多选框 */}
                      <button
                        type="button"
                        aria-expanded={salaryDropdownOpen}
                        onClick={() => setSalaryDropdownOpen(!salaryDropdownOpen)}
                        className="flex h-9 w-full items-center justify-between gap-2 rounded-md border border-input bg-background px-3 py-1.5 text-left text-sm text-foreground transition-colors hover:border-ring/60 focus:outline-none focus:border-ring focus:ring-2 focus:ring-ring/30"
                      >
                        <span className={`truncate text-sm ${selectedSalaries.length > 0 ? 'text-foreground' : 'text-muted-foreground'}`}>
                          {selectedSalaries.length > 0
                            ? selectedSalaries
                                .map((code) => options.salary.find((o) => o.code === code)?.name)
                                .filter(Boolean)
                                .join('，')
                            : '请选择薪资范围'}
                        </span>
                        <ChevronDown className={`h-4 w-4 shrink-0 text-muted-foreground transition-transform duration-150 ${salaryDropdownOpen ? 'rotate-180' : ''}`} />
                      </button>
                      {/* 下拉选项面板 */}
                      {salaryDropdownOpen && (
                        <div className="dropdown-panel" style={{ position: 'absolute', marginTop: '4px', width: '100%' }}>
                          <ul className="py-1">
                            {options.salary.map((o) => {
                              const isSelected = selectedSalaries.includes(o.code)
                              const canSelect = selectedSalaries.length < MAX_SALARY_SELECTIONS || isSelected
                              return (
                                <li
                                  key={o.code}
                                  role="option"
                                  aria-selected={isSelected}
                                  className={`flex items-center gap-2 px-3 py-1.5 text-sm transition-colors ${
                                    !canSelect ? 'cursor-not-allowed opacity-50' : 'cursor-pointer hover:bg-accent'
                                  } ${
                                    isSelected ? 'bg-accent text-foreground' : 'text-foreground'
                                  }`}
                                  onClick={() => {
                                    if (!canSelect) return
                                    let newSalaries: string[]
                                    if (isSelected) {
                                      newSalaries = selectedSalaries.filter((code) => code !== o.code)
                                    } else {
                                      if (selectedSalaries.length < MAX_SALARY_SELECTIONS) {
                                        newSalaries = [...selectedSalaries, o.code]
                                      } else {
                                        return
                                      }
                                    }
                                    setSelectedSalaries(newSalaries)
                                    setConfig((c) => ({ ...c, salary: JSON.stringify(newSalaries) }))
                                  }}
                                >
                                  <span
                                    className={`inline-flex h-4 w-4 shrink-0 items-center justify-center rounded border ${
                                      isSelected
                                        ? 'border-primary bg-primary text-primary-foreground'
                                        : 'border-input bg-background'
                                    }`}
                                  >
                                    {isSelected && (
                                      <svg className="h-3 w-3" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                                        <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={3} d="M5 13l4 4L19 7" />
                                      </svg>
                                    )}
                                  </span>
                                  <span className="truncate">{o.name}</span>
                                </li>
                              )
                            })}
                          </ul>
                        </div>
                      )}
                    </div>
                    <p className="text-xs text-muted-foreground">
                      已选择 {selectedSalaries.length}/{MAX_SALARY_SELECTIONS} 个薪资范围
                    </p>
                  </div>
                </div>
              )}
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
              <div className="space-y-4">
                {renderFilterTags('experience', '工作经验', EXPERIENCE_OPTIONS)}
                {renderFilterTags('degree', '学历要求', DEGREE_OPTIONS)}
                {renderFilterTags('scale', '公司规模', SCALE_OPTIONS)}
                <div className="space-y-2">
                  <Label htmlFor="industry">期望行业（逗号分隔）</Label>
                  <Input
                    id="industry"
                    value={config.industry || ''}
                    onChange={(e) => setConfig((c) => ({ ...c, industry: e.target.value }))}
                    placeholder="如：互联网,人工智能"
                  />
                </div>
              </div>
            </CardContent>
          </Card>

          {/* 黑名单管理 */}
          <Card>
            <CardHeader>
              <CardTitle className="flex items-center gap-2 text-base">
                <BiSearch className="h-4 w-4 shrink-0 text-muted-foreground" />
                黑名单管理
              </CardTitle>
            </CardHeader>
            <CardContent>
              <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
                {BLACKLIST_GROUPS.map((group) => {
                  const items = parseCommaList(config[group.field])
                  const Icon = group.icon
                  return (
                    <div key={group.field} className="space-y-2 rounded-lg border bg-muted/20 p-3">
                      <div className="flex items-center gap-2">
                        <Icon className="h-4 w-4 shrink-0 text-muted-foreground" />
                        <Label className="text-sm">{group.label}</Label>
                        <span className="rounded bg-muted px-1.5 py-0.5 text-xs font-normal text-muted-foreground">
                          {items.length}
                        </span>
                      </div>
                      <div className="flex gap-2">
                        <Input
                          value={blackInputs[group.inputKey]}
                          onChange={(e) => setBlackInputs((prev) => ({ ...prev, [group.inputKey]: e.target.value }))}
                          onKeyDown={(e) => {
                            if (e.key === 'Enter') {
                              e.preventDefault()
                              handleAddBlacklist(group.field, group.inputKey)
                            }
                          }}
                          placeholder={group.placeholder}
                          className="h-9"
                        />
                        <Button
                          type="button"
                          size="sm"
                          onClick={() => handleAddBlacklist(group.field, group.inputKey)}
                          className="h-9 shrink-0 whitespace-nowrap"
                        >
                          <BiPlus /> 添加
                        </Button>
                      </div>
                      {items.length === 0 ? (
                        <div className="rounded-md border border-dashed border-border px-3 py-3 text-center text-xs text-muted-foreground">
                          暂无
                        </div>
                      ) : (
                        <div className="flex flex-wrap gap-1.5">
                          {items.map((item) => (
                            <span
                              key={item}
                              className="inline-flex max-w-full items-center gap-1 rounded-md border border-border bg-muted/40 px-2 py-1 text-xs text-foreground"
                            >
                              <span className="truncate">{item}</span>
                              <button
                                type="button"
                                onClick={() => handleRemoveBlacklist(group.field, item)}
                                aria-label={`删除${group.label}：${item}`}
                                className="shrink-0 rounded p-0.5 text-muted-foreground transition-colors hover:text-foreground"
                              >
                                <BiX className="h-3.5 w-3.5" />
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
                    onChange={(e) => setConfig((c) => ({ ...c, sayHi: e.target.value }))}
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
                    onClick={() => setConfig((c) => ({ ...c, enableAI: !c.enableAI }))}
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
          <Card className="w-full max-w-sm border-border bg-card shadow-lg">
            <CardHeader className="pb-2">
              <CardTitle className="flex items-center gap-2 text-base">
                <BiLogOut className="h-4 w-4 shrink-0 text-red-500" /> 确认退出登录
              </CardTitle>
            </CardHeader>
            <CardContent>
              <p className="mb-4 text-sm text-muted-foreground">退出后将清除Cookie并切换为未登录状态。</p>
              <div className="flex justify-end gap-2">
                <Button variant="outline" onClick={() => setShowLogoutDialog(false)}>取消</Button>
                <Button variant="destructive" onClick={async () => { await triggerLogout(); setShowLogoutDialog(false) }}>确认退出</Button>
              </div>
            </CardContent>
          </Card>
        </div>
      )}

      {/* 退出登录结果弹框 */}
      {showLogoutResultDialog && logoutResult && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 dark:bg-black/60">
          <Card className="w-full max-w-sm border-border bg-card shadow-lg">
            <CardHeader className="pb-2">
              <CardTitle className="flex items-center gap-2 text-base">
                <BiLogOut className={`h-4 w-4 shrink-0 ${logoutResult.success ? 'text-emerald-600' : 'text-red-500'}`} />
                {logoutResult.success ? '退出登录成功' : '退出登录失败'}
              </CardTitle>
            </CardHeader>
            <CardContent>
              <p className="mb-4 text-sm text-muted-foreground">{logoutResult.message}</p>
              <div className="flex justify-end">
                <Button onClick={() => setShowLogoutResultDialog(false)}>知道了</Button>
              </div>
            </CardContent>
          </Card>
        </div>
      )}

      {/* 保存Cookie结果弹框 */}
      {showSaveDialog && saveResult && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 dark:bg-black/60">
          <Card className="w-full max-w-sm border-border bg-card shadow-lg">
            <CardHeader className="pb-2">
              <CardTitle className="flex items-center gap-2 text-base">
                <BiSave className={`h-4 w-4 shrink-0 ${saveResult.success ? 'text-emerald-600' : 'text-red-500'}`} />
                {saveResult.success ? '保存成功' : '保存失败'}
              </CardTitle>
            </CardHeader>
            <CardContent>
              <p className="mb-4 text-sm text-muted-foreground">{saveResult.message}</p>
              <div className="flex justify-end">
                <Button onClick={() => setShowSaveDialog(false)}>知道了</Button>
              </div>
            </CardContent>
          </Card>
        </div>
      )}
    </div>
  )
}
