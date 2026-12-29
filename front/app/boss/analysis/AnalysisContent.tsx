"use client"
// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob

import Chart from "chart.js/auto"

import { useEffect, useMemo, useRef, useState } from "react"
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Select } from "@/components/ui/select"
import { Label } from "@/components/ui/label"
import PageHeader from "@/app/components/PageHeader"
import { BossIcon } from "@/app/components/BrandIcons"
import { BiRefresh, BiDownload, BiBarChart, BiLineChart, BiPieChart, BiBriefcase } from "react-icons/bi"
import { Check } from "lucide-react"

// Boss 直聘投递分析页：KPI、筛选、统计图表与岗位数据列表

type NameValue = { name: string; value: number }
type BucketValue = { bucket: string; value: number }

type StatsResponse = {
  kpi: {
    total: number
    delivered: number
    pending: number
    filtered: number
    failed: number
    avgMonthlyK?: number | null
  }
  charts: {
    byStatus: NameValue[]
    byCity: NameValue[]
    byIndustry: NameValue[]
    byCompany: NameValue[]
    byExperience: NameValue[]
    byDegree: NameValue[]
    salaryBuckets: BucketValue[]
    dailyTrend: NameValue[]
    hrActivity: NameValue[]
  }
}

type BossJob = {
  id: number
  companyName?: string
  jobName?: string
  salary?: string
  location?: string
  experience?: string
  degree?: string
  hrName?: string
  hrPosition?: string
  hrActiveStatus?: string
  deliveryStatus?: string
  jobUrl?: string
  recruitmentStatus?: string
  companyAddress?: string
  industry?: string
  introduce?: string
  financingStage?: string
  companyScale?: string
  jobDescription?: string
  createdAt?: string
}

type PagedResult = {
  items: BossJob[]
  total: number
  page: number
  size: number
}

import { API_BASE } from "@/lib/api"
// 多彩高区分度分类调色板（10 色）
const CATEGORY_COLORS = [
  "#2563EB",
  "#10B981",
  "#F59E0B",
  "#8B5CF6",
  "#EC4899",
  "#0EA5E9",
  "#F97316",
  "#14B8A6",
  "#6366F1",
  "#EF4444",
]

// 投递状态语义色映射：已投递绿、未投递蓝、已过滤琥珀、投递失败红
const STATUS_COLOR_MAP: Record<string, string> = {
  "已投递": "#10B981",
  "未投递": "#3B82F6",
  "已过滤": "#F59E0B",
  "投递失败": "#EF4444",
}

// 按状态名称取语义色，未知状态从多彩调色板依次取色
function getStatusColors(names: string[]): string[] {
  return names.map((name, idx) => STATUS_COLOR_MAP[name] ?? CATEGORY_COLORS[idx % CATEGORY_COLORS.length])
}

// 不同图表维度使用差异化主题色数组，提升视觉区分度
const INDUSTRY_COLORS = ["#2563EB", "#3B82F6", "#0EA5E9", "#6366F1", "#8B5CF6", "#14B8A6", "#10B981", "#F59E0B", "#F97316", "#EC4899"]
const COMPANY_COLORS = ["#8B5CF6", "#6366F1", "#2563EB", "#0EA5E9", "#14B8A6", "#10B981", "#F59E0B", "#F97316", "#EC4899", "#EF4444"]
const EXPERIENCE_COLORS = ["#10B981", "#14B8A6", "#0EA5E9", "#3B82F6", "#6366F1", "#8B5CF6", "#EC4899", "#F97316", "#F59E0B", "#EF4444"]
const DEGREE_COLORS = ["#F59E0B", "#F97316", "#EC4899", "#8B5CF6", "#6366F1", "#2563EB", "#0EA5E9", "#14B8A6", "#10B981", "#EF4444"]

