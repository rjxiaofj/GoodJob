'use client'
// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob

import { useEffect, useMemo, useState } from 'react'
import {
  BiSave,
  BiPlus,
  BiEdit,
  BiTrash,
  BiPlay,
  BiX,
  BiShow,
  BiHide,
  BiCheckCircle,
  BiErrorCircle,
  BiLoaderAlt,
} from 'react-icons/bi'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Textarea } from '@/components/ui/textarea'
import PageHeader from '@/app/components/PageHeader'
import { AiConfigIcon, AiVendorIcon, AI_VENDOR_ICONS } from '@/app/components/BrandIcons'
import { API_BASE } from '@/lib/api'

/* ============================ 类型定义 ============================ */

/** AI 厂商配置卡片（后端 /api/ai/providers 返回结构） */
type AiProvider = {
  id: string
  name: string
  vendor: string
  baseUrl: string
  model: string
  apiKey?: string
  hasApiKey?: boolean
  apiKeyConfigured?: boolean
  active?: boolean
}

/** 厂商列表接口响应数据 */
type ProvidersPayload = {
  providers: AiProvider[]
  activeId: string
}

/** 连接测试结果（/api/ai/providers/test 返回的 data 字段） */
type TestResult = {
  success: boolean
  latencyMs?: number
  reply?: string
  message?: string
}

/** 单张卡片上的测试状态 */
type CardTestState = {
  status: 'idle' | 'loading' | 'success' | 'error'
  latencyMs?: number
  message?: string
}

/** 新增/编辑弹框的表单数据 */
type ProviderForm = {
  name: string
  vendor: string
  baseUrl: string
  apiKey: string
  model: string
  activate: boolean
}

/** 厂商快捷预设项 */
type VendorPreset = {
  key: string
  label: string
  name: string
  baseUrl: string
  model: string
}

/* ============================ 常量配置 ============================ */

