'use client'
// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob

// Boss platform settings, delivery controls, and configuration persistence.

import { useState, useEffect, useRef, useCallback } from 'react'
import Image from 'next/image'
import { createSSEWithBackoff } from '@/lib/sse'
import { createPortal } from 'react-dom'
import { BiBriefcase, BiSave, BiSearch, BiMap, BiMoney, BiBuilding, BiTime, BiBarChart, BiTrash, BiPlus, BiPlay, BiStop, BiLogOut, BiImage, BiUpload, BiZoomIn, BiX, BiCheck, BiChevronDown } from 'react-icons/bi'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import PageHeader from '@/app/components/PageHeader'
import { BossIcon } from '@/app/components/BrandIcons'
import AnalysisContent from '@/app/boss/analysis/AnalysisContent'
import { API_BASE } from '@/lib/api'

interface BossConfig {
  id?: number
  debugger?: number
  waitTime?: number
  keywords?: string
  cityCode?: string
  industry?: string
  jobType?: string
  experience?: string
  degree?: string
  salary?: string
  scale?: string
  stage?: string
  sayHi?: string
  enableAi?: number
  sendImgResume?: number
  sendMode?: string
  allowRepeatChat?: number
  repeatChatMessages?: string
  filterDeadHr?: number
  deadStatus?: string
}

interface BossOption {
  id: number
  type: string
  name: string
  code: string
  // 可选的排序字段（来自后端/数据库），用于前端排序显示
  sort_order?: number
  sortOrder?: number
}

interface BossOptions {
  city: BossOption[]
  industry: BossOption[]
  experience: BossOption[]
  jobType: BossOption[]
  salary: BossOption[]
  degree: BossOption[]
  scale: BossOption[]
  stage: BossOption[]
}

interface BlacklistItem {
  id: number
  value: string
  type: string
}

interface ResumeImageInfo {
  exists: boolean
  fileName?: string
  contentType?: string
  size?: number
  updatedAt?: number
  previewUrl?: string
}

