"use client"
// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob

import Chart from "chart.js/auto"

import { useEffect, useMemo, useRef, useState, type KeyboardEvent } from "react"
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Select } from "@/components/ui/select"
import { Label } from "@/components/ui/label"
import PageHeader from "@/app/components/PageHeader"
import { LiepinIcon } from "@/app/components/BrandIcons"
import { BiRefresh, BiDownload, BiBarChart, BiLineChart, BiPieChart, BiLinkExternal } from "react-icons/bi"
import { API_BASE } from "@/lib/api"

// 猎聘投递分析页：KPI、筛选、统计图表与岗位数据列表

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

type LiepinJob = {
  jobId: number
  compName?: string
  compIndustry?: string
  compScale?: string
  jobTitle?: string
  jobSalaryText?: string
  jobArea?: string
  jobEduReq?: string
  jobExpReq?: string
  jobPublishTime?: string
  jobLink?: string
  hrName?: string
  hrTitle?: string
  delivered?: number
  // 兼容后端可能返回的状态文案（如已过滤/投递失败），未返回时按 delivered 推导
  status?: string
  createTime?: string
}

type PagedResult = {
  items: LiepinJob[]
  total: number
  page: number
  size: number
}

// 筛选条件集合，统一用于列表/统计/导出请求参数构建
type Filters = {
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

// 空筛选条件（重置时使用）
const EMPTY_FILTERS: Filters = {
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

// 不同图表维度使用差异化主题色数组
const CITY_COLORS = ["#2563EB", "#3B82F6", "#0EA5E9", "#6366F1", "#8B5CF6", "#14B8A6", "#10B981", "#F59E0B", "#F97316", "#EC4899"]
const COMPANY_COLORS = ["#8B5CF6", "#6366F1", "#2563EB", "#0EA5E9", "#14B8A6", "#10B981", "#F59E0B", "#F97316", "#EC4899", "#EF4444"]
const INDUSTRY_COLORS = ["#0EA5E9", "#2563EB", "#6366F1", "#8B5CF6", "#EC4899", "#F97316", "#F59E0B", "#10B981", "#14B8A6", "#EF4444"]
const EXPERIENCE_COLORS = ["#10B981", "#14B8A6", "#0EA5E9", "#3B82F6", "#6366F1", "#8B5CF6", "#EC4899", "#F97316", "#F59E0B", "#EF4444"]
const DEGREE_COLORS = ["#F59E0B", "#F97316", "#EC4899", "#8B5CF6", "#6366F1", "#2563EB", "#0EA5E9", "#14B8A6", "#10B981", "#EF4444"]
const SALARY_COLORS = ["#14B8A6", "#0EA5E9", "#3B82F6", "#6366F1", "#8B5CF6"]

// 根据筛选条件构建查询参数（不含分页）
function buildFilterParams(f: Filters): URLSearchParams {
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

// 推导岗位投递状态：优先使用后端返回的状态文案，否则按 delivered 映射
function getJobStatus(job: LiepinJob): string {
  const raw = (job.status || "").trim()
  if (raw) return raw
  return job.delivered === 1 ? "已投递" : "未投递"
}

// 状态徽章：已投递翠绿、未投递亮蓝、已过滤琥珀、失败红
function StatusBadge({ status }: { status: string }) {
  const base = "inline-flex items-center rounded-full px-2 py-0.5 text-xs font-medium whitespace-nowrap"
  if (status.includes("已投递")) {
    return <span className={`${base} bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-400`}>{status}</span>
  }
  if (status.includes("未投递")) {
    return <span className={`${base} bg-blue-50 text-blue-700 dark:bg-blue-950/40 dark:text-blue-400`}>{status}</span>
  }
  if (status.includes("已过滤")) {
    return <span className={`${base} bg-amber-50 text-amber-700 dark:bg-amber-950/40 dark:text-amber-400`}>{status}</span>
  }
  if (status.includes("失败")) {
    return <span className={`${base} bg-red-50 text-red-700 dark:bg-red-950/40 dark:text-red-400`}>{status}</span>
  }
  return <span className={`${base} bg-muted text-muted-foreground`}>{status}</span>
}

// 判断图表数据是否有效：数组非空且至少存在一个大于 0 的值
function hasChartData(arr: { value: number }[] | undefined | null): boolean {
  return !!arr && arr.length > 0 && arr.some((x) => (x?.value ?? 0) > 0)
}

// 图表空态/加载占位，绝不填充任何 mock 数据
function ChartPlaceholder({ loading }: { loading?: boolean }) {
  return (
    <div className="flex h-64 w-full items-center justify-center rounded-md border border-dashed border-border text-sm text-muted-foreground">
      {loading ? "加载中..." : "暂无统计数据"}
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

  const [items, setItems] = useState<LiepinJob[]>([])
  const [total, setTotal] = useState(0)
  const [page, setPage] = useState(1)
  const [size, setSize] = useState(20)
  const [inputPage, setInputPage] = useState<number | string>(1)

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
  const [exporting, setExporting] = useState(false)
  const [detailJob, setDetailJob] = useState<LiepinJob | null>(null)

  const statusOptions = ["未投递", "已投递"]

  // 当前筛选状态快照，供列表/统计请求默认使用
  const currentFilters: Filters = { statuses, location, experience, degree, minK, maxK, keyword, startTime, endTime }

  // 总页数至少为 1，避免分页信息出现 0 页
  const totalPages = Math.max(1, Math.ceil(total / size))

  useEffect(() => {
    loadStats(EMPTY_FILTERS)
    loadList(1, 20, EMPTY_FILTERS)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useEffect(() => {
    setInputPage(page)
  }, [page])

  // 详情弹窗支持 ESC 关闭
  useEffect(() => {
    if (!detailJob) return
    const onKeyDown = (e: globalThis.KeyboardEvent) => {
      if (e.key === "Escape") setDetailJob(null)
    }
    window.addEventListener("keydown", onKeyDown)
    return () => window.removeEventListener("keydown", onKeyDown)
  }, [detailJob])

  const formatDateOnly = (s?: string) => {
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

  const loadList = async (toPage = page, toSize = size, f: Filters = currentFilters) => {
    const params = buildFilterParams(f)
    params.set("page", String(toPage))
    params.set("size", String(toSize))

    try {
      setLoadingList(true)
      const res = await fetch(`${API_BASE}/api/liepin/list?${params.toString()}`)
      const data: PagedResult = await res.json()
      setItems(data.items || [])
      setTotal(data.total || 0)
      setPage(data.page || toPage)
      setSize(data.size || toSize)
    } catch (e) {
      console.error("fetch liepin list failed", e)
    } finally {
      setLoadingList(false)
    }
  }

  const loadStats = async (f: Filters = currentFilters) => {
    const params = buildFilterParams(f)

    try {
      setLoadingStats(true)
      const res = await fetch(`${API_BASE}/api/liepin/stats?${params.toString()}`)
      const data: StatsResponse = await res.json()
      setStats(data)
    } catch (e) {
      console.error("fetch liepin stats failed", e)
    } finally {
      setLoadingStats(false)
    }
  }

  // 应用当前筛选条件：回到第一页并同步刷新统计
  const applyFilters = () => {
    loadList(1, size)
    loadStats()
  }

  // 重置筛选：清空全部条件并用空条件重新拉取真实数据
  const resetFilters = () => {
    setStatuses(EMPTY_FILTERS.statuses)
    setLocation(EMPTY_FILTERS.location)
    setExperience(EMPTY_FILTERS.experience)
    setDegree(EMPTY_FILTERS.degree)
    setMinK(EMPTY_FILTERS.minK)
    setMaxK(EMPTY_FILTERS.maxK)
    setKeyword(EMPTY_FILTERS.keyword)
    setStartTime(EMPTY_FILTERS.startTime)
    setEndTime(EMPTY_FILTERS.endTime)
    setInputPage(1)
    loadList(1, size, EMPTY_FILTERS)
    loadStats(EMPTY_FILTERS)
  }

  // 输入框回车触发应用筛选
  const handleEnterApply = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === "Enter") {
      e.preventDefault()
      applyFilters()
    }
  }

  // 切换每页条数：回到第一页重新加载
  const handleSizeChange = (value: string) => {
    const next = Number(value)
    if (!next || next === size) return
    setSize(next)
    setInputPage(1)
    loadList(1, next)
  }

  // 页码跳转：限制在 1 ~ 总页数范围内
  const jumpToPage = () => {
    const v = Number(inputPage)
    if (!Number.isFinite(v)) {
      setInputPage(page)
      return
    }
    const target = Math.min(Math.max(1, Math.floor(v)), totalPages)
    setInputPage(target)
    if (target !== page) loadList(target, size)
  }

  const exportCSV = async () => {
    try {
      setExporting(true)
      const baseParams = buildFilterParams(currentFilters)

      const pageSize = 1000
      let currentPage = 1
      let all: LiepinJob[] = []
      let totalCount = 0

      while (true) {
        const params = new URLSearchParams(baseParams)
        params.set("page", String(currentPage))
        params.set("size", String(pageSize))
        const res = await fetch(`${API_BASE}/api/liepin/list?${params.toString()}`)
        const data: PagedResult = await res.json()
        const chunk = data.items || []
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
        it.compName || "",
        it.jobTitle || "",
        it.jobSalaryText || "",
        it.jobArea || "",
        it.jobExpReq || "",
        it.jobEduReq || "",
        it.hrName || "",
        getJobStatus(it),
        it.jobLink || "",
        it.createTime || "",
      ])
      const csv = [header, ...rows]
        .map((r) => r.map((v) => (String(v).includes(",") ? `"${String(v).replace(/"/g, '""')}"` : String(v))).join(","))
        .join("\n")
      const blob = new Blob([csv], { type: "text/csv;charset=utf-8;" })
      const url = URL.createObjectURL(blob)
      const a = document.createElement("a")
      a.href = url
      a.download = `liepin_jobs_${new Date().toISOString().slice(0, 10)}.csv`
      a.click()
      URL.revokeObjectURL(url)
    } catch (e) {
      console.error("export CSV failed", e)
      alert("导出失败，请稍后重试")
    } finally {
      setExporting(false)
    }
  }

  // KPI 数据 100% 取自后端统计接口
  const kpiCards = useMemo(() => {
    const k = stats?.kpi
    return [
      { title: "总岗位数", value: k?.total ?? 0 },
      { title: "已投递", value: k?.delivered ?? 0 },
      { title: "未投递", value: k?.pending ?? 0 },
      { title: "平均月薪(K)", value: k?.avgMonthlyK != null ? k.avgMonthlyK : "—" },
    ]
  }, [stats])

  // 图表数据直接取自后端统计接口，空数据时展示占位
  const charts = stats?.charts
  const byCity = charts?.byCity || []
  const byCompany = charts?.byCompany || []
  const byIndustry = charts?.byIndustry || []
  const byExperience = charts?.byExperience || []
  const byDegree = charts?.byDegree || []
  const salaryBuckets = charts?.salaryBuckets || []
  const byStatus = charts?.byStatus || []

  // 详情弹窗字段列表：全部来自真实岗位数据
  const detailFields = detailJob
    ? [
        { label: "公司名称", value: detailJob.compName },
        { label: "所属行业", value: detailJob.compIndustry },
        { label: "公司规模", value: detailJob.compScale },
        { label: "工作城市", value: detailJob.jobArea },
        { label: "经验要求", value: detailJob.jobExpReq },
        { label: "学历要求", value: detailJob.jobEduReq },
        { label: "HR 姓名", value: detailJob.hrName },
        { label: "HR 职位", value: detailJob.hrTitle },
        { label: "投递状态", value: getJobStatus(detailJob) },
        { label: "发布时间", value: formatDateOnly(detailJob.jobPublishTime) },
        { label: "记录时间", value: formatDateOnly(detailJob.createTime) },
        { label: "岗位编号", value: String(detailJob.jobId) },
      ]
    : []

  return (
    <div className="w-full min-w-0 space-y-5">
      {showHeader && (
        <PageHeader
          icon={<LiepinIcon />}
          title="猎聘投递分析"
          brand="liepin"
          actions={
            <div className="flex items-center gap-2">
              <Button onClick={() => { loadList(1, size); loadStats(); }} size="sm">
                <BiRefresh /> 刷新
              </Button>
              <Button onClick={exportCSV} disabled={exporting} size="sm" variant="outline">
                <BiDownload /> 导出CSV
              </Button>
            </div>
          }
        />
      )}

      {/* KPI：响应式网格，紧凑展示 */}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4">
        {kpiCards.map((k) => (
          <Card key={k.title} className="min-w-0 border">
            <CardContent className="p-4">
              <p className="truncate text-xs font-medium text-muted-foreground">{k.title}</p>
              <p className="mt-1 text-xl font-semibold tabular-nums text-foreground">{k.value}</p>
            </CardContent>
          </Card>
        ))}
      </div>

      {/* 筛选区域：顶部标题+状态组，中部筛选项网格，底部操作按钮条 */}
      <Card className="min-w-0 overflow-hidden">
        <CardHeader className="space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <CardTitle className="text-base">筛选条件</CardTitle>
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
                      setStatuses((prev) => (e.target.checked ? Array.from(new Set([...prev, s])) : prev.filter((x) => x !== s)))
                    }}
                    className="sr-only peer"
                  />
                  <span className="inline-flex h-4 w-4 items-center justify-center rounded border border-input bg-background peer-checked:border-primary peer-checked:bg-primary">
                    {statuses.includes(s) && <span className="h-2 w-2 rounded-sm bg-primary-foreground" />}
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
              <Label htmlFor="location">城市</Label>
              <Input id="location" value={location} onChange={(e) => setLocation(e.target.value)} onKeyDown={handleEnterApply} placeholder="例如：北京" />
            </div>
            <div className="min-w-0">
              <Label htmlFor="experience">经验</Label>
              <Select id="experience" value={experience} onChange={(e) => setExperience(e.target.value)}>
                <option value="">不限</option>
                <option value="应届">应届</option>
                <option value="1-3年">1-3年</option>
                <option value="3-5年">3-5年</option>
                <option value="5-10年">5-10年</option>
                <option value="10年以上">10年以上</option>
              </Select>
            </div>
            <div className="min-w-0">
              <Label htmlFor="degree">学历</Label>
              <Select id="degree" value={degree} onChange={(e) => setDegree(e.target.value)}>
                <option value="">不限</option>
                <option value="大专">大专</option>
                <option value="本科">本科</option>
                <option value="硕士">硕士</option>
                <option value="博士">博士</option>
              </Select>
            </div>
            <div className="min-w-0">
              <Label htmlFor="minK">最低月薪(K)</Label>
              <Input id="minK" type="number" value={minK} onChange={(e) => setMinK(e.target.value)} onKeyDown={handleEnterApply} placeholder="如：15" />
            </div>
            <div className="min-w-0">
              <Label htmlFor="maxK">最高月薪(K)</Label>
              <Input id="maxK" type="number" value={maxK} onChange={(e) => setMaxK(e.target.value)} onKeyDown={handleEnterApply} placeholder="如：30" />
            </div>
            <div className="min-w-0">
              <Label htmlFor="keyword">关键词</Label>
              <Input id="keyword" value={keyword} onChange={(e) => setKeyword(e.target.value)} onKeyDown={handleEnterApply} placeholder="公司/岗位/HR" />
            </div>
            <div className="min-w-0">
              <Label htmlFor="startTime">投递开始日期</Label>
              <Input id="startTime" type="date" value={startTime} onChange={(e) => setStartTime(e.target.value)} onKeyDown={handleEnterApply} />
            </div>
            <div className="min-w-0">
              <Label htmlFor="endTime">投递结束日期</Label>
              <Input id="endTime" type="date" value={endTime} onChange={(e) => setEndTime(e.target.value)} onKeyDown={handleEnterApply} />
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-2.5 pt-1">
            <Button onClick={applyFilters}>
              <BiRefresh className="mr-2" /> 应用筛选
            </Button>
            <Button onClick={resetFilters} variant="outline">
              重置
            </Button>
            <Button onClick={exportCSV} disabled={exporting} variant="outline">
              <BiDownload className="mr-2" /> 导出CSV
            </Button>
            <Button onClick={() => { loadList(page, size); loadStats(); }} variant="outline">
              <BiRefresh className="mr-2" /> 刷新数据
            </Button>
          </div>
        </CardContent>
      </Card>

      {/* 图表：卡片限制宽度并裁剪溢出，canvas 包裹在固定高度容器内 */}
      <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-primary" />按城市</CardTitle>
          </CardHeader>
          <CardContent>
            {hasChartData(byCity) ? (
              <ChartCanvas type="bar" title="按城市" labels={byCity.map((x) => x.name)} data={byCity.map((x) => x.value)} colors={CITY_COLORS} />
            ) : (
              <ChartPlaceholder loading={loadingStats} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiPieChart className="h-4 w-4 shrink-0 text-primary" />按公司</CardTitle>
          </CardHeader>
          <CardContent>
            {hasChartData(byCompany) ? (
              <ChartCanvas type="pie" title="按公司" labels={byCompany.map((x) => x.name)} data={byCompany.map((x) => x.value)} colors={COMPANY_COLORS} />
            ) : (
              <ChartPlaceholder loading={loadingStats} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-primary" />按行业</CardTitle>
          </CardHeader>
          <CardContent>
            {hasChartData(byIndustry) ? (
              <ChartCanvas type="bar" title="按行业" labels={byIndustry.map((x) => x.name)} data={byIndustry.map((x) => x.value)} colors={INDUSTRY_COLORS} />
            ) : (
              <ChartPlaceholder loading={loadingStats} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiLineChart className="h-4 w-4 shrink-0 text-primary" />经验趋势</CardTitle>
          </CardHeader>
          <CardContent>
            {hasChartData(byExperience) ? (
              <ChartCanvas type="line" title="经验趋势" labels={byExperience.map((x) => x.name)} data={byExperience.map((x) => x.value)} color="#2563EB" />
            ) : (
              <ChartPlaceholder loading={loadingStats} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-primary" />薪资分布</CardTitle>
          </CardHeader>
          <CardContent>
            {hasChartData(salaryBuckets) ? (
              <ChartCanvas type="bar" title="薪资分布" labels={salaryBuckets.map((x) => x.bucket)} data={salaryBuckets.map((x) => x.value)} colors={SALARY_COLORS} />
            ) : (
              <ChartPlaceholder loading={loadingStats} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiPieChart className="h-4 w-4 shrink-0 text-primary" />按状态</CardTitle>
          </CardHeader>
          <CardContent>
            {hasChartData(byStatus) ? (
              <ChartCanvas type="pie" title="按状态" labels={byStatus.map((x) => x.name)} data={byStatus.map((x) => x.value)} colors={getStatusColors(byStatus.map((x) => x.name))} />
            ) : (
              <ChartPlaceholder loading={loadingStats} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-primary" />按经验</CardTitle>
          </CardHeader>
          <CardContent>
            {hasChartData(byExperience) ? (
              <ChartCanvas type="bar" title="按经验" labels={byExperience.map((x) => x.name)} data={byExperience.map((x) => x.value)} colors={EXPERIENCE_COLORS} />
            ) : (
              <ChartPlaceholder loading={loadingStats} />
            )}
          </CardContent>
        </Card>
        <Card className="min-w-0 overflow-hidden">
          <CardHeader>
            <CardTitle className="text-base flex items-center gap-2"><BiBarChart className="h-4 w-4 shrink-0 text-primary" />按学历</CardTitle>
          </CardHeader>
          <CardContent>
            {hasChartData(byDegree) ? (
              <ChartCanvas type="bar" title="按学历" labels={byDegree.map((x) => x.name)} data={byDegree.map((x) => x.value)} colors={DEGREE_COLORS} />
            ) : (
              <ChartPlaceholder loading={loadingStats} />
            )}
          </CardContent>
        </Card>
      </div>

      {/* 岗位列表：7 列聚合展示，桌面端一屏完整呈现，窄屏在容器内横向滚动 */}
      <Card className="min-w-0 overflow-hidden">
        <CardHeader className="flex-row items-center justify-between space-y-0 pb-4">
          <CardTitle className="text-base">岗位列表</CardTitle>
          <span className="rounded-full bg-muted px-2.5 py-0.5 text-xs font-medium tabular-nums text-muted-foreground">
            共 {total} 条
          </span>
        </CardHeader>
        <CardContent>
          {/* 仅表格容器内部滚动：纵向固定高度，窄屏时横向滚动不撑破整页 */}
          <div className="w-full max-h-[560px] overflow-auto rounded-lg border border-border">
            <table className="w-full min-w-[860px] text-sm">
              <thead className="sticky top-0 z-10 bg-muted/80 backdrop-blur-sm">
                <tr className="border-b border-border text-left text-xs text-muted-foreground">
                  <th className="min-w-[200px] px-3 py-2.5 font-medium">岗位信息</th>
                  <th className="min-w-[160px] px-3 py-2.5 font-medium">公司信息</th>
                  <th className="whitespace-nowrap px-3 py-2.5 font-medium">薪资</th>
                  <th className="min-w-[100px] px-3 py-2.5 font-medium">HR</th>
                  <th className="whitespace-nowrap px-3 py-2.5 font-medium">状态</th>
                  <th className="whitespace-nowrap px-3 py-2.5 font-medium">记录时间</th>
                  <th className="whitespace-nowrap px-3 py-2.5 text-right font-medium">操作</th>
                </tr>
              </thead>
              <tbody>
                {loadingList ? (
                  <tr>
                    <td colSpan={7} className="px-3 py-12 text-center text-sm text-muted-foreground">加载中...</td>
                  </tr>
                ) : items.length === 0 ? (
                  <tr>
                    <td colSpan={7} className="px-3 py-12 text-center text-sm text-muted-foreground">暂无数据</td>
                  </tr>
                ) : (
                  items.map((it) => (
                    <tr
                      key={it.jobId}
                      className="border-t border-border odd:bg-background even:bg-muted/20 transition-colors hover:bg-muted/40"
                    >
                      {/* 岗位信息：标题可点击打开详情 + 城市/经验/学历紧凑标签 */}
                      <td className="min-w-[200px] max-w-[320px] px-3 py-2.5 align-middle">
                        <button
                          type="button"
                          onClick={() => setDetailJob(it)}
                          className="block max-w-full truncate text-left font-semibold text-foreground hover:text-primary hover:underline"
                          title={it.jobTitle || ""}
                        >
                          {it.jobTitle || "—"}
                        </button>
                        <div className="mt-1 flex flex-wrap items-center gap-1 text-xs text-muted-foreground">
                          {[it.jobArea, it.jobExpReq, it.jobEduReq].filter(Boolean).length > 0 ? (
                            [it.jobArea, it.jobExpReq, it.jobEduReq]
                              .filter(Boolean)
                              .map((v, idx) => (
                                <span key={idx} className="inline-flex items-center gap-1">
                                  {idx > 0 && <span className="text-border">·</span>}
                                  <span className="rounded bg-muted px-1.5 py-0.5">{v}</span>
                                </span>
                              ))
                          ) : (
                            <span>—</span>
                          )}
                        </div>
                      </td>

                      {/* 公司信息：公司名 + 行业/规模 */}
                      <td className="min-w-[160px] max-w-[260px] px-3 py-2.5 align-middle">
                        <div className="truncate font-medium text-foreground" title={it.compName || ""}>
                          {it.compName || "—"}
                        </div>
                        <div className="mt-1 truncate text-xs text-muted-foreground" title={[it.compIndustry, it.compScale].filter(Boolean).join(" · ")}>
                          {[it.compIndustry, it.compScale].filter(Boolean).join(" · ") || "—"}
                        </div>
                      </td>

                      {/* 薪资：醒目等宽数字 */}
                      <td className="whitespace-nowrap px-3 py-2.5 align-middle font-semibold tabular-nums text-foreground">
                        {it.jobSalaryText || "—"}
                      </td>

                      {/* HR：姓名 + 职位副行 */}
                      <td className="min-w-[100px] max-w-[160px] px-3 py-2.5 align-middle">
                        <div className="truncate text-foreground" title={it.hrName || ""}>
                          {it.hrName || "—"}
                        </div>
                        {it.hrTitle ? (
                          <div className="mt-0.5 truncate text-xs text-muted-foreground" title={it.hrTitle}>
                            {it.hrTitle}
                          </div>
                        ) : null}
                      </td>

                      {/* 状态：语义色圆角徽章 */}
                      <td className="whitespace-nowrap px-3 py-2.5 align-middle">
                        <StatusBadge status={getJobStatus(it)} />
                      </td>

                      {/* 记录时间：等宽日期文本 */}
                      <td className="whitespace-nowrap px-3 py-2.5 align-middle text-xs tabular-nums text-muted-foreground">
                        {formatDateOnly(it.createTime) || "—"}
                      </td>

                      {/* 操作：详情按钮 + 原帖外链 */}
                      <td className="whitespace-nowrap px-3 py-2.5 text-right align-middle">
                        <div className="inline-flex items-center justify-end gap-2">
                          <Button size="sm" variant="outline" onClick={() => setDetailJob(it)}>
                            详情
                          </Button>
                          {it.jobLink ? (
                            <a
                              href={it.jobLink}
                              target="_blank"
                              rel="noreferrer"
                              className="inline-flex items-center gap-1 text-xs font-medium text-primary hover:underline"
                            >
                              <BiLinkExternal className="h-3.5 w-3.5" />
                              原帖
                            </a>
                          ) : null}
                        </div>
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>

          {/* 详情弹层 */}
          {detailJob && (
            <div
              className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4"
              onClick={() => setDetailJob(null)}
            >
              <div
                role="dialog"
                aria-modal="true"
                className="flex max-h-[85vh] w-full max-w-2xl flex-col overflow-hidden rounded-lg border border-border bg-card p-6 text-card-foreground shadow-lg"
                onClick={(e) => e.stopPropagation()}
              >
                {/* 弹窗头部：岗位名 + 薪资 + 状态徽章 */}
                <div className="flex items-start justify-between gap-4 border-b border-border pb-4">
                  <div className="min-w-0 space-y-1.5">
                    <h3 className="break-words text-base font-semibold text-foreground">{detailJob.jobTitle || "岗位详情"}</h3>
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-semibold tabular-nums text-foreground">{detailJob.jobSalaryText || "—"}</span>
                      <StatusBadge status={getJobStatus(detailJob)} />
                    </div>
                  </div>
                </div>

                {/* 弹窗主体：键值对网格展示全部真实字段 */}
                <div className="mt-4 flex-1 overflow-y-auto pr-1">
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    {detailFields.map((f) => (
                      <div key={f.label} className="min-w-0 rounded-md border border-border/60 bg-muted/20 px-3 py-2">
                        <div className="text-xs text-muted-foreground">{f.label}</div>
                        <div className="mt-0.5 break-words text-sm text-foreground">{f.value || "—"}</div>
                      </div>
                    ))}
                  </div>
                </div>

                {/* 弹窗底部：原职位链接 + 关闭 */}
                <div className="mt-5 flex items-center justify-end gap-2 border-t border-border pt-4">
                  {detailJob.jobLink ? (
                    <Button asChild size="sm">
                      <a href={detailJob.jobLink} target="_blank" rel="noreferrer">
                        <BiLinkExternal /> 打开原职位链接
                      </a>
                    </Button>
                  ) : (
                    <Button size="sm" disabled>打开原职位链接</Button>
                  )}
                  <Button variant="outline" size="sm" onClick={() => setDetailJob(null)}>关闭</Button>
                </div>
              </div>
            </div>
          )}

          {/* 分页栏：左侧页码信息、中间每页条数与跳转、右侧上下页 */}
          <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-border pt-4 text-sm">
            <div className="tabular-nums text-muted-foreground">
              第 {page} / {totalPages} 页 · 共 {total} 条
            </div>
            <div className="flex flex-wrap items-center gap-3">
              <div className="flex items-center gap-2">
                <span className="text-muted-foreground">每页</span>
                <Select value={String(size)} onChange={(e) => handleSizeChange(e.target.value)} className="h-8 w-[88px] text-xs">
                  <option value="20">20 条</option>
                  <option value="50">50 条</option>
                  <option value="100">100 条</option>
                </Select>
              </div>
              <div className="flex items-center gap-2">
                <span className="text-muted-foreground">跳至</span>
                <Input
                  value={inputPage}
                  onChange={(e) => setInputPage(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === "Enter") {
                      e.preventDefault()
                      jumpToPage()
                    }
                  }}
                  onBlur={jumpToPage}
                  className="h-8 w-16 text-center tabular-nums"
                  aria-label="跳转页码"
                />
                <span className="text-muted-foreground">页</span>
              </div>
            </div>
            <div className="flex items-center gap-2">
              <Button
                variant="outline"
                size="sm"
                onClick={() => loadList(page - 1, size)}
                disabled={loadingList || page <= 1}
              >
                上一页
              </Button>
              <Button
                variant="outline"
                size="sm"
                onClick={() => loadList(page + 1, size)}
                disabled={loadingList || page >= totalPages}
              >
                下一页
              </Button>
            </div>
          </div>
        </CardContent>
      </Card>
    </div>
  )
}