/** 厂商快捷预设：点击后自动填入推荐名称、默认 Base URL 与常用模型 */
const VENDOR_PRESETS: VendorPreset[] = [
  { key: 'openai', label: 'OpenAI', name: 'OpenAI', baseUrl: 'https://api.openai.com/v1', model: 'gpt-4o-mini' },
  { key: 'deepseek', label: 'DeepSeek', name: 'DeepSeek', baseUrl: 'https://api.deepseek.com/v1', model: 'deepseek-chat' },
  { key: 'qwen', label: '通义千问', name: '通义千问', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1', model: 'qwen-plus' },
  { key: 'zhipu', label: '智谱 GLM', name: '智谱 GLM', baseUrl: 'https://open.bigmodel.cn/api/paas/v4', model: 'glm-4-flash' },
  { key: 'kimi', label: 'Kimi', name: 'Kimi', baseUrl: 'https://api.moonshot.cn/v1', model: 'moonshot-v1-8k' },
  { key: 'claude', label: 'Claude', name: 'Claude', baseUrl: 'https://api.anthropic.com/v1', model: 'claude-3-5-sonnet-latest' },
  { key: 'gemini', label: 'Gemini', name: 'Gemini', baseUrl: 'https://generativelanguage.googleapis.com/v1beta/openai', model: 'gemini-2.0-flash' },
  { key: 'custom', label: '自定义', name: '', baseUrl: '', model: '' },
]

/** 空表单初始值 */
const EMPTY_FORM: ProviderForm = {
  name: '',
  vendor: 'openai',
  baseUrl: '',
  apiKey: '',
  model: '',
  activate: false,
}

/* ============================ 页面组件 ============================ */

export default function AiConfigPage() {
  /* ---------- 厂商卡片状态 ---------- */
  const [providers, setProviders] = useState<AiProvider[]>([])
  const [activeId, setActiveId] = useState<string>('')
  const [loadingProviders, setLoadingProviders] = useState(true)
  const [providerError, setProviderError] = useState<string>('')
  const [activatingId, setActivatingId] = useState<string>('')
  const [deletingId, setDeletingId] = useState<string>('')
  // 每张卡片独立的连接测试状态
  const [cardTests, setCardTests] = useState<Record<string, CardTestState>>({})

  /* ---------- 厂商新增/编辑弹框状态 ---------- */
  const [modalOpen, setModalOpen] = useState(false)
  const [editingId, setEditingId] = useState<string>('')
  const [form, setForm] = useState<ProviderForm>(EMPTY_FORM)
  const [showFormKey, setShowFormKey] = useState(false)
  const [savingProvider, setSavingProvider] = useState(false)
  const [testingForm, setTestingForm] = useState(false)
  const [formTestResult, setFormTestResult] = useState<TestResult | null>(null)
  const [formError, setFormError] = useState<string>('')

  /* ---------- 原有 AI 配置状态 ---------- */
  const [aiConfig, setAiConfig] = useState({
    introduce: '',
    prompt: '',
  })
  const [loading, setLoading] = useState(false)
  // 是否启用AI（映射 boss_config.enable_ai）
  const [enableAi, setEnableAi] = useState<number>(0)

  useEffect(() => {
    fetchAiConfig()
    fetchEnableAi()
    fetchProviders()
  }, [])

  /* ============================ 数据请求 ============================ */

  /** 将后端返回的厂商数据写入状态 */
  const applyProvidersPayload = (data?: ProvidersPayload | null) => {
    if (!data) return
    if (Array.isArray(data.providers)) setProviders(data.providers)
    if (typeof data.activeId === 'string') setActiveId(data.activeId)
  }

  /** 加载全部 AI 厂商配置（GET /api/ai/providers） */
  const fetchProviders = async () => {
    try {
      setProviderError('')
      const response = await fetch(`${API_BASE}/api/ai/providers`, {
        method: 'GET',
        headers: { 'Content-Type': 'application/json' },
      })
      const result = await response.json()
      if (response.ok && result?.success) {
        applyProvidersPayload(result.data)
      } else {
        setProviderError(result?.message || '加载厂商配置失败')
      }
    } catch (error) {
      console.error('加载AI厂商配置失败:', error)
      setProviderError('加载厂商配置失败')
    } finally {
      setLoadingProviders(false)
    }
  }

  /** 加载AI技能介绍与提示词 */
  const fetchAiConfig = async () => {
    try {
      const response = await fetch(`${API_BASE}/api/ai/config`, {
        method: 'GET',
        headers: { 'Content-Type': 'application/json' },
      })
      if (!response.ok) throw new Error(`HTTP error! status: ${response.status}`)
      const result = await response.json()
      if (result.success && result.data) {
        setAiConfig({
          introduce: result.data.introduce || '',
          prompt: result.data.prompt || '',
        })
      }
    } catch (error) {
      console.error('加载AI配置失败:', error)
    }
  }

  /** 加载 boss_config 的 enable_ai 字段 */
  const fetchEnableAi = async () => {
    try {
      const response = await fetch(`${API_BASE}/api/boss/config`, {
        method: 'GET',
        headers: { 'Content-Type': 'application/json' },
      })
      if (!response.ok) throw new Error(`HTTP error! status: ${response.status}`)
      const result = await response.json()
      const raw = result?.config?.enableAi
      const val = String(raw ?? '').trim().toLowerCase()
      setEnableAi(val === '1' || val === 'true' || val === 'on' ? 1 : Number(raw) === 1 ? 1 : 0)
    } catch (e) {
      console.error('加载enable_ai失败:', e)
    }
  }

  /** 切换 AI 开关并保存到 boss_config */
  const toggleEnableAi = async () => {
    try {
      const next = enableAi ? 0 : 1
      setEnableAi(next)
      const response = await fetch(`${API_BASE}/api/boss/config`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ enableAi: next }),
      })
      if (!response.ok) throw new Error(`HTTP error! status: ${response.status}`)
    } catch (e) {
      console.error('更新enable_ai失败:', e)
      // 请求失败时回滚开关状态
      setEnableAi((prev) => (prev ? 0 : 1))
      alert('切换失败，请检查后端服务连接')
    }
  }

  /** 保存 AI 技能介绍与提示词（POST /api/ai/config） */
  const handleSave = async () => {
    setLoading(true)
    try {
      const response = await fetch(`${API_BASE}/api/ai/config`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(aiConfig),
      })
      const result = await response.json()
      if (result.success) {
        alert('AI配置已保存！')
      } else {
        alert('保存失败: ' + result.message)
      }
    } catch (error) {
      console.error('保存AI配置失败:', error)
      alert('保存失败，请检查服务器连接！')
    } finally {
      setLoading(false)
    }
  }

  /* ============================ 厂商卡片交互 ============================ */

  /** 判断某厂商是否为当前激活厂商 */
  const isActiveProvider = (provider: AiProvider) => {
    if (activeId) return provider.id === activeId
    return Boolean(provider.active)
  }

  /** 判断某厂商是否已配置 API Key */
  const hasConfiguredKey = (provider: AiProvider) => {
    return Boolean(provider.hasApiKey || provider.apiKeyConfigured || provider.apiKey)
  }

  /** 打开新增厂商弹框，默认带出 OpenAI 预设 */
  const openCreateModal = () => {
    const preset = VENDOR_PRESETS[0]
    setEditingId('')
    setForm({
      ...EMPTY_FORM,
      vendor: preset.key,
      name: preset.name,
      baseUrl: preset.baseUrl,
      model: preset.model,
      // 首个厂商默认勾选设为当前使用
      activate: providers.length === 0,
    })
    setShowFormKey(false)
    setFormTestResult(null)
    setFormError('')
    setModalOpen(true)
  }

  /** 打开编辑厂商弹框，回填已有配置（API Key 留空表示保持不变） */
  const openEditModal = (provider: AiProvider) => {
    setEditingId(provider.id)
    setForm({
      name: provider.name || '',
      vendor: provider.vendor || 'custom',
      baseUrl: provider.baseUrl || '',
      apiKey: '',
      model: provider.model || '',
      activate: isActiveProvider(provider),
    })
    setShowFormKey(false)
    setFormTestResult(null)
    setFormError('')
    setModalOpen(true)
  }

  /** 关闭弹框并重置表单状态 */
  const closeModal = () => {
    if (savingProvider || testingForm) return
    setModalOpen(false)
    setFormError('')
    setFormTestResult(null)
  }

  /** 点击厂商预设：自动填充名称、Base URL 与常用模型 */
  const applyPreset = (preset: VendorPreset) => {
    setForm((prev) => ({
      ...prev,
      vendor: preset.key,
      name: preset.name || prev.name,
      baseUrl: preset.baseUrl || '',
      model: preset.model || '',
    }))
    setFormTestResult(null)
  }

  /** 保存厂商（新增 POST / 编辑 PUT），必要时设为当前激活 */
  const handleSaveProvider = async () => {
    if (!form.name.trim() || !form.baseUrl.trim() || !form.model.trim()) {
      setFormError('请填写名称、Base URL 和 Model')
      return
    }
    if (!editingId && !form.apiKey.trim()) {
      setFormError('请填写 API Key')
      return
    }
    setSavingProvider(true)
    setFormError('')
    try {
      // 编辑时若 API Key 留空，则不提交该字段，避免覆盖已有密钥
      const body: Record<string, unknown> = {
        name: form.name.trim(),
        vendor: form.vendor || 'custom',
        baseUrl: form.baseUrl.trim(),
        model: form.model.trim(),
        activate: form.activate,
      }
      if (!editingId || form.apiKey.trim()) {
        body.apiKey = form.apiKey.trim()
      }
      if (editingId) body.id = editingId

      const url = editingId
        ? `${API_BASE}/api/ai/providers/${encodeURIComponent(editingId)}`
        : `${API_BASE}/api/ai/providers`
      const response = await fetch(url, {
        method: editingId ? 'PUT' : 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      })
      const result = await response.json()
      if (!response.ok || !result?.success) {
        throw new Error(result?.message || '保存失败')
      }

      // 编辑时若勾选了设为当前使用且当前不是激活项，显式调用激活接口
      if (editingId && form.activate && editingId !== activeId) {
        await fetch(`${API_BASE}/api/ai/providers/${encodeURIComponent(editingId)}/activate`, {
          method: 'POST',
        })
      }
      applyProvidersPayload(result.data)
      // 若返回数据缺少列表（或激活状态变化），重新拉取一次保证一致
      if (!result?.data || !Array.isArray(result.data.providers)) {
        await fetchProviders()
      }
      setModalOpen(false)
      setFormTestResult(null)
    } catch (error) {
      console.error('保存厂商失败:', error)
      setFormError(error instanceof Error ? error.message : '保存失败')
    } finally {
      setSavingProvider(false)
    }
  }

  /** 在弹框内测试连接（可先测试再保存） */
  const handleTestForm = async () => {
    if (!form.baseUrl.trim() || !form.model.trim()) {
      setFormError('请填写 Base URL 和 Model')
      return
    }
    setTestingForm(true)
    setFormError('')
    setFormTestResult(null)
    try {
      const response = await fetch(`${API_BASE}/api/ai/providers/test`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          ...(editingId ? { id: editingId } : {}),
          baseUrl: form.baseUrl.trim(),
          apiKey: form.apiKey.trim(),
          model: form.model.trim(),
        }),
      })
      const result = await response.json()
      const data: TestResult | undefined = result?.data
      setFormTestResult(
        data || {
          success: false,
          message: result?.message || '测试失败',
        }
      )
    } catch (error) {
      console.error('测试连接失败:', error)
      setFormTestResult({ success: false, message: '网络或服务异常' })
    } finally {
      setTestingForm(false)
    }
  }

  /** 测试已保存卡片的连接（POST /api/ai/providers/test） */
  const handleTestCard = async (provider: AiProvider) => {
    setCardTests((prev) => ({
      ...prev,
      [provider.id]: { status: 'loading' },
    }))
    try {
      const response = await fetch(`${API_BASE}/api/ai/providers/test`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          id: provider.id,
          baseUrl: provider.baseUrl,
          apiKey: provider.apiKey || '',
          model: provider.model,
        }),
      })
      const result = await response.json()
      const data: TestResult | undefined = result?.data
      const ok = Boolean(data?.success ?? result?.success)
      setCardTests((prev) => ({
        ...prev,
        [provider.id]: {
          status: ok ? 'success' : 'error',
          latencyMs: data?.latencyMs,
          message: data?.message || result?.message,
        },
      }))
    } catch (error) {
      console.error('测试连接失败:', error)
      setCardTests((prev) => ({
        ...prev,
        [provider.id]: { status: 'error', message: '网络或服务异常' },
      }))
    }
  }

  /** 设为当前激活厂商（POST /api/ai/providers/{id}/activate） */
  const handleActivate = async (provider: AiProvider) => {
    setActivatingId(provider.id)
    try {
      const response = await fetch(
        `${API_BASE}/api/ai/providers/${encodeURIComponent(provider.id)}/activate`,
        { method: 'POST' }
      )
      const result = await response.json()
      if (response.ok && result?.success) {
        // 优先后端返回的最新列表，否则本地更新 activeId
        if (result?.data?.providers) {
          applyProvidersPayload(result.data)
        } else {
          setActiveId(provider.id)
          await fetchProviders()
        }
      } else {
        alert(result?.message || '启用失败')
      }
    } catch (error) {
      console.error('启用厂商失败:', error)
      alert('启用失败，请检查后端服务连接')
    } finally {
      setActivatingId('')
    }
  }

  /** 删除厂商卡片（DELETE /api/ai/providers/{id}） */
  const handleDelete = async (provider: AiProvider) => {
    if (!window.confirm(`删除厂商「${provider.name}」？`)) return
    setDeletingId(provider.id)
    try {
      const response = await fetch(
        `${API_BASE}/api/ai/providers/${encodeURIComponent(provider.id)}`,
        { method: 'DELETE' }
      )
      const result = await response.json()
      if (response.ok && result?.success) {
        if (result?.data?.providers) {
          applyProvidersPayload(result.data)
        } else {
          await fetchProviders()
        }
      } else {
        alert(result?.message || '删除失败')
      }
    } catch (error) {
      console.error('删除厂商失败:', error)
      alert('删除失败，请检查后端服务连接')
    } finally {
      setDeletingId('')
    }
  }

  /** 当前弹框选中的预设（用于高亮） */
  const currentPresetKey = useMemo(() => form.vendor, [form.vendor])

  /* ============================ 渲染 ============================ */

  return (
    <div className="space-y-6">
      <PageHeader
        icon={<AiConfigIcon />}
        title="AI配置"
        actions={
          <Button
            onClick={handleSave}
            size="sm"
            variant="accent"
            type="button"
            disabled={loading}
          >
            <BiSave /> 保存配置
          </Button>
        }
      />

      {/* ==================== AI 厂商配置卡片区 ==================== */}
      <Card>
        <CardHeader className="flex flex-row items-center justify-between gap-4 space-y-0">
          <CardTitle className="flex items-center gap-2 text-base">
            <AiConfigIcon className="h-4 w-4 shrink-0 text-muted-foreground" />
            AI 厂商
            <span className="rounded bg-muted px-1.5 py-0.5 text-xs font-normal text-muted-foreground">
              {providers.length}
            </span>
          </CardTitle>
          <Button type="button" size="sm" variant="accent" onClick={openCreateModal}>
            <BiPlus /> 添加厂商
          </Button>
        </CardHeader>
        <CardContent>
          {loadingProviders ? (
            <div className="flex items-center justify-center gap-2 py-10 text-sm text-muted-foreground">
              <BiLoaderAlt className="h-4 w-4 animate-spin" /> 加载中...
            </div>
          ) : providerError ? (
            <div className="rounded-md border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-400">
              {providerError}
            </div>
          ) : providers.length === 0 ? (
            <div className="rounded-lg border border-dashed border-border px-4 py-10 text-center text-sm text-muted-foreground">
              暂无厂商配置
            </div>
          ) : (
            <div className="grid grid-cols-1 gap-4 md:grid-cols-2 lg:grid-cols-3">
              {providers.map((provider) => {
                const active = isActiveProvider(provider)
                const switching = activatingId === provider.id
                const test = cardTests[provider.id]
                const keyReady = hasConfiguredKey(provider)
                return (
                  <div
                    key={provider.id}
                    role="button"
                    tabIndex={active ? -1 : 0}
                    aria-pressed={active}
                    // 点击未激活卡片本体即可切换为当前使用，已激活或切换中时忽略点击
                    onClick={() => {
                      if (!active && activatingId !== provider.id) handleActivate(provider)
                    }}
                    onKeyDown={(e) => {
                      if (active || activatingId === provider.id) return
                      if (e.key === 'Enter' || e.key === ' ') {
                        e.preventDefault()
                        handleActivate(provider)
                      }
                    }}
                    className={`flex flex-col rounded-lg bg-card p-4 transition-colors ${
                      active
                        ? 'border-2 border-zinc-900 shadow-sm dark:border-zinc-100'
                        : 'cursor-pointer border border-border hover:border-zinc-400 dark:hover:border-zinc-600'
                    }`}
                  >
                    {/* 卡片顶部：厂商图标、名称、厂商标签、当前使用徽章 */}
                    <div className="flex items-start justify-between gap-3">
                      <div className="flex min-w-0 items-center gap-3">
                        <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-lg border border-border bg-muted/40 text-foreground">
                          {/* 同时传入厂商、名称与模型，兼容自定义厂商识别官方品牌 Logo */}
                          <AiVendorIcon
                            vendor={provider.vendor}
                            name={provider.name}
                            model={provider.model}
                            className="h-5 w-5"
                          />
                        </div>
                        <div className="min-w-0">
                          <div className="truncate text-sm font-semibold text-foreground">
                            {provider.name}
                          </div>
                          <div className="mt-0.5 truncate text-xs text-muted-foreground">
                            {provider.vendor}
                          </div>
                        </div>
                      </div>
                      {switching ? (
                        <span className="flex shrink-0 items-center gap-1 rounded-md bg-muted px-2 py-0.5 text-[11px] font-medium text-muted-foreground">
                          <BiLoaderAlt className="h-3 w-3 animate-spin" />
                          切换中...
                        </span>
                      ) : active ? (
                        <span className="shrink-0 rounded-md bg-blue-600 px-2 py-0.5 text-[11px] font-semibold text-white shadow-sm">
                          当前使用
                        </span>
                      ) : null}
                    </div>

                    {/* 卡片信息：模型、Base URL、Key 状态 */}
                    <div className="mt-4 space-y-2 text-xs">
                      <div className="flex items-center justify-between gap-2">
                        <span className="shrink-0 text-muted-foreground">模型</span>
                        <span className="truncate font-medium text-foreground" title={provider.model}>
                          {provider.model || '-'}
                        </span>
                      </div>
                      <div className="flex items-center justify-between gap-2">
                        <span className="shrink-0 text-muted-foreground">Base URL</span>
                        <span className="truncate text-foreground" title={provider.baseUrl}>
                          {provider.baseUrl || '-'}
                        </span>
                      </div>
                      <div className="flex items-center justify-between gap-2">
                        <span className="shrink-0 text-muted-foreground">API Key</span>
                        <span
                          className={`inline-flex items-center gap-1 font-medium ${
                            keyReady
                              ? 'text-emerald-600 dark:text-emerald-400'
                              : 'text-muted-foreground'
                          }`}
                        >
                          <span
                            className={`h-1.5 w-1.5 rounded-full ${
                              keyReady ? 'bg-emerald-500' : 'bg-muted-foreground/50'
                            }`}
                          />
                          {keyReady ? '已配置' : '未配置'}
                        </span>
                      </div>
                    </div>

                    {/* 测试结果：简洁展示耗时与状态 */}
                    {test && test.status !== 'idle' && (
                      <div
                        className={`mt-3 flex items-center gap-1.5 rounded-md px-2 py-1.5 text-xs ${
                          test.status === 'loading'
                            ? 'bg-muted text-muted-foreground'
                            : test.status === 'success'
                            ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-400'
                            : 'bg-red-50 text-red-700 dark:bg-red-950/40 dark:text-red-400'
                        }`}
                      >
                        {test.status === 'loading' && (
                          <>
                            <BiLoaderAlt className="h-3.5 w-3.5 animate-spin" />
                            测试中...
                          </>
                        )}
                        {test.status === 'success' && (
                          <>
                            <BiCheckCircle className="h-3.5 w-3.5" />
                            测试通过
                            {typeof test.latencyMs === 'number' ? ` · ${test.latencyMs}ms` : ''}
                          </>
                        )}
                        {test.status === 'error' && (
                          <>
                            <BiErrorCircle className="h-3.5 w-3.5 shrink-0" />
                            <span className="truncate">测试失败{test.message ? ` · ${test.message}` : ''}</span>
                          </>
                        )}
                      </div>
                    )}

                    {/* 卡片底部操作栏：3 个按钮始终同一行，点击时阻止冒泡避免触发卡片切换 */}
                    <div className="mt-4 flex items-center gap-2 border-t border-border pt-3">
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        disabled={test?.status === 'loading'}
                        onClick={(e) => {
                          e.stopPropagation()
                          handleTestCard(provider)
                        }}
                      >
                        <BiPlay /> 测试
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        onClick={(e) => {
                          e.stopPropagation()
                          openEditModal(provider)
                        }}
                      >
                        <BiEdit /> 编辑
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant="destructive"
                        disabled={deletingId === provider.id}
                        onClick={(e) => {
                          e.stopPropagation()
                          handleDelete(provider)
                        }}
                      >
                        <BiTrash /> 删除
                      </Button>
                    </div>
                  </div>
                )
              })}
            </div>
          )}
        </CardContent>
      </Card>

      {/* ==================== 原有 AI 配置卡片 ==================== */}
      <Card>
        <CardHeader className="flex flex-row items-center justify-between gap-4 space-y-0">
          <div className="min-w-0 flex-1">
            <CardTitle className="flex items-center gap-2 text-base">
              <AiConfigIcon className="h-4 w-4 shrink-0 text-muted-foreground" />
              AI 配置
            </CardTitle>
          </div>
          <div className="flex shrink-0 items-center">
            {/* AI 启用开关：切换后同步保存到 boss_config.enable_ai */}
            <button
              type="button"
              role="switch"
              aria-checked={enableAi === 1}
              aria-label="AI启用开关"
              onClick={toggleEnableAi}
              className={`relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full border-2 border-transparent transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/40 focus-visible:ring-offset-2 ${enableAi ? 'bg-primary' : 'bg-muted-foreground/40'}`}
            >
              <span
                className={`pointer-events-none block h-4 w-4 rounded-full bg-background shadow-sm transition-transform ${enableAi ? 'translate-x-5' : 'translate-x-0.5'}`}
              />
            </button>
          </div>
        </CardHeader>
        <CardContent>
          <div className="space-y-6">
            <div className="space-y-2">
              <Label htmlFor="introduce">技能介绍</Label>
              <Textarea
                id="introduce"
                value={aiConfig.introduce}
                onChange={(e) => setAiConfig({ ...aiConfig, introduce: e.target.value })}
                placeholder="请输入您的技能介绍，例如：我熟练使用Java、Python等语言进行开发..."
                className="min-h-[150px] resize-y"
              />
            </div>

            <div className="space-y-2">
              <Label htmlFor="prompt">AI提示词</Label>
              <Textarea
                id="prompt"
                value={aiConfig.prompt}
                onChange={(e) => setAiConfig({ ...aiConfig, prompt: e.target.value })}
                placeholder="请输入AI提示词模板，例如：我目前在找工作，%s，我期望的岗位方向是【%s】..."
                className="min-h-[150px] resize-y"
              />
            </div>
          </div>
        </CardContent>
      </Card>

      {/* ==================== 新增/编辑厂商弹框 ==================== */}
      {modalOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 dark:bg-black/60"
          role="dialog"
          aria-modal="true"
          onMouseDown={(e) => {
            if (e.target === e.currentTarget) closeModal()
          }}
        >
          <div className="max-h-[90vh] w-full max-w-lg overflow-y-auto rounded-lg border border-border bg-card shadow-xl">
            {/* 弹框头部 */}
            <div className="flex items-center justify-between border-b border-border px-5 py-4">
              <h2 className="text-base font-semibold text-foreground">
                {editingId ? '编辑厂商' : '添加厂商'}
              </h2>
              <button
                type="button"
                onClick={closeModal}
                aria-label="关闭"
                className="inline-flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
              >
                <BiX className="h-5 w-5" />
              </button>
            </div>

            <div className="space-y-5 px-5 py-4">
              {/* 厂商快捷预设按钮 */}
              <div>
                <Label className="mb-2 block">厂商预设</Label>
                <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                  {VENDOR_PRESETS.map((preset) => {
                    const PresetIcon = AI_VENDOR_ICONS[preset.key] || AI_VENDOR_ICONS.custom
                    const selected = currentPresetKey === preset.key
                    return (
                      <button
                        key={preset.key}
                        type="button"
                        onClick={() => applyPreset(preset)}
                        className={`flex items-center gap-1.5 rounded-md border px-2 py-1.5 text-xs font-medium transition-colors ${
                          selected
                            ? 'border-zinc-900 bg-zinc-900 text-white dark:border-zinc-100 dark:bg-zinc-100 dark:text-zinc-900'
                            : 'border-border bg-background text-foreground hover:bg-accent'
                        }`}
                      >
                        <PresetIcon className="h-3.5 w-3.5 shrink-0" />
                        <span className="truncate">{preset.label}</span>
                      </button>
                    )
                  })}
                </div>
              </div>

              {/* 配置名称 */}
              <div className="space-y-2">
                <Label htmlFor="provider-name">配置名称</Label>
                <Input
                  id="provider-name"
                  value={form.name}
                  onChange={(e) => setForm((prev) => ({ ...prev, name: e.target.value }))}
                  placeholder="例如：DeepSeek 主力"
                />
              </div>

              {/* Base URL */}
              <div className="space-y-2">
                <Label htmlFor="provider-baseUrl">Base URL</Label>
                <Input
                  id="provider-baseUrl"
                  value={form.baseUrl}
                  onChange={(e) => setForm((prev) => ({ ...prev, baseUrl: e.target.value }))}
                  placeholder="https://api.openai.com/v1"
                />
              </div>

              {/* 模型名称 */}
              <div className="space-y-2">
                <Label htmlFor="provider-model">Model</Label>
                <Input
                  id="provider-model"
                  value={form.model}
                  onChange={(e) => setForm((prev) => ({ ...prev, model: e.target.value }))}
                  placeholder="gpt-4o-mini"
                />
              </div>

              {/* API Key：带显隐切换 */}
              <div className="space-y-2">
                <Label htmlFor="provider-apiKey">API Key</Label>
                <div className="relative">
                  <Input
                    id="provider-apiKey"
                    type={showFormKey ? 'text' : 'password'}
                    value={form.apiKey}
                    onChange={(e) => setForm((prev) => ({ ...prev, apiKey: e.target.value }))}
                    placeholder={editingId ? '留空则保持不变' : 'sk-xxxxxxxxxxxxxxxxx'}
                    className="pr-10"
                  />
                  <button
                    type="button"
                    onClick={() => setShowFormKey((v) => !v)}
                    aria-label={showFormKey ? '隐藏 API Key' : '显示 API Key'}
                    className="absolute right-1 top-1/2 inline-flex h-7 w-7 -translate-y-1/2 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
                  >
                    {showFormKey ? <BiHide className="h-4 w-4" /> : <BiShow className="h-4 w-4" />}
                  </button>
                </div>
              </div>

              {/* 设为当前使用 */}
              <label className="flex cursor-pointer items-center gap-2 text-sm text-foreground">
                <input
                  type="checkbox"
                  checked={form.activate}
                  onChange={(e) => setForm((prev) => ({ ...prev, activate: e.target.checked }))}
                  className="h-4 w-4 rounded border-input accent-zinc-900 dark:accent-zinc-100"
                />
                保存后设为当前使用
              </label>

              {/* 表单错误提示 */}
              {formError && (
                <div className="rounded-md border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-400">
                  {formError}
                </div>
              )}

              {/* 弹框内测试连接结果 */}
              {formTestResult && (
                <div
                  className={`flex items-center gap-1.5 rounded-md px-3 py-2 text-xs ${
                    formTestResult.success
                      ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-400'
                      : 'bg-red-50 text-red-700 dark:bg-red-950/40 dark:text-red-400'
                  }`}
                >
                  {formTestResult.success ? (
                    <BiCheckCircle className="h-4 w-4 shrink-0" />
                  ) : (
                    <BiErrorCircle className="h-4 w-4 shrink-0" />
                  )}
                  <span className="truncate">
                    {formTestResult.success
                      ? `连接成功${typeof formTestResult.latencyMs === 'number' ? ` · ${formTestResult.latencyMs}ms` : ''}${formTestResult.reply ? ` · ${formTestResult.reply}` : ''}`
                      : `连接失败${formTestResult.message ? ` · ${formTestResult.message}` : ''}`}
                  </span>
                </div>
              )}
            </div>

            {/* 弹框底部操作栏 */}
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-border px-5 py-4">
              <Button
                type="button"
                variant="outline"
                size="sm"
                disabled={testingForm || savingProvider}
                onClick={handleTestForm}
              >
                <BiPlay /> {testingForm ? '测试中...' : '测试连接'}
              </Button>
              <div className="flex items-center gap-2">
                <Button type="button" variant="outline" size="sm" onClick={closeModal} disabled={savingProvider}>
                  取消
                </Button>
                <Button
                  type="button"
                  size="sm"
                  variant="accent"
                  disabled={savingProvider || testingForm}
                  onClick={handleSaveProvider}
                >
                  <BiSave /> {savingProvider ? '保存中...' : '保存'}
                </Button>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  )
}