function ChartCanvas({
  type,
  labels,
  data,
  title,
  color = "#2563EB",
  colors,
}: {
  type: "pie" | "bar" | "line"
  labels: string[]
  data: number[]
  title?: string
  color?: string
  colors?: string[]
}) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null)
  const chartRef = useRef<any | null>(null)
  const isEmpty = !labels || labels.length === 0 || !data || data.length === 0 || data.every((v) => !v)

  useEffect(() => {
    if (isEmpty) return
    const ctx = canvasRef.current?.getContext("2d")
    if (!ctx) return
    if (chartRef.current) {
      chartRef.current.destroy()
      chartRef.current = null
    }

    const pieColorsBase = CATEGORY_COLORS
    const backgroundColor = (() => {
      if (type === "pie") {
        const arr = (colors && colors.length ? colors : pieColorsBase).slice(0, labels.length)
        return arr
      }
      if (type === "bar" && colors && colors.length) {
        return colors.slice(0, data.length)
      }
      return color
    })()
    const borderColor = (() => {
      if (type === "pie") return undefined
      if (type === "bar" && colors && colors.length) return colors.slice(0, data.length)
      return color
    })()
    const dataset: any = {
      label: title || "",
      data,
      backgroundColor,
      borderColor,
      borderRadius: type === "bar" ? 6 : undefined,
      borderWidth: type === "line" ? 2 : undefined,
      tension: type === "line" ? 0.3 : undefined,
    }
    if (type === "line") {
      dataset.fill = false
      dataset.pointBackgroundColor = color
      dataset.pointBorderColor = color
      dataset.pointRadius = 3
    }

    const isDark = typeof document !== "undefined" && document.documentElement.classList.contains("dark")
    const textColor = isDark ? "#a1a1aa" : "#52525b"
    const gridColor = isDark ? "rgba(255,255,255,0.10)" : "rgba(0,0,0,0.08)"

    try {
      chartRef.current = new Chart(ctx, {
        type,
        data: { labels, datasets: [dataset] },
        options: {
          responsive: true,
          maintainAspectRatio: false,
          color: textColor,
          plugins: {
            legend: { display: type === "pie", labels: { color: textColor } },
            title: { display: !!title, text: title, color: textColor },
          },
          scales: type !== "pie"
            ? {
                x: { ticks: { autoSkip: true, color: textColor }, grid: { color: gridColor }, border: { color: gridColor } },
                y: { beginAtZero: true, ticks: { color: textColor }, grid: { color: gridColor }, border: { color: gridColor } },
              }
            : undefined,
        },
      })
    } catch (error) {
      console.error("Failed to create chart:", error)
    }

    return () => {
      if (chartRef.current) {
        chartRef.current.destroy()
        chartRef.current = null
      }
    }
  }, [type, labels, data, title, color, colors, isEmpty])

  if (isEmpty) {
    return (
      <div className="flex h-64 w-full items-center justify-center rounded-lg border border-dashed border-border text-sm text-muted-foreground">
        暂无统计数据
      </div>
    )
  }

  // 外层固定尺寸容器，防止 Chart.js 响应式重算撑宽父级
  return (
    <div className="relative h-64 w-full min-w-0">
      <canvas ref={canvasRef} className="h-full w-full" />
    </div>
  )
}

