"use client"
// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob

import Chart from "chart.js/auto"

import { useEffect, useMemo, useRef, useState } from "react"
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import PageHeader from "@/app/components/PageHeader"
import { Job51Icon } from "@/app/components/BrandIcons"
import { BiRefresh, BiDownload, BiBarChart, BiLineChart, BiPieChart, BiBriefcase, BiX } from "react-icons/bi"
import { Check } from "lucide-react"
import { API_BASE } from "@/lib/api"

// 51job 投递分析页：KPI、筛选、统计图表与岗位数据列表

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
  }
}

type Job51Item = {
  jobId: number
  companyName?: string
  jobName?: string
  salary?: string
  location?: string
  experience?: string
  degree?: string
  hrName?: string
  deliveryStatus?: string
  jobUrl?: string
  publishTime?: string
  createdAt?: string
  industry?: string
  companyScale?: string
}

type PagedResult51 = {
  items: Job51Item[]
  total: number
  page: number
  size: number
}

// 筛选条件集合（用于请求列表与统计数据）
type FilterState = {
  statuses: string[]
  location: string
  experience: string
  degree: string
  minK: string
  maxK: string
  keyword: string
  startTime: string
  endTime: string
}

const EMPTY_FILTERS: FilterState = {
  statuses: [],
  location: "",
  experience: "",
  degree: "",
  minK: "",
  maxK: "",
  keyword: "",
  startTime: "",
  endTime: "",
}

