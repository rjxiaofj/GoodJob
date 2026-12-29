"use client"
// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob

import Link from 'next/link'
import { usePathname } from 'next/navigation'
import { useEffect, useState } from 'react'
import { BiMoon, BiSun } from 'react-icons/bi'
import { useTheme } from 'next-themes'
import { API_BASE } from '@/lib/api'
import { AiConfigIcon, PLATFORM_ICONS } from '@/app/components/BrandIcons'

/**
 * 导航项定义
 * brand 可选：平台导航项携带品牌标识，激活时显示对应品牌色竖条
 */
type NavItem = {
  href: string
  icon: React.ComponentType<{ className?: string }>
  label: string
  brand?: 'boss' | 'zhilian' | 'job51' | 'liepin'
}

/** 平台品牌色竖条渐变映射（与按钮/页头品牌色保持一致） */
const BRAND_BARS: Record<NonNullable<NavItem['brand']>, string> = {
  boss: 'from-[#00BEBD] to-[#009998]',
  zhilian: 'from-[#2563EB] to-[#1D4ED8]',
  job51: 'from-[#FF6000] to-[#EA580C]',
  liepin: 'from-[#E53935] to-[#F97316]',
}

export default function Sidebar() {
  const pathname = usePathname()
  const { theme, setTheme } = useTheme()
  const [mounted, setMounted] = useState(false)

  // 健康检查状态：up / degraded / down / unknown
  const [health, setHealth] = useState<'up' | 'degraded' | 'down' | 'unknown'>('unknown')
  const [checking, setChecking] = useState(false)

  useEffect(() => {
    setMounted(true)
  }, [])

  // 轮询后端健康状态，侧边栏展示系统运行指示点
  useEffect(() => {
    let interval: NodeJS.Timeout | null = null

    const check = async () => {
      if (checking) return
      setChecking(true)
      const baseUrl = process.env.API_BASE_URL || `${API_BASE}`

      const controller = new AbortController()
      const timeout = setTimeout(() => controller.abort(), 3000)
      try {
        // 先尝试自定义健康接口
        let res = await fetch(`${baseUrl}/api/health`, { signal: controller.signal })
        if (res.status === 404) {
          // 回退到 Spring Boot Actuator
          res = await fetch(`${baseUrl}/actuator/health`, { signal: controller.signal })
        }
        if (!res.ok) throw new Error(`status ${res.status}`)
        const data = await res.json()
        const statusRaw = (data.status || data.state || '').toString().toUpperCase()
        if (statusRaw === 'UP' || statusRaw === 'HEALTHY') {
          setHealth('up')
        } else if (statusRaw === 'DEGRADED' || statusRaw === 'WARN') {
          setHealth('degraded')
        } else {
          setHealth('down')
        }
      } catch (e) {
        setHealth('unknown')
      } finally {
        clearTimeout(timeout)
        setChecking(false)
      }
    }

    // 首次检查 + 定时轮询
    check()
    interval = setInterval(check, 30000)
    return () => {
      if (interval) clearInterval(interval)
    }
  }, [])

  // 系统配置分组：仅保留 AI配置
  const systemGroup: NavItem[] = [
    { href: '/ai-config', icon: AiConfigIcon, label: 'AI配置' },
  ]

  // 招聘平台分组：使用统一的平台 SVG 图标
  const platformGroup: NavItem[] = [
    { href: '/boss', icon: PLATFORM_ICONS.boss, label: 'Boss直聘', brand: 'boss' },
    { href: '/liepin', icon: PLATFORM_ICONS.liepin, label: '猎聘', brand: 'liepin' },
    { href: '/51job', icon: PLATFORM_ICONS.job51, label: '51job', brand: 'job51' },
    { href: '/zhilian', icon: PLATFORM_ICONS.zhilian, label: '智联招聘', brand: 'zhilian' },
  ]

  // 健康状态指示点颜色
  const healthDot =
    health === 'up'
      ? 'bg-emerald-500'
      : health === 'degraded'
      ? 'bg-amber-500'
      : health === 'down'
      ? 'bg-red-500'
      : 'bg-zinc-400'

  // 健康状态文案
  const healthLabel =
    health === 'up'
      ? '系统运行正常'
      : health === 'degraded'
      ? '服务降级'
      : health === 'down'
      ? '服务异常'
      : '未连接'

  // 渲染导航分组；平台项激活时在左侧显示品牌色细竖条
  const renderGroup = (label: string, items: NavItem[]) => (
    <div>
      <div className="px-3 pb-2 text-xs font-medium tracking-wide text-muted-foreground/80">
        {label}
      </div>
      <div className="space-y-1">
        {items.map((item) => {
          const Icon = item.icon
          const isActive = pathname === item.href
          return (
            <Link
              key={item.href}
              href={item.href}
              className={`relative flex items-center gap-2.5 rounded-lg px-3 py-2 text-sm transition-colors ${
                isActive
                  ? 'bg-background font-medium text-foreground shadow-sm ring-1 ring-border dark:bg-zinc-900 dark:ring-zinc-800'
                  : 'text-muted-foreground hover:bg-zinc-100 hover:text-foreground dark:hover:bg-zinc-900'
              }`}
            >
              {/* 平台品牌色标识：仅平台项且处于激活状态时显示 */}
              {isActive && item.brand && (
                <span
                  className={`absolute left-0 top-1/2 h-4 w-[3px] -translate-y-1/2 rounded-r bg-gradient-to-b ${BRAND_BARS[item.brand]}`}
                />
              )}
              <Icon className="h-[18px] w-[18px] shrink-0" />
              <span className="truncate">{item.label}</span>
            </Link>
          )
        })}
      </div>
    </div>
  )

  return (
    <aside className="fixed left-0 top-0 z-40 flex h-full w-64 flex-col border-r border-border bg-zinc-50 dark:bg-zinc-950">
      {/* 左上角：Logo + 名称 */}
      <div className="flex items-center gap-3 border-b border-border px-4 py-4">
        <img
          src="/logo.png"
          alt="GoodJob"
          className="h-10 w-10 shrink-0 rounded-xl border border-border bg-white object-contain p-1 shadow-sm dark:invert"
        />
        <h1 className="truncate text-sm font-semibold leading-5 tracking-tight text-foreground">
          GoodJob
        </h1>
      </div>

      {/* 导航菜单 */}
      <nav className="flex-1 space-y-5 overflow-y-auto p-3">
        {renderGroup('平台配置', platformGroup)}
        {renderGroup('系统配置', systemGroup)}
      </nav>

      {/* 左下角：系统状态 + 主题切换 */}
      <div className="border-t border-border bg-zinc-100/70 px-4 py-4 dark:bg-zinc-900/50">
        <div className="grid grid-cols-2 gap-2">
          {/* 状态指示器（动态健康检查） */}
          <div
            className="inline-flex min-w-0 items-center justify-center gap-1.5 rounded-lg border border-border bg-background px-2 py-1.5 text-xs text-muted-foreground"
            title={healthLabel}
          >
            <span className={`h-2 w-2 shrink-0 rounded-full ${healthDot}`} />
            <span className="truncate">{healthLabel}</span>
          </div>

          {/* 主题切换器 */}
          {mounted && (
            <button
              type="button"
              onClick={() => setTheme(theme === 'dark' ? 'light' : 'dark')}
              title={theme === 'dark' ? '切换到浅色' : '切换到深色'}
              className="inline-flex min-w-0 items-center justify-center gap-1.5 rounded-lg border border-border bg-background px-2 py-1.5 text-xs font-medium text-foreground transition-colors hover:bg-accent"
            >
              {theme === 'dark' ? (
                <>
                  <BiSun className="h-4 w-4 shrink-0" />
                  <span className="truncate">切换浅色</span>
                </>
              ) : (
                <>
                  <BiMoon className="h-4 w-4 shrink-0" />
                  <span className="truncate">切换深色</span>
                </>
              )}
            </button>
          )}
        </div>
      </div>
    </aside>
  )
}