export default function BossPage() {
  const [config, setConfig] = useState<BossConfig>({
    keywords: '',
    cityCode: '',
    industry: '',
    jobType: '',
    experience: '',
    degree: '',
    salary: '',
    scale: '',
    stage: '',
    sendImgResume: 0,
    sendMode: 'greeting_only',
    allowRepeatChat: 0,
    filterDeadHr: 0,
  })
  // 关键词显示用（无括号无引号，逗号分隔）
  const [keywordsDisplay, setKeywordsDisplay] = useState<string>('')
  // 多选选中的代码集合（按括号列表保存）
  const [selectedIndustry, setSelectedIndustry] = useState<string[]>([])
  const [selectedExperience, setSelectedExperience] = useState<string[]>([])
  const [selectedDegree, setSelectedDegree] = useState<string[]>([])
  const [selectedScale, setSelectedScale] = useState<string[]>([])
  const [selectedStage, setSelectedStage] = useState<string[]>([])
  const [selectedSalary, setSelectedSalary] = useState<string[]>([])
  const [options, setOptions] = useState<BossOptions>({
    city: [],
    industry: [],
    experience: [],
    jobType: [],
    salary: [],
    degree: [],
    scale: [],
    stage: [],
  })
  const [blacklist, setBlacklist] = useState<BlacklistItem[]>([])
  const [newBlacklistKeyword, setNewBlacklistKeyword] = useState('')
  const [blacklistType, setBlacklistType] = useState('company') // 默认为公司
  const [blacklistMessage, setBlacklistMessage] = useState<{ success: boolean; text: string } | null>(null)
  const [loading, setLoading] = useState(true)
  const [isLoggedIn, setIsLoggedIn] = useState(false)
  const [isDelivering, setIsDelivering] = useState(false)
  // 停止请求已发出、等待后端任务真正结束的过渡状态
  const [isStopping, setIsStopping] = useState(false)
  // 标记启动请求进行中，避免轮询早于启动响应覆盖按钮状态
  const startingRef = useRef(false)
  const [checkingLogin, setCheckingLogin] = useState(true)
  const [showLogoutDialog, setShowLogoutDialog] = useState(false)
  const [showSaveDialog, setShowSaveDialog] = useState(false)
  // title 可选：这个弹框既用于保存结果，也用于投递启动失败等提示
  const [saveResult, setSaveResult] = useState<{ success: boolean; message: string; title?: string } | null>(null)
  const [showLogoutResultDialog, setShowLogoutResultDialog] = useState(false)
  const [logoutResult, setLogoutResult] = useState<{ success: boolean; message: string } | null>(null)
  const [resumeImage, setResumeImage] = useState<ResumeImageInfo>({ exists: false })
  const [resumeImageUploading, setResumeImageUploading] = useState(false)
  const [resumeImageMessage, setResumeImageMessage] = useState<{ success: boolean; text: string } | null>(null)
  const [localResumePreviewUrl, setLocalResumePreviewUrl] = useState<string | null>(null)
  const [showResumePreview, setShowResumePreview] = useState(false)
  const resumeImageInputRef = useRef<HTMLInputElement>(null)

  useEffect(() => {
    return () => {
      if (localResumePreviewUrl) URL.revokeObjectURL(localResumePreviewUrl)
    }
  }, [localResumePreviewUrl])

  useEffect(() => {
    if (!showResumePreview) return

    const previousOverflow = document.body.style.overflow
    const handleEscape = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setShowResumePreview(false)
    }
    document.body.style.overflow = 'hidden'
    document.addEventListener('keydown', handleEscape)
    return () => {
      document.body.style.overflow = previousOverflow
      document.removeEventListener('keydown', handleEscape)
    }
  }, [showResumePreview])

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
              setIsLoggedIn(data.bossLoggedIn || false)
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
              if (data.platform === 'boss') {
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

    return () => {
      client.close()
    }
  }, [])

  // 轮询后端投递状态：刷新页面或多标签页打开时同步按钮显示
  useEffect(() => {
    let cancelled = false
    const syncStatus = async () => {
      try {
        const res = await fetch(`${API_BASE}/api/boss/status`)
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

  const fetchAllData = async () => {
    try {
      const response = await fetch(`${API_BASE}/api/boss/config`)
      const data = await response.json()

      console.log('Fetched data:', data)
      console.log('Blacklist:', data.blacklist)

      const fetchedResumeImage: ResumeImageInfo = data.resumeImage?.exists
        ? data.resumeImage
        : { exists: false }
      setResumeImage(fetchedResumeImage)

      if (data.config) {
        // 规范化城市编码：后端可能返回单值或括号列表，此处取第一个值用于下拉回显
        const normalizeCityCode = (raw?: string): string => {
          if (!raw) return ''
          const list = parseListString(raw)
          if (list.length > 0) return list[0]
          return raw
        }
        // 规范化职位类型：后端可能返回单值或括号列表，此处取第一个值用于下拉回显
        const normalizeJobType = (raw?: string): string => {
          if (!raw) return ''
          const list = parseListString(raw)
          if (list.length > 0) return list[0]
          return raw
        }
        const rawSendMode = data.config.sendMode
          || (data.config.sendImgResume === 1 ? 'greeting_then_resume' : 'greeting_only')
        const sendMode = fetchedResumeImage.exists || rawSendMode === 'greeting_only'
          ? rawSendMode
          : 'greeting_only'
        setConfig({
          ...data.config,
          allowRepeatChat: data.config.allowRepeatChat ?? 0,
          repeatChatMessages: data.config.repeatChatMessages ?? '',
          cityCode: normalizeCityCode(data.config.cityCode),
          jobType: normalizeJobType(data.config.jobType),
          // 没有图片时不能保留图片相关发送方式，否则会显示一个无法执行的选项。
          sendMode,
          sendImgResume: sendMode === 'greeting_only' ? 0 : 1,
        })
        // 将后端存储的关键词（可能是 JSON 数组或括号列表）转为展示用逗号分隔文本
        const toDisplayKeywords = (raw?: string): string => {
          if (!raw) return ''
          const s = raw.trim()
          // 尝试作为 JSON 数组解析
          if (s.startsWith('[') && s.endsWith(']')) {
            try {
              const arr = JSON.parse(s)
              if (Array.isArray(arr)) {
                return arr.map((v) => String(v).trim()).filter((v) => v.length > 0).join(', ')
              }
            } catch (_) {
              // 非严格 JSON，如 [a,b]，走拆括号与逗号分隔
              const inner = s.slice(1, -1)
              return inner
                .split(',')
                .map((v) => v.trim().replace(/^"|"$/g, ''))
                .filter((v) => v.length > 0)
                .join(', ')
            }
          }
          // 普通文本：直接返回，去掉多余空格
          return s
        }
        setKeywordsDisplay(toDisplayKeywords(data.config.keywords))
        // 解析括号列表为数组
        setSelectedIndustry(parseListString(data.config.industry))
        setSelectedExperience(parseListString(data.config.experience))
        setSelectedDegree(parseListString(data.config.degree))
        setSelectedScale(parseListString(data.config.scale))
        setSelectedStage(parseListString(data.config.stage))
        setSelectedSalary(parseListString(data.config.salary))
      }
      if (data.options) {
        // 按 sort_order 或固定名称顺序排序；都没有时按名称兜底
        const CITY_ORDER = [
          // 顶层：全国 + 一线（北上广深）
          '全国','北京','上海','广州','深圳',
          // 准一线（图片顺序，从上到下）
          '杭州','成都','南京',
          '武汉','苏州','重庆','天津',
          '长沙','青岛','宁波','无锡',
          '西安','郑州','合肥','厦门','东莞',
          // 二线（图片顺序）
          '济南','福州','佛山','昆明','大连','沈阳','常州','哈尔滨','南昌','泉州',
          '南通','烟台','温州','贵阳','南宁','石家庄','长春','嘉兴','珠海','太原',
          '绍兴','金华','潍坊','徐州','惠州','台州','扬州','中山','乌鲁木齐','兰州',
          // 省会补充（图片底部出现的省会/直辖市）
          '海口','呼和浩特','银川'
        ]
        const orderMap = new Map<string, number>(CITY_ORDER.map((n, i) => [n, i + 1]))
        // 城市排序：仅在后端提供 sortOrder 时按其排序；否则保留后端返回顺序
        const cityList = data.options.city || []
        const cityHasOrder = cityList.some((o: BossOption) => o.sortOrder != null || o.sort_order != null)
        let sortedCity = cityHasOrder
          ? [...cityList]
              .map((o, idx) => ({ o, idx }))
              .sort((a, b) => {
                const ar = a.o.sortOrder ?? a.o.sort_order
                const br = b.o.sortOrder ?? b.o.sort_order
                if (ar == null && br == null) return a.idx - b.idx // 都无排序，保持原序
                if (ar == null) return 1 // 无排序的排在已排序之后，保持原序
                if (br == null) return -1
                if (ar !== br) return ar - br
                return a.idx - b.idx // 稳定排序
              })
              .map(({ o }) => o)
          : cityList

        // 兜底：如果后端未返回『不限』（code='0'），前端补充一个，确保可选
        const hasUnlimitedCity = sortedCity.some((c: BossOption) => c.code === '0' || c.name === '不限')
        if (!hasUnlimitedCity) {
          sortedCity = [{ id: -1, type: 'city', name: '不限', code: '0', sortOrder: 0 }, ...sortedCity]
        }

        // 行业排序：仅在后端提供 sortOrder 时按其排序；否则保留后端返回顺序
        const industryList = data.options.industry || []
        const industryHasOrder = industryList.some((o: BossOption) => o.sortOrder != null || o.sort_order != null)
        const sortedIndustry = industryHasOrder
          ? [...industryList]
              .map((o, idx) => ({ o, idx }))
              .sort((a, b) => {
                const ar = a.o.sortOrder ?? a.o.sort_order
                const br = b.o.sortOrder ?? b.o.sort_order
                if (ar == null && br == null) return a.idx - b.idx
                if (ar == null) return 1
                if (br == null) return -1
                if (ar !== br) return ar - br
                return a.idx - b.idx
              })
              .map(({ o }) => o)
          : industryList

        setOptions({
          ...data.options,
          city: sortedCity,
          industry: sortedIndustry,
        })

        // 将配置中的中文值映射为代码，用于UI显示与选择匹配
        const toCodes = (opts: BossOption[], items: string[]) => {
          const codeSet = new Set(opts.map(o => o.code))
          return items.map(it => {
            if (codeSet.has(it)) return it
            const byName = opts.find(o => o.name === it)
            return byName ? byName.code : it
          })
        }

        // 城市：以中文名回显，输入框支持自由输入任意城市
        const currentCityRaw = data.config?.cityCode || ''
        const currentCityHead = (() => {
          const list = parseListString(currentCityRaw)
          return list.length > 0 ? list[0] : currentCityRaw.trim()
        })()
        const cityMatchByCode = sortedCity.find((c: BossOption) => c.code === currentCityHead)
        const normalizedCityName = cityMatchByCode
          ? cityMatchByCode.name
          : (currentCityHead === '0' ? '不限' : currentCityHead)
        setConfig(prev => ({ ...prev, cityCode: normalizedCityName }))

        // 职位类型：若当前为中文名，转换为对应的 code 以在下拉中回显
        const currentJobTypeRaw = data.config?.jobType || ''
        const currentJobTypeHead = (() => {
          const list = parseListString(currentJobTypeRaw)
          return list.length > 0 ? list[0] : currentJobTypeRaw
        })()
        const jobTypeMatchByCode = (data.options.jobType || []).find((t: BossOption) => t.code === currentJobTypeHead)
        const jobTypeMatchByName = (data.options.jobType || []).find((t: BossOption) => t.name === currentJobTypeHead)
        const normalizedJobType = jobTypeMatchByCode ? jobTypeMatchByCode.code : (jobTypeMatchByName ? jobTypeMatchByName.code : '')
        setConfig(prev => ({ ...prev, jobType: normalizedJobType }))

        // HR活跃过滤开关：后端为 0/1，前端直接回显为数字
        const normalizedFilterDeadHr = (data.config?.filterDeadHr ?? 0)
        setConfig(prev => ({ ...prev, filterDeadHr: normalizedFilterDeadHr }))

        // 其它多选选项：将中文名称转换为代码以匹配 MultiSelect 的 selected
        setSelectedIndustry(toCodes(data.options.industry || [], parseListString(data.config?.industry)))
        setSelectedExperience(toCodes(data.options.experience || [], parseListString(data.config?.experience)))
        setSelectedDegree(toCodes(data.options.degree || [], parseListString(data.config?.degree)))
        setSelectedScale(toCodes(data.options.scale || [], parseListString(data.config?.scale)))
        setSelectedStage(toCodes(data.options.stage || [], parseListString(data.config?.stage)))
        setSelectedSalary(toCodes(data.options.salary || [], parseListString(data.config?.salary)))
      }
      if (data.blacklist) {
        // 兼容处理：将type为'boss'的旧数据视为'company'
        const normalizedBlacklist = data.blacklist.map((item: BlacklistItem) => ({
          ...item,
          type: item.type === 'boss' ? 'company' : item.type
        }))
        console.log('Normalized blacklist:', normalizedBlacklist)
        setBlacklist(normalizedBlacklist)
      }
    } catch (error) {
      console.error('Failed to fetch data:', error)
    } finally {
      setLoading(false)
    }
  }

  // 工具：解析括号列表字符串为数组，如 "[a,b]" 或 "a,b"
  const parseListString = (raw?: string): string[] => {
    if (!raw) return []
    let s = raw.trim()
    if (s.startsWith('[') && s.endsWith(']')) {
      s = s.slice(1, -1)
    }
    if (!s) return []
    return s
      .split(',')
      .map(v => v.trim().replace(/^"|"$/g, ''))
      .filter(v => v.length > 0)
  }

  // 工具：将数组转为括号列表字符串
  const toBracketList = (list: string[]): string => {
    if (!list || list.length === 0) return ''
    return `[${list.join(',')}]`
  }

  const handleSave = async (silent: boolean = false, overrides?: Partial<BossConfig>) => {
    try {
      // 组装要保存的负载：多选使用括号列表
      const payload: BossConfig = {
        ...config,
        // 覆盖字段（用于失焦时使用当前控件值，避免异步状态滞后）
        ...(overrides || {}),
        sendImgResume: (overrides?.sendMode ?? config.sendMode ?? 'greeting_only') === 'greeting_only' ? 0 : 1,
        // 关键词：前端发送逗号分隔的纯文本，后端统一组装为 JSON 列表
        keywords: keywordsDisplay,
        industry: toBracketList(selectedIndustry),
        experience: toBracketList(selectedExperience),
        degree: toBracketList(selectedDegree),
        scale: toBracketList(selectedScale),
        stage: toBracketList(selectedStage),
        salary: toBracketList(selectedSalary),
      }
      const response = await fetch(`${API_BASE}/api/boss/config`, {
        method: 'PUT',
        headers: {
          'Content-Type': 'application/json',
        },
        body: JSON.stringify(payload),
      })

      if (response.ok) {
        // 统一保存 Cookie（Boss）
        try {
          await fetch(`${API_BASE}/api/cookie/save?platform=boss`, { method: 'POST' })
        } catch (e) {
          console.warn('保存 Cookie 失败（Boss）:', e)
        }

        fetchAllData()
        if (!silent) {
          setSaveResult({ success: true, message: '保存成功，配置与Cookie已更新。' })
          setShowSaveDialog(true)
        }
      } else {
        // 保存失败：优先展示后端返回的原因
        let message = '保存失败：后端返回异常状态。'
        try {
          const data = await response.json()
          if (data?.message) message = data.message
        } catch (_) {
          // 响应不是 JSON 时保留默认提示
        }
        console.warn('保存失败：', message)
        if (!silent) {
          setSaveResult({ success: false, message })
          setShowSaveDialog(true)
        }
      }
    } catch (error) {
      console.error('Failed to save config:', error)
      // 保存失败：不弹框
      if (!silent) {
        setSaveResult({ success: false, message: '保存失败：网络或服务异常。' })
        setShowSaveDialog(true)
      }
    }
  }

  const handleResumeImageChange = async (event: React.ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0]
    event.target.value = ''
    if (!file) return

    const allowedTypes = new Set(['image/png', 'image/jpeg', 'image/gif'])
    const allowedExtension = /\.(png|jpe?g|gif)$/i.test(file.name)
    if ((!allowedTypes.has(file.type) && !allowedExtension) || file.size === 0) {
      setResumeImageMessage({ success: false, text: '请选择有效的 PNG、JPG、JPEG 或 GIF 图片。' })
      return
    }
    if (file.size > 10 * 1024 * 1024) {
      setResumeImageMessage({ success: false, text: '图片大小不能超过 10MB。' })
      return
    }

    setLocalResumePreviewUrl(URL.createObjectURL(file))
    setResumeImageUploading(true)
    setResumeImageMessage(null)
    try {
      const formData = new FormData()
      formData.append('file', file)
      const response = await fetch(`${API_BASE}/api/boss/config/resume-image`, {
        method: 'POST',
        body: formData,
      })
      const data = await response.json().catch(() => ({}))
      if (!response.ok) {
        throw new Error(data.message || `上传失败（HTTP ${response.status}）`)
      }

      setResumeImage(data.resumeImage || { exists: true })
      setLocalResumePreviewUrl(null)
      setResumeImageMessage({ success: true, text: '图片简历上传成功，可以预览或重新上传。' })
    } catch (error) {
      setLocalResumePreviewUrl(null)
      setResumeImageMessage({
        success: false,
        text: error instanceof Error ? error.message : '图片简历上传失败，请确认后端服务已启动。',
      })
    } finally {
      setResumeImageUploading(false)
    }
  }

  const formatFileSize = (size?: number) => {
    if (size == null) return ''
    return size >= 1024 * 1024
      ? `${(size / 1024 / 1024).toFixed(2)} MB`
      : `${Math.max(1, Math.round(size / 1024))} KB`
  }

  const resumePreviewUrl = localResumePreviewUrl || (
    resumeImage.exists && resumeImage.previewUrl
      ? `${API_BASE}${resumeImage.previewUrl}?v=${resumeImage.updatedAt || 0}`
      : null
  )

  const handleAddBlacklist = async () => {
    const value = newBlacklistKeyword.trim()
    if (!value) {
      setBlacklistMessage({ success: false, text: '请输入要添加的黑名单内容。' })
      return
    }
    const duplicated = blacklist.some(
      (item) => item.type === blacklistType && item.value.trim().toLowerCase() === value.toLowerCase()
    )
    if (duplicated) {
      setBlacklistMessage({ success: false, text: '该条目已在黑名单中。' })
      return
    }

    try {
      const response = await fetch(`${API_BASE}/api/boss/config/blacklist`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({
          value,
          type: blacklistType, // 使用选中的类型
        }),
      })

      if (response.ok) {
        setNewBlacklistKeyword('')
        setBlacklistMessage({ success: true, text: '已添加到黑名单。' })
        await fetchAllData()
      } else {
        setBlacklistMessage({ success: false, text: '添加失败，请稍后重试。' })
        console.warn('添加黑名单失败：后端返回非 2xx 状态')
      }
    } catch (error) {
      console.error('Failed to add blacklist:', error)
      setBlacklistMessage({ success: false, text: '添加失败，请检查网络或服务状态。' })
    }
  }

  const handleDeleteBlacklist = async (id: number) => {
    try {
      const response = await fetch(`${API_BASE}/api/boss/config/blacklist/${id}`, {
        method: 'DELETE',
      })

      if (response.ok) {
        setBlacklistMessage({ success: true, text: '已从黑名单中删除。' })
        await fetchAllData()
      } else {
        setBlacklistMessage({ success: false, text: '删除失败，请稍后重试。' })
        console.warn('删除黑名单失败：后端返回非 2xx 状态')
      }
    } catch (error) {
      console.error('Failed to delete blacklist:', error)
      setBlacklistMessage({ success: false, text: '删除失败，请检查网络或服务状态。' })
    }
  }

  const handleStartDelivery = async () => {
    startingRef.current = true
    try {
      setIsDelivering(true)
      setIsStopping(false)
      const response = await fetch(`${API_BASE}/api/boss/start`, {
        method: 'POST',
      })
      const data = await response.json()

      if (data.success) {
        // 启动成功：不弹框，进度通过 SSE 推送
      } else {
        // 启动失败必须让用户看见。
        // 之前这里只写 console.warn，后端返回"请先登录"或"任务已在运行中"时，
        // 界面上一点反应都没有，看着就像按钮坏了。
        console.warn('启动失败：', data.message)
        setSaveResult({ success: false, title: '启动失败', message: data.message || '启动投递失败，请查看后端日志' })
        setShowSaveDialog(true)
        setIsDelivering(false)
      }
    } catch (error) {
      console.error('Failed to start delivery:', error)
      setSaveResult({
        success: false,
        title: '启动失败',
        message: `无法连接后端服务（${API_BASE}），请确认服务已启动`,
      })
      setShowSaveDialog(true)
      setIsDelivering(false)
    } finally {
      startingRef.current = false
    }
  }

  const handleStopDelivery = async () => {
    // 立即进入停止中状态，防止后端收尾期间重复点击
    setIsStopping(true)
    try {
      const response = await fetch(`${API_BASE}/api/boss/stop`, {
        method: 'POST',
      })
      const data = await response.json().catch(() => ({}))

      if (!response.ok || !data.success) {
        // 后端返回未在运行（如 400）时直接复位按钮
        console.warn('停止失败：', data.message)
        setIsDelivering(false)
        setIsStopping(false)
      }
      // 停止成功时保持停止中，等待 /status 轮询确认任务真正结束
    } catch (error) {
      console.error('Failed to stop delivery:', error)
      // 网络异常无法确认运行状态，直接复位避免按钮卡在停止中
      setIsDelivering(false)
      setIsStopping(false)
    }
  }

  const triggerLogout = async () => {
    try {
      const response = await fetch(`${API_BASE}/api/boss/logout`, { method: 'POST' })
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
        icon={<BossIcon />}
        title="Boss直聘配置"
        brand="boss"
        actions={
          <div className="flex flex-wrap items-center gap-2">
            {checkingLogin ? (
              <Button size="sm" variant="outline" disabled>
                <BiPlay /> 检查登录中...
              </Button>
            ) : !isLoggedIn ? (
              <Button size="sm" variant="outline" disabled>
                <BiPlay /> 请先登录Boss
              </Button>
            ) : isDelivering ? (
              <Button onClick={handleStopDelivery} size="sm" variant="destructive" disabled={isStopping}>
                <BiStop /> {isStopping ? '停止中...' : '停止投递'}
              </Button>
            ) : (
              <Button onClick={handleStartDelivery} size="sm" variant="boss">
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
            <Button onClick={() => handleSave(false)} size="sm">
              <BiSave /> 保存配置
            </Button>
          </div>
        }
      />

      <Tabs defaultValue="config" className="w-full">
        <TabsList className="grid w-full grid-cols-2">
          <TabsTrigger value="config">平台配置</TabsTrigger>
          <TabsTrigger value="analytics">投递分析</TabsTrigger>
        </TabsList>

        <TabsContent value="config" className="space-y-6 mt-6">
          {/* 投递行为 */}
          <Card>
            <CardHeader>
              <CardTitle className="flex items-center gap-2 text-base">
                <BiImage className="h-4 w-4 shrink-0 text-muted-foreground" />
                投递行为
              </CardTitle>
            </CardHeader>
            <CardContent>
              <div className="space-y-4">
                <div className="space-y-2 rounded-lg border bg-muted/20 p-4">
                  <Label htmlFor="sayHi">自定义打招呼语</Label>
                  <textarea
                    id="sayHi"
                    rows={4}
                    value={config.sayHi ?? ''}
                    onChange={event => setConfig(prev => ({ ...prev, sayHi: event.target.value }))}
                    placeholder="请输入你的自我介绍和求职意向"
                    className="flex w-full rounded-md border border-input bg-background px-3 py-2 text-sm leading-7 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                  />
                </div>
                <div className="flex flex-col gap-4 rounded-lg border bg-muted/20 p-4 sm:flex-row sm:items-center sm:justify-between">
                  <div className="space-y-1">
                    <Label htmlFor="allowRepeatChat" className="text-base font-medium">向已沟通 Boss 再次发送消息</Label>
                  </div>
                  <button
                    id="allowRepeatChat"
                    type="button"
                    role="switch"
                    aria-checked={config.allowRepeatChat === 1}
                    aria-label="向已沟通 Boss 再次发送消息"
                    onClick={() => setConfig(prev => ({ ...prev, allowRepeatChat: prev.allowRepeatChat === 1 ? 0 : 1 }))}
                    className={`relative inline-flex h-7 w-12 shrink-0 cursor-pointer items-center rounded-full border-2 border-transparent transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary focus-visible:ring-offset-2 ${config.allowRepeatChat === 1 ? 'bg-primary' : 'bg-muted-foreground/40'}`}
                  >
                    <span aria-hidden="true" className={`pointer-events-none block h-5 w-5 rounded-full bg-background shadow-lg ring-0 transition-transform ${config.allowRepeatChat === 1 ? 'translate-x-5' : 'translate-x-0.5'}`} />
                  </button>
                </div>
                <div className="space-y-2 rounded-lg border bg-muted/20 p-4">
                  <Label htmlFor="repeatChatMessages">重复沟通消息（每行一条）</Label>
                  <textarea
                    id="repeatChatMessages"
                    rows={7}
                    value={config.repeatChatMessages ?? ''}
                    onChange={event => setConfig(prev => ({ ...prev, repeatChatMessages: event.target.value }))}
                    placeholder="每行填写一条想发送的消息"
                    className="flex w-full rounded-md border border-input bg-background px-3 py-2 text-sm leading-7 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                  />
                </div>
                <div className="grid gap-4 rounded-lg border bg-muted/20 p-4 md:grid-cols-[minmax(0,1fr)_220px]">
                  <div className="space-y-3">
                    <div>
                      <Label className="text-base font-medium">图片简历</Label>
                    </div>
                    <input
                      ref={resumeImageInputRef}
                      type="file"
                      accept="image/png,image/jpeg,image/gif,.png,.jpg,.jpeg,.gif"
                      onChange={handleResumeImageChange}
                      className="hidden"
                    />
                    <Button
                      type="button"
                      variant="outline"
                      disabled={resumeImageUploading}
                      onClick={() => resumeImageInputRef.current?.click()}
                    >
                      <BiUpload className="mr-2" />
                      {resumeImageUploading ? '正在上传…' : resumeImage.exists ? '重新上传' : '选择并上传图片'}
                    </Button>
                    {resumeImage.exists && (
                      <p className="text-xs text-muted-foreground">
                        当前文件：{resumeImage.fileName || 'resume'}{resumeImage.size != null ? `（${formatFileSize(resumeImage.size)}）` : ''}
                      </p>
                    )}
                    {resumeImageMessage && (
                      <p className={`text-sm ${resumeImageMessage.success ? 'text-green-600' : 'text-red-600'}`}>
                        {resumeImageMessage.text}
                      </p>
                    )}
                  </div>
                  <div className="flex min-h-36 items-center justify-center overflow-hidden rounded-md border bg-background">
                    {resumePreviewUrl ? (
                      <button
                        type="button"
                        onClick={() => setShowResumePreview(true)}
                        className="group relative flex h-full w-full cursor-zoom-in items-center justify-center focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary focus-visible:ring-inset"
                        aria-label="放大查看图片简历"
                        title="点击查看大图"
                      >
                        <Image
                          src={resumePreviewUrl}
                          alt="图片简历预览"
                          width={220}
                          height={224}
                          unoptimized
                          className="max-h-56 w-full object-contain"
                        />
                        <span className="absolute inset-x-0 bottom-0 flex items-center justify-center gap-1 bg-black/60 py-1.5 text-xs text-white opacity-0 transition-opacity group-hover:opacity-100 group-focus-visible:opacity-100">
                          <BiZoomIn className="text-base" /> 点击查看大图
                        </span>
                      </button>
                    ) : (
                      <div className="px-4 text-center text-sm text-muted-foreground">尚未上传图片简历</div>
                    )}
                  </div>
                </div>
                <div className="space-y-3 rounded-lg border bg-muted/20 p-4">
                  <div className="space-y-1">
                    <Label htmlFor="sendMode" className="text-base font-medium">
                      发送内容与顺序
                    </Label>
                    <p className="text-xs text-muted-foreground">
                      选择投递时只发招呼语、只发图片简历，或设置两者的发送先后顺序。
                    </p>
                    {!resumeImage.exists && (
                      <p className="text-xs text-amber-600">请先上传图片简历，才能选择图片简历相关方式</p>
                    )}
                  </div>
                  <Select
                    id="sendMode"
                    value={config.sendMode ?? 'greeting_only'}
                    onChange={(e) => setConfig(prev => ({ ...prev, sendMode: e.target.value }))}
                  >
                    <option value="greeting_only">仅发送招呼语</option>
                    {resumeImage.exists && [
                      <option key="resume_only" value="resume_only">仅发送图片简历</option>,
                      <option key="resume_then_greeting" value="resume_then_greeting">先发图片简历，再发招呼语</option>,
                      <option key="greeting_then_resume" value="greeting_then_resume">先发招呼语，再发图片简历</option>,
                    ]}
                  </Select>
                </div>
              </div>
            </CardContent>
          </Card>

          {/* 搜索配置 */}
          <Card>
            <CardHeader>
              <CardTitle className="flex items-center gap-2 text-base">
                <BiSearch className="h-4 w-4 shrink-0 text-muted-foreground" />
                搜索配置
              </CardTitle>
            </CardHeader>
            <CardContent>
              <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
                <div className="space-y-2">
                  <Label htmlFor="keywords">搜索关键词</Label>
                  <Input
                    id="keywords"
                    value={keywordsDisplay}
                    onChange={(e) => setKeywordsDisplay(e.target.value)}
                    placeholder="例如：Java开发工程师"
                  />
                </div>

                <div className="space-y-2">
                  <Label htmlFor="city">工作城市</Label>
                  <Input
                    id="city"
                    list="boss-city-options"
                    value={config.cityCode || ''}
                    onChange={(e) => setConfig({ ...config, cityCode: e.target.value })}
                    placeholder="输入城市名，如：北京、杭州"
                    autoComplete="off"
                  />
                  <datalist id="boss-city-options">
                    {options.city.map((city) => (
                      <option key={city.id} value={city.name} />
                    ))}
                  </datalist>
                  <p className="text-xs text-muted-foreground">可以直接打字输入城市名，留空或填「不限」表示全国。</p>
                </div>

              <div className="space-y-2">
                <Label htmlFor="jobType">职位类型</Label>
                <Select
                  id="jobType"
                  value={config.jobType || ''}
                  onChange={(e) => setConfig({ ...config, jobType: e.target.value })}
                >
                  {options.jobType.map((type) => (
                    <option key={type.id} value={type.code}>
                      {type.name}
                    </option>
                  ))}
                </Select>
              </div>

              <div className="space-y-2">
                <Label>公司行业</Label>
                <MultiSelect
                  options={options.industry}
                  selected={selectedIndustry}
                    onChange={setSelectedIndustry}
                    placeholder="选择公司行业"
                  />
                </div>
              
              {/* HR活跃过滤开关 */}
              <div className="space-y-2">
                <Label htmlFor="filterDeadHr">HR活跃过滤</Label>
                <Select
                  id="filterDeadHr"
                  value={String(config.filterDeadHr ?? 0)}
                  onChange={(e) => setConfig({ ...config, filterDeadHr: Number(e.target.value) })}
                >
                  <option value="0">关闭</option>
                  <option value="1">开启</option>
                </Select>
              </div>
              </div>
            </CardContent>
        </Card>

        {/* 薪资和经验 */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <BiMoney className="h-4 w-4 shrink-0 text-muted-foreground" />
              薪资与经验要求
              </CardTitle>
          </CardHeader>
          <CardContent>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
              <div className="space-y-2">
                <Label>薪资待遇</Label>
                <MultiSelect
                  options={options.salary}
                  selected={selectedSalary}
                  onChange={setSelectedSalary}
                  placeholder="选择薪资待遇"
                />
              </div>
              <div className="space-y-2">
                <Label>工作经验</Label>
                <MultiSelect
                  options={options.experience}
                  selected={selectedExperience}
                  onChange={setSelectedExperience}
                  placeholder="选择工作经验"
                />
              </div>
            </div>
          </CardContent>
        </Card>

        {/* 公司要求 */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <BiBuilding className="h-4 w-4 shrink-0 text-muted-foreground" />
              公司要求
            </CardTitle>
          </CardHeader>
          <CardContent>
            <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
              <div className="space-y-2">
                <Label>学历要求</Label>
                <MultiSelect
                  options={options.degree}
                  selected={selectedDegree}
                  onChange={setSelectedDegree}
                  placeholder="选择学历要求"
                />
              </div>

              <div className="space-y-2">
                <Label>公司规模</Label>
                <MultiSelect
                  options={options.scale}
                  selected={selectedScale}
                  onChange={setSelectedScale}
                  placeholder="选择公司规模"
                />
              </div>

              <div className="space-y-2">
                <Label>融资阶段</Label>
                <MultiSelect
                  options={options.stage}
                  selected={selectedStage}
                  onChange={setSelectedStage}
                  placeholder="选择融资阶段"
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
              <span className="rounded bg-muted px-1.5 py-0.5 text-xs font-normal text-muted-foreground">
                {blacklist.length} 条
              </span>
            </CardTitle>
          </CardHeader>
          <CardContent>
            <div className="space-y-5">
              {/* 添加黑名单 */}
              <div className="space-y-2">
                <div className="flex flex-col gap-2 sm:flex-row">
                  <Select
                    value={blacklistType}
                    onChange={(e) => {
                      setBlacklistType(e.target.value)
                      setBlacklistMessage(null)
                    }}
                    className="sm:w-32"
                  >
                    <option value="company">公司</option>
                    <option value="job">岗位</option>
                    <option value="recruiter">HR</option>
                  </Select>
                  <Input
                    value={newBlacklistKeyword}
                    onChange={(e) => {
                      setNewBlacklistKeyword(e.target.value)
                      if (blacklistMessage) setBlacklistMessage(null)
                    }}
                    placeholder={`输入${blacklistType === 'company' ? '公司名称' : blacklistType === 'job' ? '岗位关键词' : 'HR职位'}关键词`}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter') {
                        handleAddBlacklist()
                      }
                    }}
                  />
                  <Button onClick={handleAddBlacklist} className="shrink-0 whitespace-nowrap">
                    <BiPlus />
                    添加
                  </Button>
                </div>
                {blacklistMessage && (
                  <p className={`text-xs ${blacklistMessage.success ? 'text-emerald-600 dark:text-emerald-400' : 'text-red-600 dark:text-red-400'}`}>
                    {blacklistMessage.text}
                  </p>
                )}
              </div>

              {/* 黑名单列表 - 按类型分组显示 */}
              <div className="space-y-5">
                {([
                  { type: 'company', label: '公司黑名单', icon: BiBuilding },
                  { type: 'job', label: '岗位黑名单', icon: BiBriefcase },
                  { type: 'recruiter', label: 'HR黑名单', icon: BiSearch },
                ] as const).map((group) => {
                  const items = blacklist.filter((item) => item.type === group.type)
                  const Icon = group.icon
                  return (
                    <div key={group.type}>
                      <h3 className="mb-2 flex items-center gap-2 text-sm font-medium text-foreground">
                        <Icon className="h-4 w-4 text-muted-foreground" />
                        <span>{group.label}</span>
                        <span className="rounded bg-muted px-1.5 py-0.5 text-xs font-normal text-muted-foreground">
                          {items.length}
                        </span>
                      </h3>
                      <div className="space-y-1.5">
                        {items.length === 0 ? (
                          <div className="rounded-md border border-dashed border-border px-3 py-4 text-center text-xs text-muted-foreground">
                            暂无{group.label}
                          </div>
                        ) : (
                          items.map((item) => (
                            <div
                              key={item.id}
                              className="flex items-center justify-between gap-3 rounded-md border border-border bg-muted/40 px-3 py-2"
                            >
                              <span className="truncate text-sm text-foreground">{item.value}</span>
                              <Button
                                variant="ghost"
                                size="sm"
                                onClick={() => handleDeleteBlacklist(item.id)}
                                className="h-7 w-7 shrink-0 p-0 text-muted-foreground hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/30 dark:hover:text-red-400"
                                aria-label={`删除黑名单：${item.value}`}
                              >
                                <BiTrash />
                              </Button>
                            </div>
                          ))
                        )}
                      </div>
                    </div>
                  )
                })}
              </div>
            </div>
          </CardContent>
        </Card>

        
        </TabsContent>

        <TabsContent value="analytics" className="space-y-6 mt-6">
          <AnalysisContent />
        </TabsContent>
      </Tabs>

      {/* 图片简历大图预览 */}
      {showResumePreview && resumePreviewUrl && createPortal(
        <div
          className="fixed inset-0 z-[100] overflow-auto bg-black/85 p-4 sm:p-8"
          role="dialog"
          aria-modal="true"
          aria-label="图片简历大图预览"
          onMouseDown={(event) => {
            if (event.target === event.currentTarget) setShowResumePreview(false)
          }}
        >
          <button
            type="button"
            onClick={() => setShowResumePreview(false)}
            className="fixed right-4 top-4 z-[101] inline-flex h-10 w-10 items-center justify-center rounded-md border border-border bg-background text-2xl text-foreground shadow-sm transition-colors hover:bg-accent focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/40 sm:right-6 sm:top-6"
            aria-label="关闭大图预览"
            title="关闭（Esc）"
          >
            <BiX className="h-5 w-5" />
          </button>
          <div className="flex min-h-full items-start justify-center py-10">
            <Image
              src={resumePreviewUrl}
              alt="图片简历大图"
              width={1400}
              height={2000}
              unoptimized
              priority
              className="h-auto w-[94vw] max-w-[1200px] rounded-md bg-white shadow-2xl"
              onMouseDown={(event) => event.stopPropagation()}
            />
          </div>
        </div>,
        document.body
      )}

      {/* 统计卡片已移除 */}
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
                  {saveResult.title ?? (saveResult.success ? '保存成功' : '保存失败')}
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

// 多选下拉组件：按代码选择并显示名称，支持「不限」与具体选项互斥
function MultiSelect({
  options,
  selected,
  onChange,
  placeholder,
  onClose,
}: {
  options: BossOption[]
  selected: string[]
  onChange: (v: string[]) => void
  placeholder?: string
  onClose?: () => void
}) {
  const [open, setOpen] = useState(false)
  const [mounted, setMounted] = useState(false)
  const wrapperRef = useRef<HTMLDivElement>(null)
  const buttonRef = useRef<HTMLButtonElement>(null)
  const dropdownRef = useRef<HTMLDivElement>(null)
  const [dropdownPosition, setDropdownPosition] = useState({ top: 0, left: 0, width: 0 })

  // 确保组件已挂载（解决 SSR 问题）
  useEffect(() => {
    setMounted(true)
  }, [])

  // 计算下拉框位置
  const updatePosition = useCallback(() => {
    if (buttonRef.current) {
      const rect = buttonRef.current.getBoundingClientRect()
      setDropdownPosition({
        top: rect.bottom + 4,
        left: rect.left,
        width: rect.width,
      })
    }
  }, [])

  // 打开时计算位置
  useEffect(() => {
    if (open) {
      updatePosition()
      const handleUpdate = () => updatePosition()
      window.addEventListener('scroll', handleUpdate, true)
      window.addEventListener('resize', handleUpdate)
      return () => {
        window.removeEventListener('scroll', handleUpdate, true)
        window.removeEventListener('resize', handleUpdate)
      }
    }
  }, [open, updatePosition])

  // 点击组件外部或按 ESC 关闭下拉
  useEffect(() => {
    const handleOutsideClick = (e: MouseEvent) => {
      if (!open) return
      const target = e.target as Node
      const clickedButton = wrapperRef.current?.contains(target)
      const clickedDropdown = dropdownRef.current?.contains(target)

      if (!clickedButton && !clickedDropdown) {
        setOpen(false)
        onClose?.()
      }
    }
    const handleEscape = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setOpen(false)
        onClose?.()
      }
    }

    if (open) {
      setTimeout(() => {
        document.addEventListener('mousedown', handleOutsideClick)
        document.addEventListener('keydown', handleEscape)
      }, 0)
    }

    return () => {
      document.removeEventListener('mousedown', handleOutsideClick)
      document.removeEventListener('keydown', handleEscape)
    }
  }, [open, onClose])

  const toggle = (code: string) => {
    // 「不限」与具体选项互斥：选中「不限」清空其他，选择具体项时移除「不限」
    if (code === '0') {
      if (selected.length === 1 && selected[0] === '0') {
        onChange([])
      } else {
        onChange(['0'])
      }
      return
    }
    const withoutUnlimited = selected.filter((c) => c !== '0')
    if (withoutUnlimited.includes(code)) {
      onChange(withoutUnlimited.filter((c) => c !== code))
    } else {
      onChange([...withoutUnlimited, code])
    }
  }

  const selectedNames = options
    .filter((o) => selected.includes(o.code))
    .map((o) => o.name)

  return (
    <div className="relative" ref={wrapperRef}>
      <button
        ref={buttonRef}
        type="button"
        aria-expanded={open}
        onClick={() => { const next = !open; setOpen(next); if (!next) onClose?.() }}
        className="flex h-9 w-full items-center justify-between gap-2 rounded-md border border-input bg-background px-3 py-1.5 text-sm text-foreground transition-colors hover:border-ring/60 focus:outline-none focus:border-ring focus:ring-2 focus:ring-ring/30"
      >
        <span className={`truncate text-sm ${selectedNames.length > 0 ? 'text-foreground' : 'text-muted-foreground'}`}>
          {selectedNames.length > 0 ? selectedNames.join('，') : (placeholder || '请选择')}
        </span>
        <BiChevronDown className={`h-4 w-4 shrink-0 text-muted-foreground transition-transform duration-150 ${open ? 'rotate-180' : ''}`} />
      </button>
      {open && mounted && createPortal(
        <div
          ref={dropdownRef}
          className="dropdown-panel p-1"
          style={{
            top: `${dropdownPosition.top}px`,
            left: `${dropdownPosition.left}px`,
            width: `${dropdownPosition.width}px`,
          }}
        >
          <div className="flex flex-col">
            {options.map((opt) => {
              const checked = selected.includes(opt.code)
              return (
                <div
                  key={opt.id}
                  role="option"
                  aria-selected={checked}
                  className={`flex cursor-pointer items-center gap-2 rounded-sm px-2 py-1.5 text-sm transition-colors ${
                    checked
                      ? 'bg-accent text-foreground'
                      : 'text-foreground hover:bg-accent'
                  }`}
                  onClick={() => toggle(opt.code)}
                >
                  <span
                    className={`inline-flex h-4 w-4 shrink-0 items-center justify-center rounded border ${
                      checked
                        ? 'border-primary bg-primary text-primary-foreground'
                        : 'border-input bg-background'
                    }`}
                  >
                    {checked && <BiCheck className="h-3 w-3" />}
                  </span>
                  <span className="truncate">{opt.name}</span>
                </div>
              )
            })}
          </div>
        </div>,
        document.body
      )}
    </div>
  )
}