// 多彩高区分度分类调色板（10 色）
const CATEGORY_COLORS = [
  "#2563EB", "#10B981", "#F59E0B", "#8B5CF6", "#EC4899", "#0EA5E9", "#F97316", "#14B8A6", "#6366F1", "#EF4444"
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

// 不同图表维度使用差异化主题色数组
const INDUSTRY_COLORS = ["#2563EB", "#3B82F6", "#0EA5E9", "#6366F1", "#8B5CF6", "#14B8A6", "#10B981", "#F59E0B", "#F97316", "#EC4899"]
const COMPANY_COLORS = ["#8B5CF6", "#6366F1", "#2563EB", "#0EA5E9", "#14B8A6", "#10B981", "#F59E0B", "#F97316", "#EC4899", "#EF4444"]
const EXPERIENCE_COLORS = ["#10B981", "#14B8A6", "#0EA5E9", "#3B82F6", "#6366F1", "#8B5CF6", "#EC4899", "#F97316", "#F59E0B", "#EF4444"]
const DEGREE_COLORS = ["#F59E0B", "#F97316", "#EC4899", "#8B5CF6", "#6366F1", "#2563EB", "#0EA5E9", "#14B8A6", "#10B981", "#EF4444"]

// 拼接筛选参数，供列表与统计接口复用
function buildFilterParams(f: FilterState): URLSearchParams {
  const params = new URLSearchParams()
  if (f.statuses.length) params.set("statuses", f.statuses.join(","))
  if (f.location) params.set("location", f.location)
  if (f.experience) params.set("experience", f.experience)
  if (f.degree) params.set("degree", f.degree)
  if (f.minK) params.set("minK", String(Number(f.minK)))
  if (f.maxK) params.set("maxK", String(Number(f.maxK)))
  if (f.keyword) params.set("keyword", f.keyword)
  if (f.startTime) params.set("startTime", f.startTime)
  if (f.endTime) params.set("endTime", f.endTime)
  return params
}

// 判断图表数据是否为空（无分类或全部为 0）
function isEmptySeries(labels: string[], data: number[]): boolean {
  if (labels.length === 0 || data.length === 0) return true
  return data.every((v) => !v)
}

// 将日期字符串格式化为 YYYY-MM-DD
function formatDateOnly(s?: string): string {
  if (!s) return ""
  const d = new Date(s)
  if (!isNaN(d.getTime())) {
    const y = d.getFullYear()
    const m = String(d.getMonth() + 1).padStart(2, "0")
    const day = String(d.getDate()).padStart(2, "0")
    return `${y}-${m}-${day}`
  }
  return s.slice(0, 10)
}

// 图表空态占位（无 mock 数据）
function ChartEmpty() {
  return (
    <div className="flex h-64 items-center justify-center rounded-lg border border-dashed border-border text-sm text-muted-foreground">
      暂无统计数据
    </div>
  )
}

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
  const [items, setItems] = useState<Job51Item[]>([])
  const [total, setTotal] = useState(0)
  const [page, setPage] = useState(1)
  const [size, setSize] = useState(20)
  const [inputPage, setInputPage] = useState<number | string>(1)
  const [inputSize, setInputSize] = useState<number | string>(20)

  const [statuses, setStatuses] = useState<string[]>([])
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
  // 当前查看详情的岗位（null 表示弹窗关闭）
  const [activeJob, setActiveJob] = useState<Job51Item | null>(null)

  const statusOptions = ["未投递", "已投递"]

  // 取当前筛选条件快照
  const currentFilters = (): FilterState => ({ statuses, location, experience, degree, minK, maxK, keyword, startTime, endTime })

  useEffect(() => { setInputPage(page) }, [page])
  useEffect(() => { setInputSize(size) }, [size])

  const loadList = async (toPage = page, toSize = size, filters: FilterState = currentFilters()) => {
    const params = buildFilterParams(filters)
    params.set("page", String(toPage))
    params.set("size", String(toSize))
    try {
      setLoadingList(true)
      const res = await fetch(`${API_BASE}/api/51job/list?${params.toString()}`)
      const data: PagedResult51 = await res.json()
      setItems(data.items || [])
      setTotal(data.total || 0)
      setPage(data.page || toPage)
      setSize(data.size || toSize)
    } catch (e) {
      console.error("fetch list failed", e)
    } finally {
      setLoadingList(false)
    }
  }

  const loadStats = async (filters: FilterState = currentFilters()) => {
    const params = buildFilterParams(filters)
    try {
      setLoadingStats(true)
      const res = await fetch(`${API_BASE}/api/51job/stats?${params.toString()}`)
      const data: StatsResponse = await res.json()
      setStats(data)
    } catch (e) {
      console.error("fetch stats failed", e)
    } finally {
      setLoadingStats(false)
    }
  }

  // 初始化：同时加载列表与统计数据，避免进入页面 KPI 为 0、图表长期停留在加载中
  useEffect(() => {
    loadList(1, size)
    loadStats()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  // 应用筛选：重置到第一页并同步刷新图表统计
  const applyFilters = async () => {
    const f = currentFilters()
    await loadList(1, size, f)
    await loadStats(f)
  }

  // 重置筛选：清空全部条件并重新拉取真实数据
  const resetFilters = async () => {
    setStatuses([])
    setLocation("")
    setExperience("")
    setDegree("")
    setMinK("")
    setMaxK("")
    setKeyword("")
    setStartTime("")
    setEndTime("")
    await loadList(1, size, EMPTY_FILTERS)
    await loadStats(EMPTY_FILTERS)
  }

  // 输入框回车触发筛选
  const onFilterKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === "Enter") {
      e.preventDefault()
      applyFilters()
    }
  }

  const onReload = async () => {
    try {
      setReloading(true)
      const res = await fetch(`${API_BASE}/api/51job/reload`)
      const data = await res.json()
      console.log("reload", data)
      const f = currentFilters()
      await loadList(1, size, f)
      await loadStats(f)
    } catch (e) {
      console.error("reload failed", e)
    } finally {
      setReloading(false)
    }
  }

  // 详情弹窗打开时监听 Esc 关闭
  useEffect(() => {
    if (!activeJob) return
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") setActiveJob(null)
    }
    window.addEventListener("keydown", onKey)
    return () => window.removeEventListener("keydown", onKey)
  }, [activeJob])

  const exportCSV = async () => {
    try {
      setExporting(true)
      const baseParams = buildFilterParams(currentFilters())

      const pageSize = 1000
      let currentPage = 1
      let all: Job51Item[] = []
      let totalCount = 0
      while (true) {
        const params = new URLSearchParams(baseParams)
        params.set("page", String(currentPage))
        params.set("size", String(pageSize))
        const res = await fetch(`${API_BASE}/api/51job/list?${params.toString()}`)
        const data: PagedResult51 = await res.json()
        const chunk = data.items || []
        if (currentPage === 1) totalCount = data.total || chunk.length
        all = all.concat(chunk)
        if (all.length >= totalCount || chunk.length === 0) break
        currentPage += 1
      }

      const header = ["公司名称", "岗位名称", "薪资", "地点", "经验", "学历", "HR", "投递状态", "链接", "行业", "公司规模", "发布时间", "创建时间"]
      const rows = all.map((it) => [
        it.companyName || "", it.jobName || "", it.salary || "", it.location || "", it.experience || "", it.degree || "", it.hrName || "", it.deliveryStatus || "", it.jobUrl || "", it.industry || "", it.companyScale || "", it.publishTime || "", it.createdAt || ""
      ])
      const csv = [header, ...rows].map((r) => r.map((v) => (String(v).includes(",") ? `"${String(v).replace(/"/g, '""')}"` : String(v))).join(",")).join("\n")
      const blob = new Blob([csv], { type: "text/csv;charset=utf-8;" })
      const url = URL.createObjectURL(blob)
      const a = document.createElement("a")
      a.href = url
      a.download = `job51_jobs_${new Date().toISOString().slice(0, 10)}.csv`
      a.click()
      URL.revokeObjectURL(url)
    } catch (e) {
      console.error("export CSV failed", e)
      alert("导出失败，请稍后重试")
    } finally {
      setExporting(false)
    }
  }

  const kpiCards = useMemo(() => {
    const k = stats?.kpi
    return [
      { title: "总岗位数", value: k?.total ?? 0 },
      { title: "已投递", value: k?.delivered ?? 0 },
      { title: "未投递", value: k?.pending ?? 0 },
      { title: "平均月薪(K)", value: k?.avgMonthlyK ?? 0 },
    ]
  }, [stats])

  // 预计算图表数据，保持数组引用稳定，避免无意义重绘
  const chartSeries = useMemo(() => {
    if (!stats) return null
    return {
      byStatus: { labels: stats.charts.byStatus.map((x) => x.name), data: stats.charts.byStatus.map((x) => x.value) },
      byIndustry: { labels: stats.charts.byIndustry.map((x) => x.name), data: stats.charts.byIndustry.map((x) => x.value) },
      byCompany: { labels: stats.charts.byCompany.map((x) => x.name), data: stats.charts.byCompany.map((x) => x.value) },
      byExperience: { labels: stats.charts.byExperience.map((x) => x.name), data: stats.charts.byExperience.map((x) => x.value) },
      byDegree: { labels: stats.charts.byDegree.map((x) => x.name), data: stats.charts.byDegree.map((x) => x.value) },
      salaryBuckets: { labels: stats.charts.salaryBuckets.map((x) => x.bucket), data: stats.charts.salaryBuckets.map((x) => x.value) },
    }
  }, [stats])

  // 投递状态标签语义色：已投递绿、未投递蓝、已过滤琥珀、失败红
  const deliveryBadgeClass = (value?: string) => {
    const base = "inline-flex items-center px-2 py-0.5 rounded-md text-xs font-medium whitespace-nowrap"
    const v = (value || "").trim()
    if (v.includes("已投递")) return `${base} bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-400`
    if (v.includes("未投递")) return `${base} bg-blue-50 text-blue-700 dark:bg-blue-950/40 dark:text-blue-400`
    if (v.includes("已过滤")) return `${base} bg-amber-50 text-amber-700 dark:bg-amber-950/40 dark:text-amber-400`
    if (v.includes("失败")) return `${base} bg-red-50 text-red-700 dark:bg-red-950/40 dark:text-red-400`
    return `${base} bg-muted text-muted-foreground`
  }

  // 拼接副行元信息（过滤空值）
  const joinMeta = (...parts: Array<string | undefined>) => {
    const arr = parts.map((p) => (p || "").trim()).filter(Boolean)
    return arr.length ? arr.join(" · ") : "-"
  }

  const totalPages = Math.max(1, Math.ceil(total / size))

  // 图表加载态与空态统一渲染
  const renderChart = (
    series: { labels: string[]; data: number[] } | undefined,
    canvas: React.ReactNode
  ) => {
    if (!stats) {
      return <div className="flex h-64 items-center justify-center rounded-lg border border-dashed border-border text-sm text-muted-foreground">加载中...</div>
    }
    if (!series || isEmptySeries(series.labels, series.data)) return <ChartEmpty />
    return canvas
  }

  return (
    <div className="w-full min-w-0 space-y-5">
      {showHeader && (
        <PageHeader title="51job 投递分析" icon={<Job51Icon />} brand="job51" />
      )}

      {/* KPI 卡片：响应式网格，紧凑展示 */}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4">
        {kpiCards.map((c, idx) => (
          <Card key={idx} className="min-w-0 border">
            <CardContent className="p-4">
              <p className="truncate text-xs font-medium text-muted-foreground">{c.title}</p>
              <p className="mt-1 text-xl font-semibold tabular-nums text-foreground">{c.value}</p>
            </CardContent>
          </Card>
        ))}
      </div>

      {/* 操作栏：顶部标题+状态组，中部筛选项网格，底部操作按钮条 */}
      <Card className="min-w-0 overflow-hidden">
        <CardHeader className="space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <CardTitle className="text-base">筛选与操作</CardTitle>
            <div className="flex flex-wrap items-center gap-2">
              {statusOptions.map((s) => (
                <label key={s} className={`inline-flex cursor-pointer items-center gap-2 rounded-md border px-2.5 py-1.5 text-sm transition-colors ${statuses.includes(s) ? "border-primary/30 bg-accent font-medium text-foreground" : "border-border bg-background text-muted-foreground hover:bg-accent hover:text-foreground"}`}>
                  <input type="checkbox" checked={statuses.includes(s)} onChange={(e) => { setStatuses((prev) => e.target.checked ? Array.from(new Set([...prev, s])) : prev.filter((x) => x !== s)) }} className="sr-only peer" />
                  <span className="inline-flex h-4 w-4 items-center justify-center rounded border border-input bg-background text-[10px] text-primary-foreground peer-checked:border-primary peer-checked:bg-primary">{statuses.includes(s) && <Check className="h-3 w-3" strokeWidth={3} />}</span>
                  {s}
                </label>
              ))}
            </div>
          </div>
        </CardHeader>
        <CardContent className="space-y-3">
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-6">
            <div className="min-w-0"><Label>城市</Label><Input value={location} onChange={(e) => setLocation(e.target.value)} onKeyDown={onFilterKeyDown} placeholder="如：深圳" /></div>
            <div className="min-w-0"><Label>经验</Label><Input value={experience} onChange={(e) => setExperience(e.target.value)} onKeyDown={onFilterKeyDown} placeholder="如：3-5年" /></div>
            <div className="min-w-0"><Label>学历</Label><Input value={degree} onChange={(e) => setDegree(e.target.value)} onKeyDown={onFilterKeyDown} placeholder="如：本科" /></div>
            <div className="min-w-0"><Label>最低月薪(K)</Label><Input type="number" value={minK} onChange={(e) => setMinK(e.target.value)} onKeyDown={onFilterKeyDown} placeholder="10" /></div>
            <div className="min-w-0"><Label>最高月薪(K)</Label><Input type="number" value={maxK} onChange={(e) => setMaxK(e.target.value)} onKeyDown={onFilterKeyDown} placeholder="30" /></div>
            <div className="min-w-0"><Label>关键词</Label><Input value={keyword} onChange={(e) => setKeyword(e.target.value)} onKeyDown={onFilterKeyDown} placeholder="公司/岗位/HR" /></div>
            <div className="min-w-0"><Label>投递开始日期</Label><Input type="date" value={startTime} onChange={(e) => setStartTime(e.target.value)} onKeyDown={onFilterKeyDown} /></div>
            <div className="min-w-0"><Label>投递结束日期</Label><Input type="date" value={endTime} onChange={(e) => setEndTime(e.target.value)} onKeyDown={onFilterKeyDown} /></div>
          </div>
          <div className="flex flex-wrap items-center gap-2.5 pt-1">
            <Button onClick={applyFilters} disabled={loadingList}><BiBarChart className="mr-2" /> 应用筛选</Button>
            <Button variant="outline" onClick={resetFilters} disabled={loadingList}><BiRefresh className="mr-2" /> 重置</Button>
            <Button variant="outline" onClick={exportCSV} disabled={exporting}><BiDownload className="mr-2" /> {exporting ? "导出中..." : "导出CSV"}</Button>
            <Button variant="outline" onClick={onReload} disabled={reloading}><BiRefresh className="mr-2" /> 刷新数据</Button>
          </div>
        </CardContent>
      </Card>

      {/* 图表区：卡片限制宽度并裁剪溢出，canvas 包裹在固定高度容器内 */}
      <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
        <Card className="min-w-0 overflow-hidden">
          <CardHeader><CardTitle className="text-base flex items-center gap-2"><BiPieChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 投递状态分布</CardTitle></CardHeader>
          <CardContent>
            {renderChart(
              chartSeries?.byStatus,
              chartSeries && <ChartCanvas type="pie" labels={chartSeries.byStatus.labels} data={chartSeries.byStatus.data} colors={getStatusColors(chartSeries.byStatus.labels)} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader><CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 行业TOP10</CardTitle></CardHeader>
          <CardContent>
            {renderChart(
              chartSeries?.byIndustry,
              chartSeries && <ChartCanvas type="bar" labels={chartSeries.byIndustry.labels} data={chartSeries.byIndustry.data} colors={INDUSTRY_COLORS} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader><CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 公司岗位数TOP10</CardTitle></CardHeader>
          <CardContent>
            {renderChart(
              chartSeries?.byCompany,
              chartSeries && <ChartCanvas type="bar" labels={chartSeries.byCompany.labels} data={chartSeries.byCompany.data} colors={COMPANY_COLORS} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader><CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 经验分布</CardTitle></CardHeader>
          <CardContent>
            {renderChart(
              chartSeries?.byExperience,
              chartSeries && <ChartCanvas type="bar" labels={chartSeries.byExperience.labels} data={chartSeries.byExperience.data} colors={EXPERIENCE_COLORS} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader><CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 学历分布</CardTitle></CardHeader>
          <CardContent>
            {renderChart(
              chartSeries?.byDegree,
              chartSeries && <ChartCanvas type="bar" labels={chartSeries.byDegree.labels} data={chartSeries.byDegree.data} colors={DEGREE_COLORS} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader><CardTitle className="text-base flex items-center gap-2"><BiLineChart className="h-4 w-4 shrink-0 text-muted-foreground" /> 薪资区间分布</CardTitle></CardHeader>
          <CardContent>
            {renderChart(
              chartSeries?.salaryBuckets,
              chartSeries && <ChartCanvas type="line" labels={chartSeries.salaryBuckets.labels} data={chartSeries.salaryBuckets.data} color="#0EA5E9" />
            )}
          </CardContent>
        </Card>
      </div>

      {/* 列表 */}
      <Card className="min-w-0 overflow-hidden">
        <CardHeader>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <CardTitle className="text-base flex items-center gap-2"><BiBriefcase className="h-4 w-4 shrink-0 text-muted-foreground" /> 岗位数据</CardTitle>
            <span className="inline-flex items-center rounded-full border border-border bg-muted/60 px-2.5 py-0.5 text-xs font-medium tabular-nums text-muted-foreground">共 {total} 条</span>
          </div>
        </CardHeader>
        <CardContent>
          {/* 仅表格容器内部滚动，7 列聚合信息在桌面端一屏完整展示 */}
          <div className="w-full overflow-x-auto rounded-lg border border-border max-h-[600px] overflow-y-auto">
            <table className="w-full min-w-[880px] border-collapse bg-card">
              <thead className="sticky top-0 z-10 border-b border-border bg-muted/80 backdrop-blur-sm">
                <tr>
                  <th className="min-w-[200px] px-4 py-3 text-left text-xs font-semibold text-muted-foreground">岗位信息</th>
                  <th className="min-w-[160px] px-4 py-3 text-left text-xs font-semibold text-muted-foreground">公司信息</th>
                  <th className="whitespace-nowrap px-4 py-3 text-left text-xs font-semibold text-muted-foreground">薪资</th>
                  <th className="min-w-[90px] px-4 py-3 text-left text-xs font-semibold text-muted-foreground">HR</th>
                  <th className="whitespace-nowrap px-4 py-3 text-left text-xs font-semibold text-muted-foreground">投递状态</th>
                  <th className="whitespace-nowrap px-4 py-3 text-left text-xs font-semibold text-muted-foreground">时间</th>
                  <th className="whitespace-nowrap px-4 py-3 text-right text-xs font-semibold text-muted-foreground">操作</th>
                </tr>
              </thead>
              <tbody>
                {loadingList ? (
                  <tr>
                    <td colSpan={7} className="px-4 py-16 text-center text-sm text-muted-foreground">加载中...</td>
                  </tr>
                ) : items.length === 0 ? (
                  <tr>
                    <td colSpan={7} className="px-4 py-16 text-center text-muted-foreground">
                      <div className="flex flex-col items-center gap-3">
                        <BiBriefcase className="text-4xl text-muted-foreground/50" />
                        <p className="text-sm">暂无数据</p>
                      </div>
                    </td>
                  </tr>
                ) : (
                  items.map((it, idx) => (
                    <tr key={it.jobId} className={`group border-b border-border last:border-b-0 transition-colors hover:bg-muted/50 ${idx % 2 === 0 ? "bg-card" : "bg-muted/20"}`}>
                      {/* 岗位信息：岗位名称 + 地点·经验·学历 */}
                      <td className="min-w-[200px] px-4 py-3 align-top">
                        <button
                          type="button"
                          onClick={() => setActiveJob(it)}
                          className="block max-w-[260px] truncate text-left text-sm font-semibold text-foreground hover:text-primary hover:underline"
                          title={it.jobName || "-"}
                        >
                          {it.jobName || "-"}
                        </button>
                        <div className="mt-0.5 max-w-[260px] truncate text-xs text-muted-foreground" title={joinMeta(it.location, it.experience, it.degree)}>
                          {joinMeta(it.location, it.experience, it.degree)}
                        </div>
                      </td>
                      {/* 公司信息：公司名称 + 行业·公司规模 */}
                      <td className="min-w-[160px] px-4 py-3 align-top">
                        <div className="max-w-[200px] truncate text-sm text-foreground" title={it.companyName || "-"}>{it.companyName || "-"}</div>
                        <div className="mt-0.5 max-w-[200px] truncate text-xs text-muted-foreground" title={joinMeta(it.industry, it.companyScale)}>
                          {joinMeta(it.industry, it.companyScale)}
                        </div>
                      </td>
                      {/* 薪资 */}
                      <td className="whitespace-nowrap px-4 py-3 align-top text-sm font-semibold tabular-nums text-foreground">{it.salary || "-"}</td>
                      {/* HR */}
                      <td className="min-w-[90px] px-4 py-3 align-top">
                        <div className="max-w-[120px] truncate text-sm text-foreground" title={it.hrName || "-"}>{it.hrName || "-"}</div>
                      </td>
                      {/* 投递状态 */}
                      <td className="whitespace-nowrap px-4 py-3 align-top">
                        <span className={deliveryBadgeClass(it.deliveryStatus)}>{it.deliveryStatus || "-"}</span>
                      </td>
                      {/* 时间：主行发布时间（无则创建时间），副行入库日期 */}
                      <td className="whitespace-nowrap px-4 py-3 align-top">
                        <div className="text-sm text-foreground" title={it.publishTime || formatDateOnly(it.createdAt) || "-"}>{it.publishTime || formatDateOnly(it.createdAt) || "-"}</div>
                        <div className="mt-0.5 text-xs tabular-nums text-muted-foreground" title={formatDateOnly(it.createdAt) || "-"}>{formatDateOnly(it.createdAt) || "-"}</div>
                      </td>
                      {/* 操作：详情 + 原帖外链 */}
                      <td className="whitespace-nowrap px-4 py-3 text-right align-top">
                        <div className="inline-flex items-center justify-end gap-2">
                          <Button size="sm" variant="outline" className="h-7 px-2.5 text-xs" onClick={() => setActiveJob(it)}>详情</Button>
                          {it.jobUrl && (
                            <a
                              href={it.jobUrl}
                              target="_blank"
                              rel="noreferrer"
                              className="text-xs font-medium text-primary underline-offset-2 hover:underline"
                            >
                              原帖
                            </a>
                          )}
                        </div>
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>

          {/* 分页栏：左分页操作，右跳页/每页条数/总数 */}
          <div className="mt-4 flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <Button variant="outline" size="sm" onClick={() => loadList(Math.max(1, page - 1), size)} disabled={loadingList || page <= 1}>上一页</Button>
              <span className="px-1 text-sm tabular-nums text-muted-foreground">第 {page} / {totalPages} 页</span>
              <Button variant="outline" size="sm" onClick={() => loadList(page + 1, size)} disabled={loadingList || page >= totalPages}>下一页</Button>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <Label className="text-sm text-muted-foreground">页码</Label>
              <Input
                type="number"
                value={inputPage}
                onChange={(e) => setInputPage(e.target.value)}
                onKeyDown={(e) => { if (e.key === "Enter") { const toPage = Math.max(1, Math.min(totalPages, Number(inputPage) || 1)); loadList(toPage, size) } }}
                className="h-8 w-20 tabular-nums"
              />
              <Label className="text-sm text-muted-foreground">每页</Label>
              <select
                value={String(inputSize)}
                onChange={(e) => { const v = Number(e.target.value); setInputSize(v); loadList(1, Math.max(1, v)) }}
                className="h-8 w-20 rounded-md border border-input bg-background px-2 text-sm text-foreground"
              >
                <option value="20">20</option>
                <option value="50">50</option>
                <option value="100">100</option>
                <option value="200">200</option>
              </select>
              <span className="text-sm text-muted-foreground">条</span>
              <span className="ml-2 text-sm tabular-nums text-muted-foreground">共 {total} 条</span>
            </div>
          </div>
        </CardContent>
      </Card>

      {/* 岗位详情弹窗：展示该条真实数据的全部 13 个字段 */}
      {activeJob && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setActiveJob(null)}
          role="dialog"
          aria-modal="true"
        >
          <div
            className="flex max-h-[85vh] w-full max-w-lg flex-col overflow-hidden rounded-lg border border-border bg-card shadow-xl"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between border-b border-border px-5 py-3">
              <h3 className="truncate text-base font-semibold text-foreground" title={activeJob.jobName || "-"}>岗位详情</h3>
              <button
                type="button"
                onClick={() => setActiveJob(null)}
                className="inline-flex h-8 w-8 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
                aria-label="关闭"
              >
                <BiX className="h-5 w-5" />
              </button>
            </div>
            <div className="overflow-y-auto px-5 py-4">
              <dl className="divide-y divide-border text-sm">
                {([
                  ["公司", activeJob.companyName || "-"],
                  ["行业", activeJob.industry || "-"],
                  ["规模", activeJob.companyScale || "-"],
                  ["岗位", activeJob.jobName || "-"],
                  ["薪资", activeJob.salary || "-"],
                  ["地点", activeJob.location || "-"],
                  ["经验", activeJob.experience || "-"],
                  ["学历", activeJob.degree || "-"],
                  ["HR", activeJob.hrName || "-"],
                  ["投递状态", activeJob.deliveryStatus || "-"],
                  ["发布时间", activeJob.publishTime || "-"],
                  ["创建时间", activeJob.createdAt || "-"],
                ] as Array<[string, string]>).map(([label, value]) => (
                  <div key={label} className="flex items-start justify-between gap-4 py-2.5">
                    <dt className="shrink-0 text-muted-foreground">{label}</dt>
                    <dd className="min-w-0 break-words text-right text-foreground">
                      {label === "投递状态" ? <span className={deliveryBadgeClass(activeJob.deliveryStatus)}>{value}</span> : value}
                    </dd>
                  </div>
                ))}
                <div className="flex items-start justify-between gap-4 py-2.5">
                  <dt className="shrink-0 text-muted-foreground">职位链接</dt>
                  <dd className="min-w-0 break-all text-right text-foreground">
                    {activeJob.jobUrl ? (
                      <a href={activeJob.jobUrl} target="_blank" rel="noreferrer" className="text-primary underline-offset-2 hover:underline">
                        {activeJob.jobUrl}
                      </a>
                    ) : "-"}
                  </dd>
                </div>
              </dl>
            </div>
          </div>
        </div>
      )}
    </div>
  )
}
