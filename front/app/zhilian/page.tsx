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
  BiBlock,
  BiPlus,
  BiX,
  BiErrorCircle,
  BiCheckCircle,
  BiInfoCircle,
} from 'react-icons/bi'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
import { Textarea } from '@/components/ui/textarea'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import AnalysisContent from '@/app/zhilian/analysis/AnalysisContent'
import PageHeader from '@/app/components/PageHeader'
import { ZhilianIcon } from '@/app/components/BrandIcons'
import { API_BASE } from '@/lib/api'

interface ZhilianConfig {
  id?: number
  keywords?: string
  cityCode?: string
  salary?: string
  experience?: string
  degree?: string
  industry?: string
  scale?: string
  expectedSalary?: string
  blackCompanies?: string
  blackRecruiters?: string
  blackJobs?: string
  sayHi?: string
  enableAI?: boolean
}

interface Option { name: string; code: string; id?: number }
interface ZhilianOptions { city: Option[] }

type BlacklistField = 'blackCompanies' | 'blackRecruiters' | 'blackJobs'
type TagField = 'experience' | 'degree' | 'scale'

interface DeliveryNotice {
  type: 'success' | 'warning' | 'error' | 'info'
  message: string
}

const EXPERIENCE_OPTIONS = ['不限', '在校/应届', '1年以内', '1-3年', '3-5年', '5-10年', '10年以上']
const DEGREE_OPTIONS = ['不限', '大专', '本科', '硕士', '博士']
const SCALE_OPTIONS = ['不限', '0-20人', '20-99人', '100-499人', '500-999人', '1000-9999人', '10000人以上']

const BLACKLIST_GROUPS: { field: BlacklistField; label: string; placeholder: string }[] = [
  { field: 'blackCompanies', label: '公司黑名单', placeholder: '输入公司名称' },
  { field: 'blackRecruiters', label: 'HR黑名单', placeholder: '输入 HR 名称或职位' },
  { field: 'blackJobs', label: '岗位黑名单', placeholder: '输入岗位关键词' },
]

const parseTagList = (raw?: string): string[] => {
  if (!raw) return []
  const seen = new Set<string>()
  const result: string[] = []
  raw.replace(/，/g, ',').split(',').forEach((item) => {
    const value = item.trim()
    if (!value) return
    const key = value.toLowerCase()
    if (seen.has(key)) return
    seen.add(key)
    result.push(value)
  })
  return result
}