export default function AnalysisContent({ showHeader = false }: { showHeader?: boolean }) {
  const [stats, setStats] = useState<StatsResponse | null>(null)
  const [loadingStats, setLoadingStats] = useState(true)

  const [items, setItems] = useState<BossJob[]>([])
  const [total, setTotal] = useState(0)
  const [page, setPage] = useState(1)
  const [size, setSize] = useState(20)
  // 分页输入（页码与每页条数），便于自定义跳转与控制
  const [inputPage, setInputPage] = useState<number | string>(1)
  const [inputSize, setInputSize] = useState<number | string>(20)

  const [statuses, setStatuses] = useState<string[]>([]) // 默认不勾选任何状态
  const [location, setLocation] = useState<string>("")
  const [experience, setExperience] = useState<string>("")
  const [degree, setDegree] = useState<string>("")
  const [minK, setMinK] = useState<string>("")
  const [maxK, setMaxK] = useState<string>("")
  const [keyword, setKeyword] = useState<string>("")
  const [startTime, setStartTime] = useState<string>("")
  const [endTime, setEndTime] = useState<string>("")
  const [loadingList, setLoadingList] = useState(false)
  const [reloading, setReloading] = useState(false)
  const [exporting, setExporting] = useState(false)
  const [filterHeadhunter, setFilterHeadhunter] = useState<boolean>(false)

  // 查看全文弹窗
  const [showTextDialog, setShowTextDialog] = useState(false)
  const [textDialogTitle, setTextDialogTitle] = useState<string>("")
  const [textDialogContent, setTextDialogContent] = useState<string>("")
  const textAreaRef = useRef<HTMLTextAreaElement | null>(null)

  const openTextDialog = (title: string, content?: string) => {
    setTextDialogTitle(title)
    setTextDialogContent(content || "")
    setShowTextDialog(true)
  }

  const selectDialogText = () => {
    const el = textAreaRef.current
    if (el) el.select()
  }

  const copyDialogText = async () => {
    try {
      await navigator.clipboard.writeText(textDialogContent || "")
      alert("已复制到剪贴板")
    } catch (e) {
      try {
        const ta = document.createElement("textarea")
        ta.value = textDialogContent || ""
        document.body.appendChild(ta)
        ta.select()
        document.execCommand("copy")
        document.body.removeChild(ta)
        alert("已复制到剪贴板")
      } catch (e2) {
        alert("复制失败，请手动选中复制")
      }
    }
  }

  const statusOptions = ["未投递", "已投递", "已过滤", "投递失败"]

  useEffect(() => {
    // 初次加载统计（应用当前筛选条件）
    loadStats()
  }, [])

  // 当实际页码/每页条数变化时，同步到输入框
  useEffect(() => {
    setInputPage(page)
  }, [page])
  useEffect(() => {
    setInputSize(size)
  }, [size])

  // 勾选“过滤猎头岗位”后自动刷新列表（从第1页开始）
  useEffect(() => {
    loadList(1, size)
    loadStats()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [filterHeadhunter])

  // 仅显示日期（YYYY-MM-DD）
  const formatDateOnly = (s?: string) => {
    if (!s) return ""
    const d = new Date(s)
    if (!isNaN(d.getTime())) {
      const y = d.getFullYear()
      const m = String(d.getMonth() + 1).padStart(2, "0")
      const day = String(d.getDate()).padStart(2, "0")
      return `${y}-${m}-${day}`
    }
    // 非标准时间串，兜底截取前10位
    return s.slice(0, 10)
  }

  const loadList = async (toPage = page, toSize = size) => {
    const params = new URLSearchParams()
    if (statuses.length) params.set("statuses", statuses.join(","))
    if (location) params.set("location", location)
    if (experience) params.set("experience", experience)
    if (degree) params.set("degree", degree)
    if (minK) params.set("minK", String(Number(minK)))
    if (maxK) params.set("maxK", String(Number(maxK)))
    if (keyword) params.set("keyword", keyword)
    if (startTime) params.set("startTime", startTime)
    if (endTime) params.set("endTime", endTime)
    if (filterHeadhunter) params.set("filterHeadhunter", "true")
    params.set("page", String(toPage))
    params.set("size", String(toSize))

    try {
      setLoadingList(true)
      const res = await fetch(`${API_BASE}/api/boss/list?${params.toString()}`)
      const data: PagedResult = await res.json()
      // 前端兜底过滤猎头（避免后端未更新导致的显示异常）
      const filteredItems = (data.items || []).filter(it => {
        if (!filterHeadhunter) return true
        const hp = (it.hrPosition || "").toLowerCase()
        return !(hp.includes("猎头") || hp.includes("獵頭"))
      })
      setItems(filteredItems)
      setTotal(data.total || 0)
      setPage(data.page || toPage)
      setSize(data.size || toSize)
    } catch (e) {
      console.error("fetch list failed", e)
    } finally {
      setLoadingList(false)
    }
  }

  // 统计图加载：与列表共享相同筛选条件
  const loadStats = async () => {
    const params = new URLSearchParams()
    if (statuses.length) params.set("statuses", statuses.join(","))
    if (location) params.set("location", location)
    if (experience) params.set("experience", experience)
    if (degree) params.set("degree", degree)
    if (minK) params.set("minK", String(Number(minK)))
    if (maxK) params.set("maxK", String(Number(maxK)))
    if (keyword) params.set("keyword", keyword)
    if (startTime) params.set("startTime", startTime)
    if (endTime) params.set("endTime", endTime)
    if (filterHeadhunter) params.set("filterHeadhunter", "true")

    try {
      setLoadingStats(true)
      const res = await fetch(`${API_BASE}/api/boss/stats?${params.toString()}`)
      const data: StatsResponse = await res.json()
      setStats(data)
    } catch (e) {
      console.error("fetch stats failed", e)
    } finally {
      setLoadingStats(false)
    }
  }

  useEffect(() => {
    loadList(1, size)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  const onReload = async () => {
    try {
      setReloading(true)
      const res = await fetch(`${API_BASE}/api/boss/reload`)
      const data = await res.json()
      console.log("reload", data)
      await loadList(1, size)
      await loadStats()
    } catch (e) {
      console.error("reload failed", e)
    } finally {
      setReloading(false)
    }
  }

  const exportCSV = async () => {
    try {
      setExporting(true)
      // 组装当前筛选条件
      const baseParams = new URLSearchParams()
      if (statuses.length) baseParams.set("statuses", statuses.join(","))
      if (location) baseParams.set("location", location)
      if (experience) baseParams.set("experience", experience)
      if (degree) baseParams.set("degree", degree)
      if (minK) baseParams.set("minK", String(Number(minK)))
      if (maxK) baseParams.set("maxK", String(Number(maxK)))
      if (keyword) baseParams.set("keyword", keyword)
      if (startTime) baseParams.set("startTime", startTime)
      if (endTime) baseParams.set("endTime", endTime)
      if (filterHeadhunter) baseParams.set("filterHeadhunter", "true")

      // 分页抓取，直到获取全部数据
      const pageSize = 1000
      let currentPage = 1
      let all: BossJob[] = []
      let totalCount = 0

      while (true) {
        const params = new URLSearchParams(baseParams)
        params.set("page", String(currentPage))
        params.set("size", String(pageSize))
        const res = await fetch(`${API_BASE}/api/boss/list?${params.toString()}`)
        const data: PagedResult = await res.json()
        let chunk = data.items || []
        // 导出也做兜底过滤，确保CSV不含猎头岗位
        if (filterHeadhunter) {
          chunk = chunk.filter(it => {
            const hp = (it.hrPosition || "").toLowerCase()
            return !(hp.includes("猎头") || hp.includes("獵頭"))
          })
        }
        if (currentPage === 1) totalCount = data.total || chunk.length
        all = all.concat(chunk)
        if (all.length >= totalCount || chunk.length === 0) break
        currentPage += 1
      }

      const header = [
        "公司名称",
        "岗位名称",
        "薪资",
        "工作地点",
        "经验",
        "学历",
        "HR",
        "投递状态",
        "链接",
        "创建时间",
      ]
      const rows = all.map((it) => [
        it.companyName || "",
        it.jobName || "",
        it.salary || "",
        it.location || "",
        it.experience || "",
        it.degree || "",
        it.hrName || "",
        it.deliveryStatus || "",
        it.jobUrl || "",
        it.createdAt || "",
      ])
      const csv = [header, ...rows]
        .map((r) => r.map((v) => (String(v).includes(",") ? `"${String(v).replace(/"/g, '""')}"` : String(v))).join(","))
        .join("\n")
      const blob = new Blob([csv], { type: "text/csv;charset=utf-8;" })
      const url = URL.createObjectURL(blob)
      const a = document.createElement("a")
      a.href = url
      a.download = `boss_jobs_${new Date().toISOString().slice(0, 10)}.csv`
      a.click()
      URL.revokeObjectURL(url)
    } catch (e) {
      console.error("export CSV failed", e)
      alert("导出失败，请稍后重试")
    } finally {
      setExporting(false)
    }
  }

  // 状态标签样式（中性底色 + 克制的语义色）
  const badgeClass = (kind: "delivery" | "hr" | "recruitment", value?: string) => {
    const base = "inline-block px-2 py-0.5 rounded-md text-xs font-medium whitespace-nowrap"
    const v = (value || "").trim()
    if (kind === "delivery") {
      // 投递状态语义色：已投递绿、未投递蓝、已过滤琥珀、失败红
      if (v.includes("已投递")) return `${base} bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-400`
      if (v.includes("未投递")) return `${base} bg-blue-50 text-blue-700 dark:bg-blue-950/40 dark:text-blue-400`
      if (v.includes("已过滤")) return `${base} bg-amber-50 text-amber-700 dark:bg-amber-950/40 dark:text-amber-400`
      if (v.includes("失败")) return `${base} bg-red-50 text-red-700 dark:bg-red-950/40 dark:text-red-400`
      return `${base} bg-muted text-muted-foreground`
    }
    if (kind === "hr") {
      if (/刚|在线|今日/.test(v)) return `${base} bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-400`
      if (/小时|近/.test(v)) return `${base} bg-amber-50 text-amber-700 dark:bg-amber-950/40 dark:text-amber-400`
      return `${base} bg-muted text-muted-foreground`
    }
    // recruitment
    if (/暂停|关闭|下线|结束/.test(v)) return `${base} bg-muted text-muted-foreground`
    if (/急/.test(v)) return `${base} bg-red-50 text-red-700 dark:bg-red-950/40 dark:text-red-400`
    if (/招|招聘|中/.test(v)) return `${base} bg-muted text-foreground`
    return `${base} bg-muted text-muted-foreground`
  }

  const kpiCards = useMemo(() => {
    const k = stats?.kpi
    return [
      { title: "总岗位数", value: k?.total ?? 0 },
      { title: "已投递", value: k?.delivered ?? 0 },
      { title: "未投递", value: k?.pending ?? 0 },
      { title: "已过滤", value: k?.filtered ?? 0 },
      { title: "投递失败", value: k?.failed ?? 0 },
      { title: "平均月薪(K)", value: k?.avgMonthlyK ?? 0 },
    ]
  }, [stats])

  return (
    <div className="w-full min-w-0 space-y-5">
      {showHeader && (
        <PageHeader
          title="Boss 投递分析"
          icon={<BossIcon />}
          brand="boss"
        />
      )}

      {/* KPI 卡片：响应式网格，紧凑展示 */}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-6">
        {kpiCards.map((c, idx) => (
          <Card key={idx} className="min-w-0 border">
            <CardContent className="p-4">
              <p className="truncate text-xs font-medium text-muted-foreground">{c.title}</p>
              <p className="mt-1 text-xl font-semibold tabular-nums text-foreground">{c.value}</p>
            </CardContent>
          </Card>
        ))}
      </div>

      {/* 筛选与操作：顶部标题+状态组，中部筛选项网格，底部操作按钮条 */}
      <Card className="min-w-0 overflow-hidden">
        <CardHeader className="space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <CardTitle className="text-base">筛选与操作</CardTitle>
            <div className="flex flex-wrap items-center gap-2">
              {statusOptions.map((s) => (
                <label
                  key={s}
                  className={`inline-flex cursor-pointer items-center gap-2 rounded-md border px-2.5 py-1.5 text-sm transition-colors ${
                    statuses.includes(s)
                      ? "border-primary/30 bg-accent font-medium text-foreground"
                      : "border-border bg-background text-muted-foreground hover:bg-accent hover:text-foreground"
                  }`}
                >
                  <input
                    type="checkbox"
                    checked={statuses.includes(s)}
                    onChange={(e) => {
                      setStatuses((prev) => {
                        if (e.target.checked) return Array.from(new Set([...prev, s]))
                        return prev.filter((x) => x !== s)
                      })
                    }}
                    className="sr-only peer"
                  />
                  <span className="inline-flex h-4 w-4 items-center justify-center rounded border border-input bg-background text-[10px] text-primary-foreground peer-checked:border-primary peer-checked:bg-primary">
                    {statuses.includes(s) && <Check className="h-3 w-3" strokeWidth={3} />}
                  </span>
                  {s}
                </label>
              ))}
            </div>
          </div>
        </CardHeader>
        <CardContent className="space-y-3">
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-6">
            <div className="min-w-0">
              <Label>城市</Label>
              <Input value={location} onChange={(e) => setLocation(e.target.value)} placeholder="如：深圳" />
            </div>
            <div className="min-w-0">
              <Label>经验</Label>
              <Input value={experience} onChange={(e) => setExperience(e.target.value)} placeholder="如：3-5年" />
            </div>
            <div className="min-w-0">
              <Label>学历</Label>
              <Input value={degree} onChange={(e) => setDegree(e.target.value)} placeholder="如：本科" />
            </div>
            <div className="min-w-0">
              <Label>最低月薪(K)</Label>
              <Input type="number" value={minK} onChange={(e) => setMinK(e.target.value)} placeholder="10" />
            </div>
            <div className="min-w-0">
              <Label>最高月薪(K)</Label>
              <Input type="number" value={maxK} onChange={(e) => setMaxK(e.target.value)} placeholder="30" />
            </div>
            <div className="min-w-0">
              <Label>关键词</Label>
              <Input value={keyword} onChange={(e) => setKeyword(e.target.value)} placeholder="公司/岗位/HR" />
            </div>
            <div className="min-w-0">
              <Label>投递开始日期</Label>
              <Input
                type="date"
                value={startTime}
                onChange={(e) => setStartTime(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter") {
                    e.preventDefault()
                    loadList(1, size)
                    loadStats()
                  }
                }}
              />
            </div>
            <div className="min-w-0">
              <Label>投递结束日期</Label>
              <Input
                type="date"
                value={endTime}
                onChange={(e) => setEndTime(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter") {
                    e.preventDefault()
                    loadList(1, size)
                    loadStats()
                  }
                }}
              />
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2.5 pt-1">
            <Button
              onClick={async () => {
                await loadList(1, size)
                await loadStats()
              }}
              disabled={loadingList}
            >
              <BiBarChart className="mr-2" /> 应用筛选
            </Button>
            <Button variant="outline" onClick={exportCSV} disabled={exporting}>
              <BiDownload className="mr-2" /> {exporting ? "导出中..." : "导出CSV"}
            </Button>
            <Button variant="outline" onClick={onReload} disabled={reloading}>
              <BiRefresh className="mr-2" /> 刷新数据
            </Button>
            {/* 过滤猎头开关与其他操作按钮同处底部操作条，自动换行 */}
            <label
              className={`inline-flex cursor-pointer items-center gap-2 rounded-md border px-2.5 py-1.5 text-sm transition-colors ${
                filterHeadhunter
                  ? "border-primary/30 bg-accent font-medium text-foreground"
                  : "border-border bg-background text-muted-foreground hover:bg-accent hover:text-foreground"
              }`}
            >
              <input
                type="checkbox"
                checked={filterHeadhunter}
                onChange={(e) => setFilterHeadhunter(e.target.checked)}
                className="sr-only peer"
              />
              <span className="inline-flex h-4 w-4 items-center justify-center rounded border border-input bg-background text-[10px] text-primary-foreground peer-checked:border-primary peer-checked:bg-primary">
                {filterHeadhunter && <Check className="h-3 w-3" strokeWidth={3} />}
              </span>
              过滤猎头岗位
            </label>
          </div>
        </CardContent>
      </Card>

      {/* 图表区：每个卡片限制宽度并裁剪溢出，canvas 包裹在固定高度容器内 */}
      <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiPieChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 投递状态分布</CardTitle>
          </CardHeader>
          <CardContent>
            {stats ? (
              <ChartCanvas
                type="pie"
                labels={stats.charts.byStatus.map((x) => x.name)}
                data={stats.charts.byStatus.map((x) => x.value)}
                colors={getStatusColors(stats.charts.byStatus.map((x) => x.name))}
              />
            ) : (
              <div className="h-64 flex items-center justify-center border-2 border-dashed rounded-lg text-muted-foreground">
                加载中...
              </div>
            )}
          </CardContent>
        </Card>

        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 行业TOP10</CardTitle>
          </CardHeader>
          <CardContent>
            {stats ? (
              <ChartCanvas
                type="bar"
                labels={stats.charts.byIndustry.map((x) => x.name)}
                data={stats.charts.byIndustry.map((x) => x.value)}
                colors={INDUSTRY_COLORS}
              />
            ) : (
              <div className="h-64 flex items-center justify-center border-2 border-dashed rounded-lg text-muted-foreground">加载中...</div>
            )}
          </CardContent>
        </Card>

        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 公司岗位数TOP10</CardTitle>
          </CardHeader>
          <CardContent>
            {stats ? (
              <ChartCanvas type="bar" labels={stats.charts.byCompany.map((x) => x.name)} data={stats.charts.byCompany.map((x) => x.value)} colors={COMPANY_COLORS} />
            ) : (
              <div className="h-64 flex items-center justify-center border-2 border-dashed rounded-lg text-muted-foreground">加载中...</div>
            )}
          </CardContent>
        </Card>

        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 经验分布</CardTitle>
          </CardHeader>
          <CardContent>
            {stats ? (
              <ChartCanvas type="bar" labels={stats.charts.byExperience.map((x) => x.name)} data={stats.charts.byExperience.map((x) => x.value)} colors={EXPERIENCE_COLORS} />
            ) : (
              <div className="h-64 flex items-center justify-center border-2 border-dashed rounded-lg text-muted-foreground">加载中...</div>
            )}
          </CardContent>
        </Card>

        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 学历分布</CardTitle>
          </CardHeader>
          <CardContent>
            {stats ? (
              <ChartCanvas type="bar" labels={stats.charts.byDegree.map((x) => x.name)} data={stats.charts.byDegree.map((x) => x.value)} colors={DEGREE_COLORS} />
            ) : (
              <div className="h-64 flex items-center justify-center border-2 border-dashed rounded-lg text-muted-foreground">加载中...</div>
            )}
          </CardContent>
        </Card>

        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiLineChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 薪资区间分布</CardTitle>
          </CardHeader>
          <CardContent>
            {stats ? (
              <ChartCanvas type="line" labels={stats.charts.salaryBuckets.map((x) => x.bucket)} data={stats.charts.salaryBuckets.map((x) => x.value)} color="#0EA5E9" />
            ) : (
              <div className="h-64 flex items-center justify-center border-2 border-dashed rounded-lg text-muted-foreground">加载中...</div>
            )}
          </CardContent>
        </Card>
      </div>

      {/* 列表 */}
      <Card className="min-w-0 overflow-hidden">
        <CardHeader>
          <CardTitle className="text-base flex items-center gap-2"><BiBriefcase className="h-4 w-4 shrink-0 text-muted-foreground" /> 岗位数据</CardTitle>
        </CardHeader>
        <CardContent>
          {/* 仅表格容器内部横向滚动，避免撑破整页 */}
          <div className="w-full overflow-x-auto rounded-lg border border-border">
            <table className="w-full table-fixed min-w-[2400px] bg-card">
              <thead>
                <tr className="border-b border-border bg-muted/60">
                  <th className="w-40 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">公司名称</th>
                  <th className="w-48 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">岗位名称</th>
                  <th className="w-24 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">薪资</th>
                  <th className="w-24 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">地点</th>
                  <th className="w-24 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">经验</th>
                  <th className="w-20 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">学历</th>
                  <th className="w-28 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">HR</th>
                  <th className="w-32 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">HR职位</th>
                  <th className="w-32 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">HR活跃</th>
                  <th className="w-24 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">投递状态</th>
                  <th className="w-24 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">招聘状态</th>
                  <th className="w-16 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">链接</th>
                  <th className="w-48 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">公司地址</th>
                  <th className="w-28 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">行业</th>
                  <th className="w-28 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">公司规模</th>
                  <th className="w-28 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">融资阶段</th>
                  <th className="w-48 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">公司介绍</th>
                  <th className="w-48 px-4 py-3 text-left text-xs font-semibold text-muted-foreground border-r border-border">岗位描述</th>
                  <th className="w-28 px-4 py-3 text-left text-xs font-semibold text-muted-foreground">创建时间</th>
                </tr>
              </thead>
              <tbody>
                {items.length === 0 ? (
                  <tr>
                    <td colSpan={19} className="px-4 py-12 text-center text-muted-foreground">
                      <div className="flex flex-col items-center gap-3">
                        <BiBriefcase className="text-4xl text-muted-foreground/50" />
                        <p className="text-sm">暂无数据</p>
                      </div>
                    </td>
                  </tr>
                ) : (
                  items.map((it, idx) => (
                    <tr
                      key={it.id}
                      className={`group transition-colors border-b border-border last:border-b-0 hover:bg-muted/40 ${
                        idx % 2 === 0 ? 'bg-card' : 'bg-muted/20'
                      }`}
                    >
                      <td className="px-4 py-3 text-sm leading-6 align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.companyName || '-'} onClick={() => openTextDialog("公司名称", it.companyName)}>{it.companyName || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.jobName || '-'} onClick={() => openTextDialog("岗位名称", it.jobName)}>{it.jobName || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 whitespace-nowrap align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.salary || '-'} onClick={() => openTextDialog("薪资", it.salary)}>{it.salary || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 whitespace-nowrap align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.location || '-'} onClick={() => openTextDialog("地点", it.location)}>{it.location || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 whitespace-nowrap align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.experience || '-'} onClick={() => openTextDialog("经验", it.experience)}>{it.experience || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 whitespace-nowrap align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.degree || '-'} onClick={() => openTextDialog("学历", it.degree)}>{it.degree || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.hrName || '-'} onClick={() => openTextDialog("HR", it.hrName)}>{it.hrName || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.hrPosition || '-'} onClick={() => openTextDialog("HR职位", it.hrPosition)}>{it.hrPosition || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 whitespace-nowrap align-top border-r border-border">
                        <button className={badgeClass("hr", it.hrActiveStatus)} title={it.hrActiveStatus} onClick={() => openTextDialog("HR活跃", it.hrActiveStatus)}>{it.hrActiveStatus || "-"}</button>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 whitespace-nowrap align-top border-r border-border">
                        <button className={badgeClass("delivery", it.deliveryStatus)} title={it.deliveryStatus} onClick={() => openTextDialog("投递状态", it.deliveryStatus)}>{it.deliveryStatus || "-"}</button>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 whitespace-nowrap align-top border-r border-border">
                        <button className={badgeClass("recruitment", it.recruitmentStatus)} title={it.recruitmentStatus} onClick={() => openTextDialog("招聘状态", it.recruitmentStatus)}>{it.recruitmentStatus || "-"}</button>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 whitespace-nowrap align-top border-r border-border">
                        {it.jobUrl ? (
                          <a href={it.jobUrl} className="text-primary underline hover:text-primary/80 transition-colors" target="_blank" rel="noreferrer">链接</a>
                        ) : (
                          "-"
                        )}
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.companyAddress || '-'} onClick={() => openTextDialog("公司地址", it.companyAddress)}>{it.companyAddress || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.industry || '-'} onClick={() => openTextDialog("行业", it.industry)}>{it.industry || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.companyScale || '-'} onClick={() => openTextDialog("公司规模", it.companyScale)}>{it.companyScale || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.financingStage || '-'} onClick={() => openTextDialog("融资阶段", it.financingStage)}>{it.financingStage || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.introduce || '-'} onClick={() => openTextDialog("公司介绍", it.introduce)}>{it.introduce || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 align-top border-r border-border">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={it.jobDescription || '-'} onClick={() => openTextDialog("岗位描述", it.jobDescription)}>{it.jobDescription || '-'}</div>
                      </td>
                      <td className="px-4 py-3 text-sm leading-6 whitespace-nowrap align-top">
                        <div className="truncate cursor-pointer hover:text-primary transition-colors" title={formatDateOnly(it.createdAt) || '-'} onClick={() => openTextDialog("创建时间", formatDateOnly(it.createdAt))}>{formatDateOnly(it.createdAt) || '-'}</div>
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>

          <div className="mt-4 flex flex-wrap items-center gap-3">
            <Button variant="outline" onClick={() => loadList(Math.max(1, page - 1), size)} disabled={loadingList || page <= 1}>上一页</Button>
            <div className="text-sm">第 {page} 页 / 共 {Math.max(1, Math.ceil(total / size))} 页</div>
            <Button variant="outline" onClick={() => loadList(page + 1, size)} disabled={loadingList || page >= Math.ceil(total / size)}>下一页</Button>
            {/* 自定义页码与每页条数 */}
            <div className="flex flex-wrap items-center gap-2 sm:ml-4">
              <Label className="text-sm">页码</Label>
              <Input
                type="number"
                value={inputPage}
                onChange={(e) => setInputPage(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter") {
                    const toPage = Math.max(1, Number(inputPage) || 1)
                    loadList(toPage, size)
                  }
                }}
                className="h-8 w-20"
              />
              <Label className="text-sm">每页</Label>
              <Select
                value={String(inputSize)}
                onChange={(e) => {
                  const v = Number(e.target.value)
                  setInputSize(v)
                  loadList(1, Math.max(1, v))
                }}
                className="h-8 w-28"
              >
                <option value="20">20</option>
                <option value="50">50</option>
                <option value="100">100</option>
                <option value="200">200</option>
              </Select>
              <span className="text-sm text-muted-foreground">条</span>
            </div>
            <div className="ml-auto text-sm text-muted-foreground">共 {total} 条</div>
          </div>
      </CardContent>
      </Card>

      {/* 查看全文弹框 */}
      {showTextDialog && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 dark:bg-black/60" role="dialog" aria-modal="true">
          <div className="w-[92%] max-w-3xl rounded-lg border border-border bg-card shadow-lg">
            <Card className="border-0 shadow-none">
              <CardHeader className="pb-2">
                <CardTitle className="flex items-center gap-2 text-base">{textDialogTitle}</CardTitle>
              </CardHeader>
              <CardContent className="pt-0">
                <textarea
                  ref={textAreaRef}
                  readOnly
                  value={textDialogContent || ''}
                  className="h-[50vh] w-full rounded-md border border-input bg-muted/30 p-2 text-sm leading-6 text-foreground"
                />
                <div className="mt-4 flex justify-end gap-2">
                  <Button variant="outline" onClick={selectDialogText}>全选</Button>
                  <Button variant="outline" onClick={copyDialogText}>复制</Button>
                  <Button onClick={() => setShowTextDialog(false)}>关闭</Button>
                </div>
              </CardContent>
            </Card>
          </div>
        </div>
      )}
    </div>
  )
}