// 智联招聘配置页：搜索配置、职位筛选、黑名单、招呼语与投递分析
export default function ZhilianPage() {
  const [isLoggedIn, setIsLoggedIn] = useState(false)
  const [isDelivering, setIsDelivering] = useState(false)
  const [isStopping, setIsStopping] = useState(false)
  const startingRef = useRef(false)
  const [checkingLogin, setCheckingLogin] = useState(true)
  const [showLogoutDialog, setShowLogoutDialog] = useState(false)
  const [showSaveDialog, setShowSaveDialog] = useState(false)
  const [saveResult, setSaveResult] = useState<{ success: boolean; message: string } | null>(null)
  const [showLogoutResultDialog, setShowLogoutResultDialog] = useState(false)
  const [logoutResult, setLogoutResult] = useState<{ success: boolean; message: string } | null>(null)
  const [deliveryNotice, setDeliveryNotice] = useState<DeliveryNotice | null>(null)

  const [config, setConfig] = useState<ZhilianConfig>({
    keywords: '',
    cityCode: '0',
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
  const [blacklistInputs, setBlacklistInputs] = useState<Record<BlacklistField, string>>({
    blackCompanies: '',
    blackRecruiters: '',
    blackJobs: '',
  })
  const [options, setOptions] = useState<ZhilianOptions>({ city: [] })
  const [isCustomCity, setIsCustomCity] = useState(false)
  const [loadingConfig, setLoadingConfig] = useState(true)

  const parseKeywordsFromDb = (raw?: string): string => {
    if (!raw) return ''
    const t = raw.trim()
    if (t.startsWith('[') && t.endsWith(']')) {
      try {
        const arr = JSON.parse(t)
        if (Array.isArray(arr)) return arr.filter(Boolean).join(', ')
      } catch {}
    }
    return t.replace(/，/g, ',')
  }

  const serializeKeywordsForDb = (display?: string): string => {
    const raw = (display || '').trim()
    if (!raw) return '[]'
    const tokens = raw.replace(/，/g, ',').split(',').map((s) => s.trim()).filter(Boolean)
    return JSON.stringify(tokens)
  }

  const fetchAllData = async () => {
    try {
      const res = await fetch(`${API_BASE}/api/zhilian/config`)
      if (!res.ok) return
      const data = await res.json()
      if (data.config) {
        const rawCity = String(data.config.cityCode ?? '').trim()
        const rawCityNoSuffix = rawCity.length > 1 && rawCity.endsWith('市') ? rawCity.slice(0, -1) : rawCity
        const cityList: Option[] = Array.isArray(data.options?.city) ? data.options.city : []
        const matchedCity = cityList.find((o) => {
          const nameNoSuffix = o.name.length > 1 && o.name.endsWith('市') ? o.name.slice(0, -1) : o.name
          return String(o.code) === rawCity || o.name === rawCity || nameNoSuffix === rawCityNoSuffix
        })
        const normalizedCityCode = matchedCity ? String(matchedCity.code) : rawCity
        const cityExists = Boolean(matchedCity)
        setIsCustomCity(String(rawCity).trim() !== '' && !cityExists)
        setConfig({
          ...data.config,
          keywords: parseKeywordsFromDb(data.config.keywords),
          cityCode: normalizedCityCode,
          salary: data.config.salary ?? '',
          experience: data.config.experience ?? '',
          degree: data.config.degree ?? '',
          industry: data.config.industry ?? '',
          scale: data.config.scale ?? '',
          expectedSalary: data.config.expectedSalary ?? '',
          blackCompanies: data.config.blackCompanies ?? '',
          blackRecruiters: data.config.blackRecruiters ?? '',
          blackJobs: data.config.blackJobs ?? '',
          sayHi: data.config.sayHi ?? '',
          enableAI: (() => {
            const v = String(data.config.enableAI ?? '').trim().toLowerCase()
            return v === 'true' || v === '1' || v === 'on'
          })(),
        })
      }
      if (data.options) setOptions({ city: data.options.city || [] })
    } catch (e) {
      console.error('[智联] 获取配置失败:', e)
    } finally {
      setLoadingConfig(false)
    }
  }

  useEffect(() => {
    fetchAllData()

    if (typeof window === 'undefined' || typeof EventSource === 'undefined') {
      setCheckingLogin(false)
      return
    }

    const client = createSSEWithBackoff(`${API_BASE}/api/jobs/login-status/stream`, {
      onError: () => setCheckingLogin(false),
      listeners: [
        {
          name: 'connected',
          handler: (event) => {
            try {
              const data = JSON.parse(event.data)
              setIsLoggedIn(Boolean(data.zhilianLoggedIn))
            } catch {} finally {
              setCheckingLogin(false)
            }
          },
        },
        {
          name: 'login-status',
          handler: (event) => {
            try {
              const data = JSON.parse(event.data)
              if (data.platform === 'zhilian') {
                setIsLoggedIn(Boolean(data.isLoggedIn))
                if (!data.isLoggedIn) {
                  setIsDelivering(false)
                  setIsStopping(false)
                }
              }
            } catch {} finally {
              setCheckingLogin(false)
            }
          },
        },
        { name: 'ping', handler: () => {} },
      ],
    })

    const handleProgressEvent = (event: MessageEvent) => {
      try {
        const data = JSON.parse(event.data)
        const type = String(data?.type || 'info')
        const message = String(data?.message || '')
        if (type === 'error') {
          setDeliveryNotice({ type: 'error', message: message || '投递失败，请检查登录状态或筛选配置' })
          setIsDelivering(false)
          setIsStopping(false)
        } else if (type === 'warning') {
          setDeliveryNotice({ type: 'warning', message: message || '任务已停止或触发上限提醒' })
          // 非终态的轻微警告不强制打断按钮；任务停止/达上限时复位按钮
          if (/停止|上限|取消|终止/.test(message)) {
            setIsDelivering(false)
            setIsStopping(false)
          }
        } else if (type === 'success' || /投递完成|投递任务完成|任务已停止|投递任务已停止|用户取消/.test(message)) {
          setDeliveryNotice({ type: 'success', message: message || '智联投递任务已结束' })
          setIsDelivering(false)
          setIsStopping(false)
        }
      } catch (error) {
        console.error('[智联 SSE] 解析投递进度失败:', error)
      }
    }

    const progressClient = createSSEWithBackoff(`${API_BASE}/api/zhilian/progress`, {
      onError: () => {},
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

  // 轮询运行状态，保证刷新页面或多标签页时按钮状态一致
  useEffect(() => {
    let cancelled = false
    const syncStatus = async () => {
      try {
        const res = await fetch(`${API_BASE}/api/zhilian/status`)
        if (!res.ok) return
        const data = await res.json()
        if (cancelled || startingRef.current) return
        const running = Boolean(data.isRunning)
        setIsDelivering(running)
        setIsStopping(running && Boolean(data.stopping))
      } catch {}
    }
    syncStatus()
    const timer = setInterval(syncStatus, 3000)
    return () => {
      cancelled = true
      clearInterval(timer)
    }
  }, [])

  const toggleTagOption = (field: TagField, option: string) => {
    const current = parseTagList(config[field])
    let next: string[]
    if (option === '不限') {
      next = current.length === 1 && current[0] === '不限' ? [] : ['不限']
    } else {
      const withoutUnlimited = current.filter((item) => item !== '不限')
      next = withoutUnlimited.includes(option)
        ? withoutUnlimited.filter((item) => item !== option)
        : [...withoutUnlimited, option]
    }
    setConfig((prev) => ({ ...prev, [field]: next.join(',') }))
  }

  const handleAddBlacklistTag = (field: BlacklistField) => {
    const value = blacklistInputs[field].trim()
    if (!value) return
    const list = parseTagList(config[field])
    if (!list.some((item) => item.toLowerCase() === value.toLowerCase())) {
      setConfig((prev) => ({ ...prev, [field]: [...list, value].join(',') }))
    }
    setBlacklistInputs((prev) => ({ ...prev, [field]: '' }))
  }

  const handleRemoveBlacklistTag = (field: BlacklistField, value: string) => {
    const list = parseTagList(config[field]).filter((item) => item !== value)
    setConfig((prev) => ({ ...prev, [field]: list.join(',') }))
  }

  const handleStartDelivery = async () => {
    startingRef.current = true
    try {
      setIsDelivering(true)
      setIsStopping(false)
      setDeliveryNotice(null)
      const response = await fetch(`${API_BASE}/api/zhilian/start`, { method: 'POST' })
      const data = await response.json().catch(() => ({}))
      if (!response.ok || !data.success) {
        setDeliveryNotice({ type: 'error', message: data.message || `启动投递失败（HTTP ${response.status}）` })
        setIsDelivering(false)
        setIsStopping(false)
      }
    } catch {
      setDeliveryNotice({ type: 'error', message: `无法连接后端服务（${API_BASE}），请确认服务已启动` })
      setIsDelivering(false)
      setIsStopping(false)
    } finally {
      startingRef.current = false
    }
  }

  const handleStopDelivery = async () => {
    setIsStopping(true)
    try {
      const response = await fetch(`${API_BASE}/api/zhilian/stop`, { method: 'POST' })
      const data = await response.json().catch(() => ({}))
      if (!response.ok || !data.success) {
        setIsDelivering(false)
        setIsStopping(false)
      }
    } catch {
      setIsDelivering(false)
      setIsStopping(false)
    }
  }

  const triggerLogout = async () => {
    try {
      const response = await fetch(`${API_BASE}/api/zhilian/logout`, { method: 'POST' })
      const data = await response.json()
      setIsLoggedIn(false)
      setIsDelivering(false)
      setIsStopping(false)
      setLogoutResult({ success: data.success, message: data.success ? '已退出登录，Cookie已清空。' : data.message })
      setShowLogoutResultDialog(true)
    } catch {
      setLogoutResult({ success: false, message: '退出登录失败：网络或服务异常。' })
      setShowLogoutResultDialog(true)
    }
  }

  const handleSaveConfig = async () => {
    try {
      const payload = {
        ...config,
        keywords: serializeKeywordsForDb(config.keywords),
        cityCode: String(config.cityCode ?? '').trim() || '0',
        salary: String(config.salary ?? '').trim(),
        experience: config.experience ?? '',
        degree: config.degree ?? '',
        industry: config.industry ?? '',
        scale: config.scale ?? '',
        expectedSalary: String(config.expectedSalary ?? '').trim(),
        blackCompanies: config.blackCompanies ?? '',
        blackRecruiters: config.blackRecruiters ?? '',
        blackJobs: config.blackJobs ?? '',
        sayHi: config.sayHi ?? '',
        enableAI: Boolean(config.enableAI),
      }
      const response = await fetch(`${API_BASE}/api/zhilian/config`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      })
      if (response.ok) {
        try { await fetch(`${API_BASE}/api/cookie/save?platform=zhilian`, { method: 'POST' }) } catch {}
        await fetchAllData()
        setSaveResult({ success: true, message: '保存成功，配置已更新。' })
      } else {
        setSaveResult({ success: false, message: '保存失败：后端返回异常状态。' })
      }
      setShowSaveDialog(true)
    } catch {
      setSaveResult({ success: false, message: '保存失败：网络或服务异常。' })
      setShowSaveDialog(true)
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader
        icon={<ZhilianIcon />}
        title="智联招聘配置"
        brand="zhilian"
        actions={
          <div className="flex flex-wrap items-center gap-2">
            {checkingLogin ? (
              <Button size="sm" variant="outline" disabled>
                <BiPlay /> 检查登录中...
              </Button>
            ) : !isLoggedIn ? (
              <Button size="sm" variant="outline" disabled>
                <BiPlay /> 请先登录智联招聘
              </Button>
            ) : isDelivering ? (
              <Button onClick={handleStopDelivery} size="sm" variant="destructive" disabled={isStopping}>
                <BiStop /> {isStopping ? '停止中...' : '停止投递'}
              </Button>
            ) : (
              <Button onClick={handleStartDelivery} size="sm" variant="zhilian">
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

      {deliveryNotice && (
        <div
          role="alert"
          className={`flex items-start justify-between gap-3 rounded-md border px-3 py-2 text-sm ${
            deliveryNotice.type === 'error'
              ? 'border-red-200 bg-red-50 text-red-700 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-400'
              : deliveryNotice.type === 'warning'
                ? 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-900/60 dark:bg-amber-950/30 dark:text-amber-300'
                : deliveryNotice.type === 'success'
                  ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-900/60 dark:bg-emerald-950/30 dark:text-emerald-400'
                  : 'border-blue-200 bg-blue-50 text-blue-700 dark:border-blue-900/60 dark:bg-blue-950/30 dark:text-blue-300'
          }`}
        >
          <div className="flex min-w-0 items-start gap-2">
            {deliveryNotice.type === 'success' ? (
              <BiCheckCircle className="mt-0.5 h-4 w-4 shrink-0" />
            ) : deliveryNotice.type === 'info' ? (
              <BiInfoCircle className="mt-0.5 h-4 w-4 shrink-0" />
            ) : (
              <BiErrorCircle className="mt-0.5 h-4 w-4 shrink-0" />
            )}
            <span className="break-words">{deliveryNotice.message}</span>
          </div>
          <button
            type="button"
            onClick={() => setDeliveryNotice(null)}
            aria-label="关闭提示"
            className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded hover:bg-black/5 dark:hover:bg-white/10"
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
          {loadingConfig ? (
            <Card>
              <CardContent className="p-6">
                <p className="text-sm text-muted-foreground">配置加载中...</p>
              </CardContent>
            </Card>
          ) : (
            <>
              {/* 基本配置 */}
              <Card>
                <CardHeader>
                  <CardTitle className="flex items-center gap-2 text-base">
                    <ZhilianIcon className="h-4 w-4 shrink-0 text-muted-foreground" />
                    基本配置
                  </CardTitle>
                </CardHeader>
                <CardContent>
                  <div className="grid grid-cols-1 gap-6 md:grid-cols-3">
                    <div className="space-y-2">
                      <Label htmlFor="keywords">搜索关键词</Label>
                      <Input
                        id="keywords"
                        placeholder="例如：Java, 后端, 产品经理"
                        value={config.keywords || ''}
                        onChange={(e) => setConfig((c) => ({ ...c, keywords: e.target.value }))}
                      />
                    </div>
                    <div className="space-y-2">
                      <div className="flex items-center justify-between">
                        <Label htmlFor="city">工作城市</Label>
                        <button
                          type="button"
                          onClick={() => setIsCustomCity((v) => !v)}
                          className="text-xs text-primary hover:underline"
                        >
                          {isCustomCity ? '从列表选择' : '手动输入'}
                        </button>
                      </div>
                      {isCustomCity ? (
                        <Input
                          id="city"
                          placeholder="城市名或编码，如：福州 / 681 / 0（不限）"
                          value={config.cityCode || ''}
                          onChange={(e) => setConfig((c) => ({ ...c, cityCode: e.target.value }))}
                        />
                      ) : (
                        <Select
                          id="city"
                          value={config.cityCode || ''}
                          onChange={(e) => setConfig((c) => ({ ...c, cityCode: e.target.value }))}
                          placeholder="请选择城市"
                        >
                          <option value="0">不限</option>
                          {options.city
                            .filter((o) => String(o.code) !== '0')
                            .map((o) => (
                              <option key={`${o.code}-${o.name}`} value={o.code}>{o.name}</option>
                            ))}
                        </Select>
                      )}
                    </div>
                    <div className="space-y-2">
                      <Label htmlFor="salary">薪资范围（搜索筛选）</Label>
                      <Input
                        id="salary"
                        placeholder="不限（留空或 0 表示不限）"
                        value={config.salary || ''}
                        onChange={(e) => setConfig((c) => ({ ...c, salary: e.target.value }))}
                      />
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
                <CardContent className="space-y-5">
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
                                ? 'border-blue-600 bg-blue-600 text-white dark:border-blue-400 dark:bg-blue-500 dark:text-white'
                                : 'border-border bg-background text-foreground hover:bg-accent'
                            }`}
                          >
                            {option}
                          </button>
                        )
                      })}
                    </div>
                  </div>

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
                                ? 'border-blue-600 bg-blue-600 text-white dark:border-blue-400 dark:bg-blue-500 dark:text-white'
                                : 'border-border bg-background text-foreground hover:bg-accent'
                            }`}
                          >
                            {option}
                          </button>
                        )
                      })}
                    </div>
                  </div>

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
                                ? 'border-blue-600 bg-blue-600 text-white dark:border-blue-400 dark:bg-blue-500 dark:text-white'
                                : 'border-border bg-background text-foreground hover:bg-accent'
                            }`}
                          >
                            {option}
                          </button>
                        )
                      })}
                    </div>
                  </div>

                  <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                    <div className="space-y-2">
                      <Label htmlFor="expectedSalary">期望薪资区间（K/月）</Label>
                      <Input
                        id="expectedSalary"
                        placeholder="例如：10-25"
                        value={config.expectedSalary || ''}
                        onChange={(e) => setConfig((c) => ({ ...c, expectedSalary: e.target.value }))}
                      />
                    </div>
                    <div className="space-y-2">
                      <Label htmlFor="industry">期望行业</Label>
                      <Input
                        id="industry"
                        placeholder="例如：互联网,人工智能（逗号分隔）"
                        value={config.industry || ''}
                        onChange={(e) => setConfig((c) => ({ ...c, industry: e.target.value }))}
                      />
                    </div>
                  </div>
                </CardContent>
              </Card>

              {/* 黑名单 */}
              <Card>
                <CardHeader>
                  <CardTitle className="flex items-center gap-2 text-base">
                    <BiBlock className="h-4 w-4 shrink-0 text-muted-foreground" />
                    黑名单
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

              {/* 招呼语与 AI */}
              <Card>
                <CardHeader>
                  <CardTitle className="flex items-center gap-2 text-base">
                    <BiMessageRoundedDots className="h-4 w-4 shrink-0 text-muted-foreground" />
                    招呼语与 AI
                  </CardTitle>
                </CardHeader>
                <CardContent className="space-y-4">
                  <div className="flex flex-col gap-4 rounded-lg border bg-muted/20 p-4 sm:flex-row sm:items-center sm:justify-between">
                    <div className="space-y-1">
                      <Label htmlFor="enableAI" className="text-base font-medium">
                        启用 AI 生成个性化招呼语
                      </Label>
                      <p className="text-xs text-muted-foreground">
                        结合个人介绍与岗位描述生成求职附言；AI 判断不匹配时自动跳过该岗位
                      </p>
                    </div>
                    <button
                      id="enableAI"
                      type="button"
                      role="switch"
                      aria-checked={Boolean(config.enableAI)}
                      aria-label="启用 AI 生成招呼语"
                      onClick={() => setConfig((c) => ({ ...c, enableAI: !c.enableAI }))}
                      className={`relative inline-flex h-7 w-12 shrink-0 cursor-pointer items-center rounded-full border-2 border-transparent transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary focus-visible:ring-offset-2 ${
                        config.enableAI ? 'bg-blue-600' : 'bg-muted-foreground/40'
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
                  <div className="space-y-2 rounded-lg border bg-muted/20 p-4">
                    <Label htmlFor="sayHi">自定义招呼语 / 求职附言</Label>
                    <Textarea
                      id="sayHi"
                      rows={4}
                      value={config.sayHi ?? ''}
                      onChange={(e) => setConfig((c) => ({ ...c, sayHi: e.target.value }))}
                      placeholder="请输入你的自我介绍和求职意向（未开启 AI 或 AI 异常时使用）"
                      className="min-h-[110px] resize-y"
                    />
                  </div>
                </CardContent>
              </Card>
            </>
          )}
        </TabsContent>

        <TabsContent value="analytics" className="space-y-6 mt-6">
          <AnalysisContent />
        </TabsContent>
      </Tabs>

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
